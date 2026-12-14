package net.petemc.undeadnights.gametest;

import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityTypes;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.clock.WorldClocks;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.config.HordeConfig;
import net.petemc.undeadnights.config.difficulty.DifficultyConfigLoader;
import net.petemc.undeadnights.config.difficulty.DifficultyLevel;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.util.HordeMobIds;
import net.petemc.undeadnights.util.RandomExtention;
import net.petemc.undeadnights.util.SpawnProcess;
import net.petemc.undeadnights.util.StateSaverAndLoader;
import net.petemc.undeadnights.world.spawner.HordeSpawner;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Headless tests for configs, horde spawning, the horde night logic and commands (run with {@code mcgradle runGameTestServer}).
 * <p>
 * The mod keeps its state in static fields (configs, server state). Tests in the batch {@link #SYNC} change that
 * state only inside the test method and put it back before they return ({@link TestEnv}), so they can share a batch.
 * Tests that run over several ticks get their own batch, the batch setup replaces the state for all its tests.
 * <p>
 * The horde night logic ({@code HordeSpawner.tick}) is called by the tests directly with a given time of day.
 * The regular call from the level tick is switched off for all batches ({@code ignoreDoMobSpawningGamerule}
 * false, {@code doMobSpawning} false), so it does not interfere.
 */
public class UndeadNightsGameTests {
    static final String TEMPLATE = "undeadnights:platform";
    /**
     * Relative height to stand on the platform. Since 1.21.5 the structure lies at the origin of relative positions
     * (in 1.21 one block above it); the platform has two layers of stone (relative y = 0 and 1), so the top of the
     * floor is at relative y = 2 as before.
     */
    private static final double FLOOR_TOP = 2;
    /** Centre of the 24 x 24 platform. */
    static final double CENTRE = 12.5;
    static final String SYNC = "undeadnights_sync";
    private static final String LURE = "undeadnights_lure";
    private static final String GRACE_LURE = "undeadnights_grace_lure";

    private static final String KEY_DIFFICULTY_CONFIG_FAILED = "message.undeadnights.difficulty_config_failed";
    private static final String KEY_HORDE_CONFIG_FAILED = "message.undeadnights.horde_config_failed";

    /** Network channel of each test player, to look at the packets the server sends. */
    private static final Map<ServerPlayer, EmbeddedChannel> CHANNELS = new WeakHashMap<>();
    /** Mod state of a batch that runs over several ticks. */
    private static TestEnv batchEnv;

    // ---------------------------------------------------------------- entities by UUID

    /**
     * Entities that joined a level (added to the entity manager of a server level, see JoinedEntitiesMixin), by UUID. level.getEntity only finds entities
     * in chunks with loaded entities. A horde mob on the surface above a test may land in a chunk without them (where
     * a test lies in the generated world changes with every new test), it is in the level all the same.
     */
    private static final Map<UUID, Entity> JOINED = new HashMap<>();

    /** Called by the GameTest mixin JoinedEntitiesMixin when an entity was added to a server level. */
    static void entityJoined(Entity entity) {
        JOINED.put(entity.getUUID(), entity);
    }

    /** The entity with the UUID in the level, also in a chunk without loaded entities; null if none or removed. */
    static Entity entity(ServerLevel level, UUID uuid) {
        Entity entity = level.getEntity(uuid);
        if (entity != null) return entity;
        Entity joined = JOINED.get(uuid);
        return joined != null && !joined.isRemoved() && joined.level() == level ? joined : null;
    }

    /** The collections of the saved state in 26.1 (same layout as 2.2.5): a key is either there or at the top. */
    private static final String[] STATE_COLLECTIONS = {"integerCollection", "booleanCollection", "doubleCollection"};

    /** Whether the saved state has the key (at the top or in one of its collections). */
    static boolean hasStateKey(net.minecraft.nbt.CompoundTag tag, String key) {
        if (tag.contains(key)) return true;
        for (String collection : STATE_COLLECTIONS) {
            if (tag.getCompoundOrEmpty(collection).contains(key)) return true;
        }
        return false;
    }

    /** Removes the key from the saved state, like a save of an older version without it. */
    static void removeStateKey(net.minecraft.nbt.CompoundTag tag, String key) {
        check(hasStateKey(tag, key), "test setup: the state has no key " + key);
        tag.remove(key);
        for (String collection : STATE_COLLECTIONS) {
            tag.getCompound(collection).ifPresent(c -> c.remove(key));
        }
    }

    /** Saves the entity without its id, like 1.21 {@code saveWithoutId(new CompoundTag())} (since 1.21.6 through ValueOutput). */
    static net.minecraft.nbt.CompoundTag saveEntity(Entity entity) {
        net.minecraft.world.level.storage.TagValueOutput output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, entity.registryAccess());
        entity.saveWithoutId(output);
        return output.buildResult();
    }

    /** Loads the saved data into the entity, like 1.21 {@code load(tag)}. */
    static void loadEntity(Entity entity, net.minecraft.nbt.CompoundTag tag) {
        entity.load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, entity.registryAccess(), tag));
    }

    /** Sets the time of the Overworld clock (since 26.1 the time of day belongs to the server's clocks, not to a level). */
    static void setDayTime(ServerLevel level, long time) {
        level.getServer().clockManager().setTotalTicks(level.registryAccess().getOrThrow(WorldClocks.OVERWORLD), time);
    }

    // ---------------------------------------------------------------- batch setup

    static void commonSetup(ServerLevel level) {
        MinecraftServer server = level.getServer();
        JOINED.clear();
        server.setDifficulty(Difficulty.NORMAL, true);
        level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
        // since 26.1 doMobSpawning is split: spawn_monsters also switches off the horde logic of the level tick
        level.getGameRules().set(GameRules.SPAWN_MONSTERS, false, server);
        level.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
        TestConfig.set("ignoreDoMobSpawningGamerule", false); // the level tick does not run the horde logic
        TestConfig.set("undeadNightsEnabled", true);
        TestConfig.set("gracePeriodBeforeFirstHordeNight", 0);
        TestConfig.set("sendHordeNightsCountdownMessage", false);
        TestConfig.set("distanceMin", 4);
        TestConfig.set("distanceMax", 4);
        TestConfig.set("hordeMobsSpawnCap", 1000);
        // The GameTest world is a generated world, the tests run in a space cleared deep in the ground (y = -60).
        // Surface hordes spawn on top of the terrain above the player (heightmap), which may be an ocean or a forest,
        // so spawning there must always be allowed. The spawned mobs are removed by each test.
        TestConfig.set("hordeWavesCanSpawnInCaves", false);
        TestConfig.set("hordeWavesCanSpawnInWater", true);
        TestConfig.set("hordeWavesCanSpawnOnTrees", true);
        TestConfig.set("blockLightLevelsInfluenceMonsterSpawns", false);
        // base protection off: the test players stand close together, and the terrain above the tests may have
        // built blocks (villages); UndeadNightsBaseProtectionTests switch it on
        TestConfig.set("hordesAvoidBuiltBlocks", false);
        TestConfig.set("hordeMinDistanceToOtherPlayers", 0);
        TestConfig.set("noHordeSpawnRadiusAroundRespawnPoints", 0);
        TestConfig.set("noHordeSpawnRadiusAroundWorldSpawn", 0);
        TestConfig.set("hordeZombiesSpawnNaturally", false); // no stray zombies from the night logic
        TestConfig.set("enableAutomaticDifficultyProgression", false);
        TestConfig.set("debugMakeHordeMobsGlow", false);
    }

    @BatchSetup(SYNC)
    public static void beforeSync(ServerLevel level) {
        commonSetup(level);
    }

    @BatchTeardown(SYNC)
    public static void afterSync(ServerLevel level) {
        TestConfig.restore();
    }

    @BatchSetup(LURE)
    public static void beforeLure(ServerLevel level) {
        commonSetup(level);
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject lure = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsLureEffect");
        lure.addProperty("enableLureHordeEffect", false);   // the strong lure effect must work without it
        lure.addProperty("strongLureHordeEffectSpawnsHorde", true);
        batchEnv = new TestEnv(level.getServer()).difficulty(difficulty);
        batchEnv.freshState();
    }

    @BatchTeardown(LURE)
    public static void afterLure(ServerLevel level) {
        batchEnv.close();
        TestConfig.restore();
    }

    @BatchSetup(GRACE_LURE)
    public static void beforeGraceLure(ServerLevel level) {
        commonSetup(level);
        batchEnv = new TestEnv(level.getServer());
        batchEnv.freshState().setGracePeriod(3);
    }

    @BatchTeardown(GRACE_LURE)
    public static void afterGraceLure(ServerLevel level) {
        batchEnv.close();
        TestConfig.restore();
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Survival server player in the test level. Like {@code GameTestHelper.makeMockServerPlayerInLevel()},
     * but with an embedded Netty channel: in 1.20.1 the vanilla helper creates a connection without a channel,
     * and the first packet sent to the player crashes the test. The packets stay in the channel and can be read.
     */
    private static ServerPlayer testPlayer(GameTestHelper helper, double x, double z) {
        return testPlayer(helper, x, z, new GameProfile(UUID.randomUUID(), "test-player"));
    }

    static ServerPlayer testPlayer(GameTestHelper helper, double x, double z, GameProfile profile) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile, net.minecraft.server.level.ClientInformation.createDefault());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        EmbeddedChannel channel = new EmbeddedChannel(connection); // fires channelActive, which sets the connection's channel
        CHANNELS.put(player, channel);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, net.minecraft.server.network.CommonListenerCookie.createInitial(profile, false));
        player.setGameMode(GameType.SURVIVAL);
        clearSpawnProtection(player);
        Vec3 pos = helper.absoluteVec(new Vec3(x, FLOOR_TOP, z));
        player.snapTo(pos.x, pos.y, pos.z, 0, 0);
        return player;
    }

    /** Server players are ticked through their network connection, which is not registered here. */
    private static ServerPlayer tickedTestPlayer(GameTestHelper helper, double x, double z) {
        ServerPlayer player = testPlayer(helper, x, z);
        helper.onEachTick(() -> {
            if (!player.isRemoved()) player.doTick();
        });
        return player;
    }

    /** A freshly joined player ignores damage until its client has loaded the level; tests need it vulnerable right away. */
    private static void clearSpawnProtection(ServerPlayer player) {
        // private on Fabric (NeoForge makes it public with an access transformer)
        try {
            java.lang.reflect.Method markClientLoaded = net.minecraft.server.network.ServerGamePacketListenerImpl.class.getDeclaredMethod("markClientLoaded");
            markClientLoaded.setAccessible(true);
            markClientLoaded.invoke(player.connection);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static void removePlayer(ServerPlayer player) {
        if (!player.hasDisconnected()) {
            player.level().getServer().getPlayerList().remove(player);
        }
        CHANNELS.remove(player);
    }

    /** Translation keys of all chat messages the server sent to the player so far. */
    static List<String> chatKeys(ServerPlayer player) {
        List<String> keys = new ArrayList<>();
        for (Component message : chatMessages(player)) {
            if (message.getContents() instanceof TranslatableContents t) {
                keys.add(t.getKey());
            }
        }
        return keys;
    }

    /** The chat messages the player got since the last call (also the ones without translation key). */
    static List<Component> chatMessages(ServerPlayer player) {
        List<Component> messages = new ArrayList<>();
        for (Object msg : packets(player)) {
            if (msg instanceof ClientboundSystemChatPacket packet) {
                messages.add(packet.content());
            }
        }
        return messages;
    }

    /** All packets the server sent to the player since the last call (of this method or the chat helpers). */
    static List<Object> packets(ServerPlayer player) {
        EmbeddedChannel channel = CHANNELS.get(player);
        List<Object> packets = new ArrayList<>();
        Object msg;
        while ((msg = channel.readOutbound()) != null) {
            packets.add(msg);
        }
        return packets;
    }

    private static String translationKey(Component component) {
        return component.getContents() instanceof TranslatableContents t ? t.getKey() : null;
    }

    private static Object[] translationArgs(Component component) {
        return component.getContents() instanceof TranslatableContents t ? t.getArgs() : new Object[0];
    }

    /** Collects what a command sends back, like the server console. */
    private static final class CapturingSource implements CommandSource {
        final List<Component> messages = new ArrayList<>();

        @Override public void sendSystemMessage(Component component) { messages.add(component); }
        @Override public boolean acceptsSuccess() { return true; }
        @Override public boolean acceptsFailure() { return true; }
        @Override public boolean shouldInformAdmins() { return false; }
    }

    /**
     * Runs a command like the server console does (no entity, permission level 4) and returns its output (messages sent
     * to the source later, e.g. about a failed command horde, are added to the list). commonSetup turns spawn_monsters
     * off, so that the level tick does not run the horde logic; spawn_horde requests no horde then, so it runs with
     * spawn_monsters on (the level does not tick during the command). runAsConsoleAsIs keeps the gamerule.
     */
    static List<Component> runAsConsole(ServerLevel level, String command) {
        return command.startsWith("undeadnights spawn_horde")
                ? withDoMobSpawning(level, () -> runAsConsoleAsIs(level, command))
                : runAsConsoleAsIs(level, command);
    }

    /** Runs the action with the gamerule spawn_monsters on and restores the gamerule afterwards. */
    static <T> T withDoMobSpawning(ServerLevel level, java.util.function.Supplier<T> action) {
        GameRules rules = level.getServer().overworld().getGameRules();
        boolean before = rules.get(GameRules.SPAWN_MONSTERS);
        rules.set(GameRules.SPAWN_MONSTERS, true, level.getServer());
        try {
            return action.get();
        } finally {
            rules.set(GameRules.SPAWN_MONSTERS, before, level.getServer());
        }
    }

    /** Runs a command like the server console does, with the gamerules as they are. */
    static List<Component> runAsConsoleAsIs(ServerLevel level, String command) {
        CapturingSource output = new CapturingSource();
        CommandSourceStack source = new CommandSourceStack(output, Vec3.ZERO, Vec2.ZERO, level, net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER, "Server",
                Component.literal("Server"), level.getServer(), null);
        level.getServer().getCommands().performPrefixedCommand(source, command);
        return output.messages;
    }

    static boolean hasKey(List<Component> messages, String key) {
        return messages.stream().anyMatch(m -> key.equals(translationKey(m)));
    }

    static String text(List<Component> messages) {
        StringBuilder sb = new StringBuilder();
        messages.forEach(m -> sb.append(m.getString()).append(" | "));
        return sb.toString();
    }

    /** Spawns a horde for the player right away (surface spawn) and returns the spawned horde mobs. */
    private static List<Entity> spawnHorde(ServerLevel level, ServerPlayer player, StateSaverAndLoader state) {
        Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
        HordeSpawner.SpawnHordeResult result = SpawnProcess.synchronousHordeSpawner(level, player, new RandomExtention());
        check(result == HordeSpawner.SpawnHordeResult.DONE, "horde spawn failed: " + result);
        List<Entity> mobs = new ArrayList<>();
        for (UUID uuid : state.spawnedHordeMobs) {
            if (!before.contains(uuid)) {
                Entity entity = entity(level, uuid);
                check(entity != null, "spawned horde mob " + uuid + " is not in the level");
                mobs.add(entity);
            }
        }
        return mobs;
    }

    private static void discard(List<Entity> mobs) {
        mobs.forEach(Entity::discard);
    }

    /** Removes mobs that are left on the platform (the horde mobs themselves are discarded by each test). */
    private static void clearPlatform(GameTestHelper helper) {
        AABB area = new AABB(helper.absolutePos(BlockPos.ZERO)).expandTowards(24, 8, 24).inflate(4);
        for (Entity entity : helper.getLevel().getEntities((Entity) null, area, e -> !(e instanceof Player))) {
            entity.discard();
        }
    }

    private static String id(Entity entity) {
        return String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new GameTestAssertException(net.minecraft.network.chat.Component.literal(message), 0);
    }

    /** Horde mobs config variant 2. Each horde is {@code {mobId, countMin, countMax}}. */
    static String hordesConfig(int defaultHordeId, String[]... hordes) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"configVariant\": 2,\n  \"internalConfigVersion\": 1,\n  \"defaultHordeId\": ").append(defaultHordeId).append(",\n  \"hordes\": [\n");
        for (int i = 0; i < hordes.length; i++) {
            String[] h = hordes[i];
            sb.append("    {\n      \"hordeName\": \"Horde ").append(i + 1).append("\",\n      \"horde").append(i + 1).append("\": [\n");
            sb.append("        {\"mobId\": \"").append(h[0]).append("\", \"countMin\": ").append(h[1]).append(", \"countMax\": ").append(h[2])
                    .append(", \"spawnChance\": 100}\n");
            sb.append("      ]\n    }").append(i < hordes.length - 1 ? "," : "").append("\n");
        }
        sb.append("  ]\n}\n");
        return sb.toString();
    }

    static JsonArray ints(int... values) {
        JsonArray array = new JsonArray();
        for (int v : values) array.add(v);
        return array;
    }

    static DifficultyLevel currentLevel() {
        return UndeadNights.difficultyConfig.getCurrentDifficultyLevel();
    }

    // ================================================================ difficulty config (PR #10)

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultyConfigWithTrailingCommaUsesDefaults(GameTestHelper helper) {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordeNights").addProperty("daysBetweenHordeNights", 9);
        String broken = TestEnv.pretty(difficulty).replace("\"maxHordeScale\": 2.0", "\"maxHordeScale\": 2.0,");
        check(!broken.equals(TestEnv.pretty(difficulty)), "test setup: no comma inserted");
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty(broken)) {
            check(DifficultyConfigLoader.getReadingConfigFailed(), "broken difficulty config not reported");
            check(DifficultyConfigLoader.getErrorMessage().contains("line"), "error has no line number: " + DifficultyConfigLoader.getErrorMessage());
            check(currentLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights() == 5,
                    "default value not used: " + currentLevel().getDifficultySettingsHordeNights().getDaysBetweenHordeNights());
            check(TestEnv.read(TestEnv.DIFFICULTY_FILE).equals(broken), "broken difficulty config file was changed");
            Component warning = DifficultyConfigLoader.getReadingConfigFailedMessage();
            check(KEY_DIFFICULTY_CONFIG_FAILED.equals(translationKey(warning)), "wrong warning: " + warning.getString());
            check(TestEnv.DIFFICULTY_FILE.getName().equals(translationArgs(warning)[0]), "warning does not name the file");
        }
        check(!DifficultyConfigLoader.getReadingConfigFailed(), "error state not reset after loading the real config again");
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultyConfigWithExtraCommaInListIsReported(GameTestHelper helper) {
        String broken = TestEnv.pretty(TestEnv.defaultDifficulty()).replaceFirst("\"listOfPossibleHordes\": \\[\\s*1\\s*]", "\"listOfPossibleHordes\": [1, 2,]");
        check(broken.contains("[1, 2,]"), "test setup: list not replaced");
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty(broken)) {
            check(DifficultyConfigLoader.getReadingConfigFailed(), "extra comma in listOfPossibleHordes not reported");
            check(DifficultyConfigLoader.getErrorMessage().contains("listOfPossibleHordes"), "wrong error: " + DifficultyConfigLoader.getErrorMessage());
            check(currentLevel().getDifficultySettingsHordes().getListOfPossibleHordes().stream().noneMatch(java.util.Objects::isNull), "null horde id in use");
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void emptyDifficultyConfigIsReported(GameTestHelper helper) {
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty("")) {
            check(DifficultyConfigLoader.getReadingConfigFailed(), "empty difficulty config not reported");
            check(DifficultyConfigLoader.getErrorMessage().contains("empty"), "wrong error: " + DifficultyConfigLoader.getErrorMessage());
            check(UndeadNights.difficultyConfig.getDifficultyLevels().size() == 1, "default difficulty level missing");
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultyConfigWithoutLevelsIsReported(GameTestHelper helper) {
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty("{\"difficultyLevels\": [], \"difficultyConfigVersion\": 2}")) {
            check(DifficultyConfigLoader.getReadingConfigFailed(), "difficulty config without levels not reported");
            check(currentLevel() != null, "no current difficulty level");
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void difficultyLevelInheritsMissingValuesFromPreviousLevel(GameTestHelper helper) {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject nights = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordeNights");
        nights.addProperty("daysBetweenHordeNights", 4);
        nights.addProperty("chanceForHordeNight", 50);
        JsonObject second = new JsonObject();
        second.addProperty("difficultyName", "Level 2");
        JsonObject secondNights = new JsonObject();
        secondNights.addProperty("daysBetweenHordeNights", 2);
        second.add("difficultySettingsHordeNights", secondNights);
        difficulty.getAsJsonArray("difficultyLevels").add(second);
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).difficulty(difficulty)) {
            check(!DifficultyConfigLoader.getReadingConfigFailed(), "valid difficulty config reported as broken: " + DifficultyConfigLoader.getErrorMessage());
            DifficultyLevel level2 = UndeadNights.difficultyConfig.getDifficultyLevels().get(1);
            check(level2.getDifficultySettingsHordeNights().getDaysBetweenHordeNights() == 2, "own value of level 2 not used");
            check(level2.getDifficultySettingsHordeNights().getChanceForHordeNight() == 50, "missing value not inherited from level 1");
            check(level2.getDifficultySettingsHordes() != null && level2.getDifficultySettingsHordes().getListOfPossibleHordes() != null,
                    "missing settings block not inherited from level 1");
        }
        helper.succeed();
    }

    // ================================================================ horde mobs config (PR #4, #10)

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeConfigWithTrailingCommaSpawnsDefaultZombies(GameTestHelper helper) {
        String broken = hordesConfig(1, new String[]{"minecraft:husk", "2", "3"}).replace("\"hordes\": [", "\"x\": 1,, \"hordes\": [");
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).hordes(broken)) {
            check(HordeConfig.getReadingConfigFailed(), "broken horde config not reported");
            check(HordeConfig.getConfigVariant() == 1 && HordeConfig.getMaxWaveSize() == 15, "no fallback to 15 horde zombies");
            check("undeadnights:horde_zombie".equals(HordeConfig.getDefaultHordeMob().mobId()), "wrong fallback mob");
            Component warning = HordeConfig.getReadingConfigFailedMessage();
            check(KEY_HORDE_CONFIG_FAILED.equals(translationKey(warning)), "wrong warning: " + warning.getString());
            Object[] args = translationArgs(warning);
            check(TestEnv.HORDE_FILE.getName().equals(args[0]) && "15".equals(args[1]), "wrong warning arguments");
            check(String.valueOf(args[2]).contains("line"), "error has no line number: " + args[2]);
        }
        check(!HordeConfig.getReadingConfigFailed(), "error state not reset after loading the real config again");
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeConfigWithMissingKeyIsReported(GameTestHelper helper) {
        String broken = hordesConfig(1, new String[]{"minecraft:husk", "2", "3"}).replace("\"countMin\"", "\"countMinimum\"");
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).hordes(broken)) {
            check(HordeConfig.getReadingConfigFailed(), "horde config with a missing key not reported");
            check(HordeConfig.getErrorMessage().contains("missing"), "wrong error: " + HordeConfig.getErrorMessage());
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeConfigVariantTwoIsReadOnceWhenLoadedTwice(GameTestHelper helper) {
        String config = hordesConfig(2, new String[]{"minecraft:husk", "2", "3"}, new String[]{"minecraft:stray", "1", "1"});
        try (TestEnv env = new TestEnv(helper.getLevel().getServer()).hordes(config).hordes(config)) {
            check(!HordeConfig.getReadingConfigFailed(), "valid horde config reported as broken: " + HordeConfig.getErrorMessage());
            check(HordeConfig.getHordes().size() == 2, "expected 2 hordes, got " + HordeConfig.getHordes().size());
            check(HordeConfig.getDefaultHorde() == 2, "defaultHordeId not read");
            HordeConfig.MobSpawnData husk = HordeConfig.getHordes().get(0).hordeMobs().get(0);
            check(husk.countMin() == 2 && husk.countMax() == 3, "counts not read: " + husk);
        }
        helper.succeed();
    }

    // ================================================================ commands (PR #4, #6, #10)

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void commandsWorkFromServerConsole(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer())) {
            env.freshState();
            for (String command : new String[]{"undeadnights status", "undeadnights difficulty query",
                    "undeadnights horde_mobs print_config", "undeadnights spawn_horde"}) {
                List<Component> output = runAsConsole(level, command);
                check(!output.isEmpty(), "no reply to '" + command + "'");
                check(!hasKey(output, "command.failed"), "'" + command + "' failed: " + text(output));
            }
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void statusShowsBrokenConfigs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer())) {
            env.freshState();
            List<Component> output = runAsConsole(level, "undeadnights status");
            check(!hasKey(output, KEY_DIFFICULTY_CONFIG_FAILED) && !hasKey(output, KEY_HORDE_CONFIG_FAILED), "warning with valid configs: " + text(output));
            env.difficulty("{").hordes("{");
            output = runAsConsole(level, "undeadnights status");
            check(hasKey(output, KEY_DIFFICULTY_CONFIG_FAILED), "status does not show the broken difficulty config: " + text(output));
            check(hasKey(output, KEY_HORDE_CONFIG_FAILED), "status does not show the broken horde config: " + text(output));
            check(hasKey(runAsConsole(level, "undeadnights difficulty query"), KEY_DIFFICULTY_CONFIG_FAILED), "difficulty query does not show the broken difficulty config");
            check(hasKey(runAsConsole(level, "undeadnights horde_mobs print_config"), KEY_HORDE_CONFIG_FAILED), "horde_mobs print_config does not show the broken horde config");
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void operatorsAreWarnedAboutBrokenConfigsOnLogin(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        GameProfile operator = new GameProfile(UUID.randomUUID(), "test-operator");
        ServerPlayer player = null;
        ServerPlayer op = null;
        try (TestEnv env = new TestEnv(server)) {
            env.freshState();
            env.difficulty("{").hordes("{");
            player = testPlayer(helper, CENTRE, CENTRE);
            List<String> playerKeys = chatKeys(player);
            check(!playerKeys.contains(KEY_DIFFICULTY_CONFIG_FAILED) && !playerKeys.contains(KEY_HORDE_CONFIG_FAILED),
                    "a normal player got the config warning");
            // op() would use the operator level of the GameTest server, which is 0
            server.getPlayerList().getOps().add(new net.minecraft.server.players.ServerOpListEntry(new net.minecraft.server.players.NameAndId(operator), net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER, false));
            op = testPlayer(helper, CENTRE, CENTRE, operator);
            List<String> opKeys = chatKeys(op);
            check(opKeys.contains(KEY_DIFFICULTY_CONFIG_FAILED), "operator got no warning about the difficulty config: " + opKeys);
            check(opKeys.contains(KEY_HORDE_CONFIG_FAILED), "operator got no warning about the horde config: " + opKeys);
        } finally {
            server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(operator));
            if (player != null) removePlayer(player);
            if (op != null) removePlayer(op);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void dynamicScalingResetSetsHordeScaleToZero(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        try (TestEnv env = new TestEnv(level.getServer())) {
            StateSaverAndLoader state = env.freshState();
            state.setCurrentHealthScale(0.3);
            state.setCurrentSpeedScale(0.3);
            state.setCurrentDamageScale(0.3);
            state.setCurrentArmorScale(0.3);
            state.setCurrentHordeScale(0.3);
            state.setCurrentDayScaleCounter(4);
            runAsConsole(level, "undeadnights difficulty dynamic_scaling reset");
            check(state.getCurrentHordeScale() == 0.0, "horde scale not reset: " + state.getCurrentHordeScale());
            check(state.getCurrentHealthScale() == 0.0 && state.getCurrentSpeedScale() == 0.0 && state.getCurrentDamageScale() == 0.0
                    && state.getCurrentArmorScale() == 0.0, "attribute scales not reset");
            check(state.getCurrentDayScaleCounter() == 0, "day scale counter not reset");
        }
        helper.succeed();
    }

    // ================================================================ horde spawning (PR #4, #6, #7)

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void countMaxIsReached(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"undeadnights:horde_zombie", "2", "3"}))) {
            StateSaverAndLoader state = env.freshState();
            player = testPlayer(helper, CENTRE, CENTRE);
            Set<Integer> sizes = new HashSet<>();
            for (int i = 0; i < 30; i++) {
                List<Entity> mobs = spawnHorde(level, player, state);
                sizes.add(mobs.size());
                discard(mobs);
            }
            check(sizes.contains(2) && sizes.contains(3), "countMin 2 / countMax 3 gave the horde sizes " + sizes);
            check(sizes.size() == 2, "horde sizes outside of countMin..countMax: " + sizes);
        } finally {
            if (player != null) removePlayer(player);
            clearPlatform(helper);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void invalidHordeIdsUseTheDefaultHorde(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        JsonObject difficulty = TestEnv.defaultDifficulty();
        TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordes").add("listOfPossibleHordes", ints(0, 7));
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty)
                .hordes(hordesConfig(2, new String[]{"minecraft:husk", "1", "1"}, new String[]{"minecraft:stray", "1", "1"}))) {
            StateSaverAndLoader state = env.freshState();
            player = testPlayer(helper, CENTRE, CENTRE);
            for (int i = 0; i < 4; i++) {
                List<Entity> mobs = spawnHorde(level, player, state);
                check(mobs.stream().allMatch(m -> id(m).equals("minecraft:stray")), "invalid horde id did not use the default horde 2");
                discard(mobs);
            }
        } finally {
            if (player != null) removePlayer(player);
            clearPlatform(helper);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void invalidBossHordeIdUsesTheDefaultHorde(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject hordes = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordes");
        hordes.addProperty("bossHordeEnabled", true);
        hordes.addProperty("bossHordeId", 9);
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty)
                .hordes(hordesConfig(2, new String[]{"minecraft:husk", "1", "1"}, new String[]{"minecraft:stray", "1", "1"}))) {
            StateSaverAndLoader state = env.freshState();
            player = testPlayer(helper, CENTRE, CENTRE);
            state.setSpawnBossHorde(true); // the boss wave of the horde night was triggered for this player
            state.setBossHordePlayer(player.getUUID());
            List<Entity> mobs = spawnHorde(level, player, state);
            check(mobs.stream().allMatch(m -> id(m).equals("minecraft:stray")), "invalid boss horde id did not use the default horde 2: "
                    + mobs.stream().map(UndeadNightsGameTests::id).toList());
            discard(mobs);
        } finally {
            if (player != null) removePlayer(player);
            clearPlatform(helper);
        }
        helper.succeed();
    }

    /** A horde mob config of variant 1 with the default mob and the given horde mobs (chance 10 each). */
    static String hordeMobsConfig(String defaultMobId, String... mobIds) {
        JsonObject json = new JsonObject();
        json.addProperty("configVariant", 1);
        json.addProperty("internalConfigVersion", 1);
        json.addProperty("maxWaveSize", 4);
        json.addProperty("defaultMobId", defaultMobId);
        JsonArray mobs = new JsonArray();
        for (String mobId : mobIds) {
            JsonObject mob = new JsonObject();
            mob.addProperty("mobId", mobId);
            mob.addProperty("spawnChance", 10);
            mobs.add(mob);
        }
        json.add("hordeMobs", mobs);
        return TestEnv.pretty(json);
    }

    /**
     * A mob id of the horde mob config that is no mob of the server (typo, mod not installed) spawns a Horde Zombie in
     * its place, also an id that is no valid resource location.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void unknownHordeMobSpawnsAHordeZombieInstead(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(level.getServer())) {
            StateSaverAndLoader state = env.freshState();
            player = testPlayer(helper, CENTRE, CENTRE);
            for (String mobId : new String[]{"undeadnights_test:no_such_mob", "Not A Mob"}) {
                env.hordes(hordesConfig(1, new String[]{mobId, "2", "2"}));
                List<Entity> mobs = spawnHorde(level, player, state);
                check(mobs.size() == 2 && mobs.stream().allMatch(m -> id(m).equals("undeadnights:horde_zombie")),
                        mobId + ": no 2 Horde Zombies in place of the unknown mob: " + mobs.stream().map(UndeadNightsGameTests::id).toList());
                check(HordeSpawner.invalidHordeMobEntry, mobId + ": horde_mobs would not warn about the unknown mob");
                discard(mobs);
            }
        } finally {
            if (player != null) removePlayer(player);
            clearPlatform(helper);
        }
        helper.succeed();
    }

    private static final String UNKNOWN_HORDE_MOB = "message.undeadnights.unknown_horde_mob";

    /** The unknown horde mob ids the command names, in order. */
    private static List<String> namedUnknownHordeMobs(List<Component> messages) {
        List<String> ids = new ArrayList<>();
        for (Component message : messages) {
            if (message.getContents() instanceof TranslatableContents t && t.getKey().equals(UNKNOWN_HORDE_MOB)) {
                ids.add(String.valueOf(t.getArgs()[0]));
            }
        }
        return ids;
    }

    /**
     * Every mob id of the horde mob config in use that is no mob of the server is named once in the chat by spawn_horde
     * (both variants of the command), status and the login of an operator (not of a normal player), with both variants
     * of the config; the server start logs the same ids.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void unknownHordeMobsAreNamedInTheChat(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        GameProfile operator = new GameProfile(UUID.randomUUID(), "test-operator");
        ServerPlayer player = null;
        ServerPlayer op = null;
        try (TestEnv env = new TestEnv(server)) {
            env.freshState();
            env.hordes(hordeMobsConfig("undeadnights_test:no_default_mob", "minecraft:husk", "undeadnights_test:no_such_mob",
                    "Not A Mob", "undeadnights_test:no_such_mob"));
            List<String> expected = List.of("undeadnights_test:no_default_mob", "undeadnights_test:no_such_mob", "Not A Mob");
            check(HordeMobIds.unknownMobIds().equals(expected), "unknown mob ids of variant 1: " + HordeMobIds.unknownMobIds());

            player = testPlayer(helper, CENTRE, CENTRE);
            check(!chatKeys(player).contains(UNKNOWN_HORDE_MOB), "a normal player was told about the unknown horde mobs");
            // op() would use the operator level of the GameTest server, which is 0
            server.getPlayerList().getOps().add(new net.minecraft.server.players.ServerOpListEntry(new net.minecraft.server.players.NameAndId(operator), net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER, false));
            op = testPlayer(helper, CENTRE, CENTRE, operator);
            check(chatKeys(op).stream().filter(UNKNOWN_HORDE_MOB::equals).count() == expected.size(),
                    "operator not told about the 3 unknown horde mobs on login: " + chatKeys(op));

            String withTarget = "undeadnights spawn_horde " + player.getStringUUID();
            for (String command : new String[]{"undeadnights spawn_horde", withTarget, "undeadnights status"}) {
                List<Component> output = runAsConsole(level, command);
                check(namedUnknownHordeMobs(output).equals(expected), command + ": unknown horde mobs of variant 1 named: " + text(output));
            }

            env.hordes(hordesConfig(1, new String[]{"minecraft:husk", "1", "1"}, new String[]{"undeadnights_test:no_such_mob", "1", "1"}));
            List<Component> output = runAsConsole(level, withTarget);
            check(namedUnknownHordeMobs(output).equals(List.of("undeadnights_test:no_such_mob")),
                    "unknown horde mob of variant 2 (not the default horde) named: " + text(output));

            env.hordes(hordeMobsConfig("undeadnights:horde_zombie", "minecraft:husk", "undeadnights:elite_zombie"));
            for (String command : new String[]{withTarget, "undeadnights status"}) {
                output = runAsConsole(level, command);
                check(!hasKey(output, UNKNOWN_HORDE_MOB), command + ": unknown horde mob named with a valid config: " + text(output));
            }
        } finally {
            net.petemc.undeadnights.command.SpawnHordeCommand.clearAllPendingCommandHordes();
            server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(operator));
            if (player != null) removePlayer(player);
            if (op != null) removePlayer(op);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeMobsFromOtherModsSpawnWithFullHealth(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject mobs = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordeMobs");
        mobs.addProperty("updateAttributesOfThirdPartyMobs", true);
        mobs.addProperty("healthAttributeScaleFactor", 1.5);
        difficulty.getAsJsonObject("dynamicScaling").addProperty("dynamicScalingEnabled", false);
        // empty list: the default horde (set below) is spawned
        TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordes").add("listOfPossibleHordes", new JsonArray());
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty)
                .hordes(hordesConfig(1, new String[]{"minecraft:husk", "2", "2"}, new String[]{"minecraft:zombie", "2", "2"}))) {
            StateSaverAndLoader state = env.freshState();
            player = testPlayer(helper, CENTRE, CENTRE);
            for (int horde = 1; horde <= 2; horde++) {
                HordeSpawner.hordeIdFromHordesConfig = horde;
                List<Entity> spawned = spawnHorde(level, player, state);
                for (Entity entity : spawned) {
                    LivingEntity mob = (LivingEntity) entity;
                    check(mob.getMaxHealth() >= 29.99f, id(mob) + " max health not raised: " + mob.getMaxHealth());
                    check(mob.getHealth() == mob.getMaxHealth(), id(mob) + " spawned with " + mob.getHealth() + " of " + mob.getMaxHealth() + " health");
                }
                discard(spawned);
            }
        } finally {
            if (player != null) removePlayer(player);
            clearPlatform(helper);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeScaleIsIgnoredWithoutDynamicScaling(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        JsonObject difficulty = TestEnv.defaultDifficulty();
        difficulty.getAsJsonObject("dynamicScaling").addProperty("dynamicScalingEnabled", false);
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty)
                .hordes(hordesConfig(1, new String[]{"undeadnights:horde_zombie", "4", "4"}))) {
            StateSaverAndLoader state = env.freshState();
            state.setCurrentHordeScale(1.0);
            player = testPlayer(helper, CENTRE, CENTRE);
            List<Entity> mobs = spawnHorde(level, player, state);
            check(mobs.size() == 4, "horde of 4 has " + mobs.size() + " mobs without dynamic scaling");
            discard(mobs);
        } finally {
            if (player != null) removePlayer(player);
            clearPlatform(helper);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeScalePerPlayerMakesHordesLarger(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject scaling = difficulty.getAsJsonObject("dynamicScaling");
        scaling.addProperty("dynamicScalingEnabled", true);
        scaling.addProperty("hordeScalePerPlayer", 0.5);
        scaling.addProperty("maxHordeScale", 2.0);
        ServerPlayer player = null;
        ServerPlayer second = null;
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty)
                .hordes(hordesConfig(1, new String[]{"undeadnights:horde_zombie", "4", "4"}))) {
            StateSaverAndLoader state = env.freshState();
            player = testPlayer(helper, CENTRE, CENTRE);
            second = testPlayer(helper, CENTRE + 1, CENTRE);
            int players = level.players().size();
            check(players >= 2, "test setup: " + players + " players in the level");
            long expected = Math.round(4 * (1.0 + Math.min(0.5 * (players - 1), 2.0)));
            List<Entity> mobs = spawnHorde(level, player, state);
            check(mobs.size() == expected, "horde of 4 with " + players + " players has " + mobs.size() + " mobs, expected " + expected);
            discard(mobs);
        } finally {
            if (player != null) removePlayer(player);
            if (second != null) removePlayer(second);
            clearPlatform(helper);
        }
        helper.succeed();
    }

    // ================================================================ lure effects (PR #3)

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void strongLureReplacesTheLureEffect(GameTestHelper helper) {
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(helper.getLevel().getServer())) {
            env.freshState();
            player = testPlayer(helper, CENTRE, CENTRE);
            player.addEffect(new MobEffectInstance(ModEffects.LURE_HORDE, 200));
            player.addEffect(new MobEffectInstance(ModEffects.STRONG_LURE_HORDE, 200));
            check(!player.hasEffect(ModEffects.LURE_HORDE), "lure effect still active next to the strong lure effect");
            check(player.hasEffect(ModEffects.STRONG_LURE_HORDE), "strong lure effect missing");
        } finally {
            if (player != null) removePlayer(player);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + LURE, structure = "undeadnights:platform", maxTicks = 100)
    public void strongLureRequestsHordeWithoutLureOption(GameTestHelper helper) {
        ServerPlayer player = tickedTestPlayer(helper, CENTRE, CENTRE);
        player.addEffect(new MobEffectInstance(ModEffects.STRONG_LURE_HORDE, 200));
        helper.runAfterDelay(3, () -> {
            check(UndeadNights.serverState.entitiesWithPendingHorde.contains(player.getUUID()),
                    "strong lure effect requested no horde while enableLureHordeEffect is off");
            removePlayer(player);
            helper.succeed();
        });
    }

    @GameTest(environment = "undeadnights:" + LURE, structure = "undeadnights:platform", maxTicks = 100)
    public void newStrongLureRequestsHordeAgain(GameTestHelper helper) {
        ServerPlayer player = tickedTestPlayer(helper, CENTRE, CENTRE);
        UUID uuid = player.getUUID();
        player.addEffect(new MobEffectInstance(ModEffects.STRONG_LURE_HORDE, 200));
        helper.runAfterDelay(3, () -> {
            check(UndeadNights.serverState.entitiesWithPendingHorde.contains(uuid), "first strong lure effect requested no horde");
            // the horde was spawned, the effect ran out
            UndeadNights.serverState.entitiesWithPendingHorde.remove(uuid);
            player.removeEffect(ModEffects.STRONG_LURE_HORDE);
            player.addEffect(new MobEffectInstance(ModEffects.STRONG_LURE_HORDE, 200));
        });
        helper.runAfterDelay(6, () -> {
            check(UndeadNights.serverState.entitiesWithPendingHorde.contains(uuid), "second strong lure effect requested no horde");
            removePlayer(player);
            helper.succeed();
        });
    }

    @GameTest(environment = "undeadnights:" + GRACE_LURE, structure = "undeadnights:platform", maxTicks = 100)
    public void strongLureRequestsNoHordeDuringGracePeriod(GameTestHelper helper) {
        ServerPlayer player = tickedTestPlayer(helper, CENTRE, CENTRE);
        player.addEffect(new MobEffectInstance(ModEffects.STRONG_LURE_HORDE, 200));
        helper.runAfterDelay(3, () -> {
            check(UndeadNights.serverState.isGracePeriodActive(), "test setup: grace period not active");
            check(!UndeadNights.serverState.entitiesWithPendingHorde.contains(player.getUUID()),
                    "strong lure effect requested a horde during the grace period");
            removePlayer(player);
            helper.succeed();
        });
    }

    // ================================================================ horde night logic (PR #1, #5, #8)

    /** Sets the time of day and runs the horde night logic once, like a level tick with doMobSpawning on. */
    static void tickAt(ServerLevel level, long dayTime) {
        setDayTime(level, dayTime);
        UndeadNights.hordeSpawner.tick(level, true);
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void gracePeriodCountsDownBeforeTheFirstHordeNight(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        try (TestEnv env = new TestEnv(level.getServer())) {
            StateSaverAndLoader state = env.freshState();
            state.setGracePeriod(2);
            state.setDaysCounter(1);
            tickAt(level, 12000);
            check(state.getGracePeriod() == 1, "grace period did not count down: " + state.getGracePeriod());
            check(!state.getHordeNight(), "horde night during the grace period");
            tickAt(level, 24000 + 1000);
            tickAt(level, 24000 + 12000);
            check(state.getGracePeriod() == 0, "grace period not over: " + state.getGracePeriod());
            check(state.getHordeNight(), "no horde night after the grace period");
        } finally {
            setDayTime(level, time);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void pendingWavesAreDroppedInTheMorning(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        try (TestEnv env = new TestEnv(level.getServer())) {
            StateSaverAndLoader state = env.freshState();
            UUID offlinePlayer = UUID.randomUUID();
            state.setHordeNight(true);
            state.entitiesWithPendingHorde.add(offlinePlayer);
            state.entitiesWithPendingWave.add(offlinePlayer);
            state.setPrevNormalizedTimeOfDay(22999);
            tickAt(level, 24000 + 23000 + 1000); // next morning
            check(!state.entitiesWithPendingHorde.contains(offlinePlayer), "pending wave of an offline player survived the morning");
            check(state.entitiesWithPendingWave.isEmpty(), "pending waves not cleared in the morning");
            check(!state.getHordeNight(), "horde night not over in the morning");
        } finally {
            setDayTime(level, time);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void waveWaitsForALivingPlayer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(level.getServer())) {
            StateSaverAndLoader state = env.freshState();
            check(level.getPlayers(LivingEntity::isAlive).isEmpty(), "test setup: players in the level");
            state.setHordeNight(true);
            state.setSpawnZombies(true);
            state.setHordesCounter(0);
            state.setPrevNormalizedTimeOfDay(12599);
            tickAt(level, 12600);
            check(state.getSpawnZombies() && state.getHordesCounter() == 0, "wave was used up without a living player");
            player = testPlayer(helper, CENTRE, CENTRE);
            tickAt(level, 12601);
            check(state.entitiesWithPendingHorde.contains(player.getUUID()), "player did not get the wave");
            check(!state.getSpawnZombies(), "wave not marked as spawned");
        } finally {
            setDayTime(level, time);
            if (player != null) removePlayer(player);
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void dayCounterSurvivesDifficultySwitchAndRestart(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        JsonObject difficulty = TestEnv.defaultDifficulty();
        TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordeNights").addProperty("daysBetweenHordeNights", 5);
        JsonObject second = new JsonObject();
        second.addProperty("difficultyName", "Level 2");
        JsonObject secondNights = new JsonObject();
        secondNights.addProperty("daysBetweenHordeNights", 3);
        second.add("difficultySettingsHordeNights", secondNights);
        difficulty.getAsJsonArray("difficultyLevels").add(second);
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty)) {
            StateSaverAndLoader state = env.freshState();
            state.setDaysCounter(2);
            state.setLastMaxDaysCounter(5);
            List<Component> output = runAsConsole(level, "undeadnights difficulty set 2");
            check(!hasKey(output, "command.failed"), "difficulty set failed: " + text(output));
            StateSaverAndLoader reloaded = TestEnv.saveAndLoad(state);
            env.restartServer(reloaded);
            check(UndeadNights.serverState == reloaded, "test setup: server state not used after the restart");
            check("Level 2".equals(currentLevel().getDifficultyName()), "difficulty level lost after the restart: " + currentLevel().getDifficultyName());
            check(reloaded.getDaysCounter() == 2, "day counter reset after difficulty switch and restart: " + reloaded.getDaysCounter());
        }
        helper.succeed();
    }

    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void changedGracePeriodStartsOverAndIsAnnouncedOnce(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(level.getServer())) {
            StateSaverAndLoader state = env.freshState(); // grace period 0 in the batch config
            state.setHordeNight(true);
            try (AutoCloseable grace = TestConfig.override("gracePeriodBeforeFirstHordeNight", 3)) {
                env.restartServer(TestEnv.saveAndLoad(state));
            }
            StateSaverAndLoader restarted = UndeadNights.serverState;
            check(restarted.getGracePeriod() == 3, "grace period did not start over: " + restarted.getGracePeriod());
            check(restarted.getGracePeriodNotice() == 3, "grace period change not marked for announcement");
            check(!restarted.getHordeNight(), "running horde night continues in the new grace period");
            player = testPlayer(helper, CENTRE, CENTRE);
            List<String> keys = chatKeys(player);
            check(keys.stream().filter("message.undeadnights.grace_period_changed"::equals).count() == 1,
                    "grace period change not announced once on login: " + keys);
            check(restarted.playersNotifiedAboutGracePeriod.contains(player.getUUID()), "player not remembered as notified");
        } catch (GameTestAssertException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            if (player != null) removePlayer(player);
        }
        helper.succeed();
    }

    // ================================================================ boss horde (PR #8)

    private static final String KEY_HORDE_SPAWNED = "message.undeadnights.horde_spawned";
    private static final String KEY_BOSS_HORDE_SPAWNED = "message.undeadnights.boss_horde_spawned";

    /** Difficulty config with the boss horde enabled (boss horde 2 = strays, normal horde 1 = husks). */
    static TestEnv bossHordeEnv(ServerLevel level) {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject hordes = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordes");
        hordes.addProperty("bossHordeEnabled", true);
        hordes.addProperty("bossHordeId", 2);
        hordes.add("listOfPossibleHordes", ints(1));
        return new TestEnv(level.getServer()).difficulty(difficulty)
                .hordes(hordesConfig(1, new String[]{"minecraft:husk", "2", "2"}, new String[]{"minecraft:stray", "2", "2"}));
    }

    /** Ids of the horde mobs spawned since {@code before} that have the player as target. */
    static List<String> hordeOf(ServerLevel level, StateSaverAndLoader state, Set<UUID> before, ServerPlayer player) {
        List<String> ids = new ArrayList<>();
        for (UUID uuid : state.spawnedHordeMobs) {
            if (!before.contains(uuid) && entity(level, uuid) instanceof Mob mob && mob.getTarget() == player) {
                ids.add(id(mob));
            }
        }
        return ids;
    }

    static void discardHordeMobs(ServerLevel level, StateSaverAndLoader state) {
        for (UUID uuid : List.copyOf(state.spawnedHordeMobs)) {
            Entity entity = entity(level, uuid);
            if (entity != null) entity.discard();
        }
    }

    /**
     * Horde night with three players: the boss wave goes to one player, at the same time another player gets a horde
     * by command and the third one by a lure effect. Only the selected player gets the boss horde and the boss message.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void onlyTheSelectedPlayerGetsTheBossHorde(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        try (TestEnv env = bossHordeEnv(level)) {
            StateSaverAndLoader state = env.freshState();
            stateRef[0] = state;
            for (int i = 0; i < 3; i++) {
                players.add(testPlayer(helper, CENTRE - 2 + 2 * i, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + i)));
            }
            players.forEach(UndeadNightsGameTests::chatKeys); // drop the login messages
            state.setHordeNight(true);
            HordeSpawner.bossHordeTime = 21500;
            state.setPrevNormalizedTimeOfDay(21499);
            tickAt(level, 21500); // boss window of the horde night
            check(state.isSpawnBossHorde(), "boss wave not triggered at bossHordeTime");
            ServerPlayer boss = players.stream().filter(p -> state.isBossHordeFor(p.getUUID())).findFirst().orElse(null);
            check(boss != null, "no player selected for the boss horde");
            List<ServerPlayer> others = players.stream().filter(p -> p != boss).toList();
            // the other two players get a horde in the same tick: one by command, one by a lure effect
            List<Component> output = runAsConsole(level, "undeadnights spawn_horde " + others.get(0).getGameProfile().name());
            check(!hasKey(output, "command.failed"), "spawn_horde failed: " + text(output));
            state.entitiesWithPendingHorde.add(others.get(1).getUUID()); // what the (strong) lure effect does
            Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
            tickAt(level, 21501);
            List<String> bossHorde = hordeOf(level, state, before, boss);
            check(!bossHorde.isEmpty() && bossHorde.stream().allMatch("minecraft:stray"::equals), "selected player did not get the boss horde: " + bossHorde);
            check(chatKeys(boss).contains(KEY_BOSS_HORDE_SPAWNED), "selected player did not get the boss horde message");
            for (ServerPlayer other : others) {
                List<String> horde = hordeOf(level, state, before, other);
                check(!horde.isEmpty() && horde.stream().allMatch("minecraft:husk"::equals), other.getGameProfile().name() + " did not get a normal horde: " + horde);
                List<String> keys = chatKeys(other);
                check(keys.contains(KEY_HORDE_SPAWNED) && !keys.contains(KEY_BOSS_HORDE_SPAWNED), other.getGameProfile().name() + " got the wrong message: " + keys);
            }
            check(!state.isBossHordeFor(boss.getUUID()), "boss horde still pending after it was spawned");
            // a later horde of the same night (e.g. a lure horde) is a normal horde again
            state.entitiesWithReceivedHorde.remove(boss.getUUID());
            state.entitiesWithPendingHorde.add(boss.getUUID());
            Set<UUID> beforeSecond = new HashSet<>(state.spawnedHordeMobs);
            tickAt(level, 21502);
            List<String> second = hordeOf(level, state, beforeSecond, boss);
            check(!second.isEmpty() && second.stream().allMatch("minecraft:husk"::equals), "second horde of the boss player is not a normal horde: " + second);
        } finally {
            setDayTime(level, time);
            if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
            players.forEach(UndeadNightsGameTests::removePlayer);
        }
        helper.succeed();
    }

    /**
     * The server is restarted after the boss wave was triggered but before it spawned: the boss horde still comes.
     * With hordeSpawnedMessageShowsDirection the boss horde message tells the direction too.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void bossHordeStillSpawnsAfterRestartInTheBossWindow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        ServerPlayer player = null;
        StateSaverAndLoader restarted = null;
        try (TestEnv env = bossHordeEnv(level);
             AutoCloseable showDirection = TestConfig.override("hordeSpawnedMessageShowsDirection", true)) {
            StateSaverAndLoader state = env.freshState();
            player = testPlayer(helper, CENTRE, CENTRE);
            chatKeys(player);
            state.setHordeNight(true);
            HordeSpawner.bossHordeTime = 21500;
            state.setPrevNormalizedTimeOfDay(21499);
            tickAt(level, 21500);
            check(state.isBossHordeFor(player.getUUID()), "test setup: boss wave not triggered");
            env.restartServer(TestEnv.saveAndLoad(state));
            restarted = UndeadNights.serverState;
            check(restarted.isBossHordeFor(player.getUUID()), "boss horde lost by the restart");
            Set<UUID> before = new HashSet<>(restarted.spawnedHordeMobs);
            tickAt(level, 21501);
            List<String> horde = hordeOf(level, restarted, before, player);
            check(!horde.isEmpty() && horde.stream().allMatch("minecraft:stray"::equals), "no boss horde after the restart: " + horde);
            List<String> keys = chatKeys(player);
            check(keys.contains(KEY_BOSS_HORDE_SPAWNED + "_direction"), "no boss horde message with the direction after the restart: " + keys);
        } catch (GameTestAssertException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            setDayTime(level, time);
            if (restarted != null) discardHordeMobs(level, restarted);
            if (player != null) removePlayer(player);
        }
        helper.succeed();
    }

    // ================================================================ random hordes (PR #5)

    /** Height of the pads that control where surface hordes can spawn: far above the generated terrain. */
    private static final int PAD_TOP = 250;

    /**
     * Fills the columns within 5 blocks around the player (the horde spawn distance is 4) up to {@link #PAD_TOP}:
     * stone, or two layers of water on stone. Surface hordes spawn on top of the highest block (heightmap),
     * so the player gets a horde only on stone when spawning in water is not allowed.
     */
    private static List<BlockPos> buildPad(ServerLevel level, ServerPlayer player, boolean water) {
        List<BlockPos> placed = new ArrayList<>();
        BlockPos centre = player.blockPosition();
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                for (int dy = -2; dy <= 0; dy++) {
                    BlockPos pos = new BlockPos(centre.getX() + dx, PAD_TOP + dy, centre.getZ() + dz);
                    BlockState block = (water && dy > -2)
                            ? Blocks.WATER.defaultBlockState()
                            : Blocks.STONE.defaultBlockState();
                    level.setBlock(pos, block, Block.UPDATE_CLIENTS);
                    placed.add(pos);
                }
            }
        }
        return placed;
    }

    /**
     * Random horde for two players: the first player in the list of players has no spawn location (deep water, spawning
     * in water is not allowed), the second one still gets the random horde.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void randomHordeSkipsAPlayerWithoutSpawnLocation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        List<BlockPos> pads = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject hordes = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordes");
        hordes.addProperty("enableRandomHordes", true);
        hordes.addProperty("chanceForRandomHorde", 100);
        try (TestEnv env = new TestEnv(level.getServer()).difficulty(difficulty).hordes(hordesConfig(1, new String[]{"minecraft:husk", "2", "2"}));
             AutoCloseable noWater = TestConfig.override("hordeWavesCanSpawnInWater", false)) {
            StateSaverAndLoader state = env.freshState();
            stateRef[0] = state;
            // the players are processed in the order they joined: the player without spawn location comes first
            ServerPlayer noSpawnLocation = testPlayer(helper, 5.5, 5.5, new GameProfile(UUID.randomUUID(), "test-player-water"));
            ServerPlayer other = testPlayer(helper, 18.5, 18.5, new GameProfile(UUID.randomUUID(), "test-player-stone"));
            players.add(noSpawnLocation);
            players.add(other);
            check(level.getPlayers(LivingEntity::isAlive).indexOf(noSpawnLocation) < level.getPlayers(LivingEntity::isAlive).indexOf(other),
                    "test setup: the player without spawn location is not processed first");
            pads.addAll(buildPad(level, noSpawnLocation, true));
            pads.addAll(buildPad(level, other, false));
            check(SpawnProcess.synchronousHordeSpawner(level, noSpawnLocation, new RandomExtention()) == HordeSpawner.SpawnHordeResult.FAILED,
                    "test setup: the player on the water pad has a spawn location");
            // a normal night that is not a horde night, the random horde is tried once at night
            state.setDaysCounter(3);
            state.setHordeNight(false);
            state.setTryToSpawnRandomHorde(true);
            state.setPrevNormalizedTimeOfDay(12999);
            Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
            tickAt(level, 13000);
            check(!state.getTryToSpawnRandomHorde(), "random horde was not tried");
            check(hordeOf(level, state, before, noSpawnLocation).isEmpty(), "the player without spawn location got a horde");
            List<String> horde = hordeOf(level, state, before, other);
            check(!horde.isEmpty() && horde.stream().allMatch("minecraft:husk"::equals), "the second player did not get the random horde: " + horde);
        } catch (GameTestAssertException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            setDayTime(level, time);
            if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
            for (BlockPos pos : pads) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            players.forEach(UndeadNightsGameTests::removePlayer);
        }
        helper.succeed();
    }

    // ================================================================ horde mob counter (PR #9)

    /**
     * A world is closed while the horde is loaded and opened again. When a world is closed, entities in chunks that are
     * still loaded are saved without being unloaded, so they are not subtracted from the counter. After reopening,
     * the counter must equal the number of loaded horde mobs (not double), and be 0 once they are killed.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void spawnCounterIsCorrectAfterReopeningTheWorld(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = null;
        List<Entity> mobs = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "3", "3"}))) {
            StateSaverAndLoader state = env.freshState();
            stateRef[0] = state;
            player = testPlayer(helper, CENTRE, CENTRE);
            int counterBefore = UndeadNights.globalSpawnCounter;
            mobs.addAll(spawnHorde(level, player, state));
            int count = mobs.size();
            check(count == 3, "test setup: horde with " + count + " mobs instead of 3");
            check(UndeadNights.globalSpawnCounter == counterBefore + count, "counter after the spawn: " + UndeadNights.globalSpawnCounter + ", expected " + (counterBefore + count));

            // a baby husk spawns as a chicken jockey now and then: always one here, so the test does not depend on it
            Entity chicken = EntityTypes.CHICKEN.create(level, EntitySpawnReason.COMMAND);
            check(chicken != null, "test setup: no chicken");
            chicken.snapTo(mobs.get(0).getX(), mobs.get(0).getY(), mobs.get(0).getZ(), 0, 0);
            level.addFreshEntity(chicken);
            check(mobs.get(0).startRiding(chicken, true, false), "test setup: husk does not ride the chicken");

            // close the world: the mobs are saved and leave the level without being unloaded from their chunk
            List<CompoundTag> saved = new ArrayList<>();
            for (Entity mob : mobs) {
                // a passenger is saved with its vehicle (save() refuses it), the test only needs the horde mob
                Entity vehicle = mob.getVehicle();
                mob.stopRiding();
                if (vehicle != null) vehicle.discard();
                net.minecraft.world.level.storage.TagValueOutput output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
                check(mob.save(output), "could not save " + mob);
                CompoundTag tag = output.buildResult();
                saved.add(tag);
                mob.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            }
            mobs.clear();

            // open the world again: server start with the saved state, then the saved mobs join the level
            env.restartServer(TestEnv.saveAndLoad(state));
            StateSaverAndLoader reopened = UndeadNights.serverState;
            stateRef[0] = reopened;
            for (CompoundTag tag : saved) {
                Entity mob = EntityType.loadEntityRecursive(tag, level, new EntitySpawnRequest(EntitySpawnReason.LOAD, false), e -> e);
                check(mob != null && reopened.spawnedHordeMobs.contains(mob.getUUID()), "saved horde mob is not known after reopening");
                check(level.addFreshEntity(mob), "could not load " + mob);
                mobs.add(mob);
            }
            check(UndeadNights.globalSpawnCounter == count, "counter after reopening: " + UndeadNights.globalSpawnCounter + ", expected " + count);
            String status = text(runAsConsole(level, "undeadnights status"));
            check(status.contains("SpawnCounter: " + count + " "), "status after reopening: " + status);

            for (Entity mob : mobs) {
                mob.remove(Entity.RemovalReason.KILLED); // what happens at the end of the death animation
            }
            check(UndeadNights.globalSpawnCounter == 0, "counter after killing all horde mobs: " + UndeadNights.globalSpawnCounter);
            check(mobs.stream().noneMatch(m -> reopened.spawnedHordeMobs.contains(m.getUUID())), "killed horde mobs are still in the list of horde mobs");
        } finally {
            discard(mobs);
            if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
            if (player != null) removePlayer(player);
        }
        helper.succeed();
    }

    /**
     * A horde mob goes to the End and back (like through a portal): it is copied to the other dimension with the same
     * UUID, so the counter stays the same and the mob stays a horde mob. Killing it there subtracts it once.
     * <p>
     * In the game a mob only goes through a portal from a chunk where it is ticking, so the chunk where it arrives
     * in the End is force loaded first; the test waits until it ticks entities and then runs in a single tick.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 400)
    public void spawnCounterIsCorrectAfterChangingDimensions(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerLevel end = level.getServer().getLevel(net.minecraft.world.level.Level.END);
        check(end != null, "test setup: the server has no End");
        ChunkPos endChunk = ChunkPos.containing(ServerLevel.END_SPAWN_POINT);
        boolean wasForced = end.getForceLoadedChunks().contains(endChunk.pack());
        end.setChunkForced(endChunk.x(), endChunk.z(), true);
        // since 1.21.9 the spawn chunks of the Overworld are not kept loaded: the End portal leads there
        ChunkPos spawnChunk = ChunkPos.containing(level.getRespawnData().pos());
        boolean spawnWasForced = level.getForceLoadedChunks().contains(spawnChunk.pack());
        level.setChunkForced(spawnChunk.x(), spawnChunk.z(), true);
        runWhen(helper, () -> end.isPositionEntityTicking(ServerLevel.END_SPAWN_POINT)
                && level.isPositionEntityTicking(level.getRespawnData().pos()), () -> {
            try {
                changeDimensionsAndCount(helper, end);
            } finally {
                if (!wasForced) end.setChunkForced(endChunk.x(), endChunk.z(), false);
                if (!spawnWasForced) level.setChunkForced(spawnChunk.x(), spawnChunk.z(), false);
            }
            helper.succeed();
        });
    }

    /** Runs the action in the first tick in which the condition is true. */
    static void runWhen(GameTestHelper helper, java.util.function.BooleanSupplier condition, Runnable action) {
        helper.runAfterDelay(1, () -> {
            if (condition.getAsBoolean()) action.run();
            else runWhen(helper, condition, action);
        });
    }

    private static void changeDimensionsAndCount(GameTestHelper helper, ServerLevel end) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = null;
        List<Entity> mobs = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "2", "2"}))) {
            StateSaverAndLoader state = env.freshState();
            stateRef[0] = state;
            player = testPlayer(helper, CENTRE, CENTRE);
            int counterBefore = UndeadNights.globalSpawnCounter;
            mobs.addAll(spawnHorde(level, player, state));
            check(mobs.size() == 2, "test setup: horde with " + mobs.size() + " mobs instead of 2");
            int expected = counterBefore + 2;
            check(UndeadNights.globalSpawnCounter == expected, "counter after the spawn: " + UndeadNights.globalSpawnCounter + ", expected " + expected);

            Entity traveller = mobs.get(0);
            UUID uuid = traveller.getUUID();
            for (ServerLevel destination : new ServerLevel[]{end, level, end}) {
                // like an End portal: into the End at its spawn point, out of the End at the spawn of the Overworld
                net.minecraft.world.level.portal.TeleportTransition transition = ((net.minecraft.world.level.block.EndPortalBlock) Blocks.END_PORTAL)
                        .getPortalDestination((ServerLevel) traveller.level(), traveller, traveller.blockPosition());
                check(transition != null && transition.newLevel() == destination, "test setup: the End portal does not lead to " + destination.dimension().identifier());
                Entity moved = traveller.teleport(transition);
                check(moved != null && moved.level() == destination, "horde mob did not change to " + destination.dimension().identifier());
                check(moved.getUUID().equals(uuid), "horde mob has a new UUID after changing dimensions");
                check(state.spawnedHordeMobs.contains(uuid), "horde mob is no longer a horde mob in " + destination.dimension().identifier());
                check(UndeadNights.globalSpawnCounter == expected, "counter after changing to " + destination.dimension().identifier() + ": "
                        + UndeadNights.globalSpawnCounter + ", expected " + expected);
                mobs.set(0, moved);
                traveller = moved;
            }
            traveller.remove(Entity.RemovalReason.KILLED); // killed in the End
            check(UndeadNights.globalSpawnCounter == expected - 1, "counter after killing the mob in the End: " + UndeadNights.globalSpawnCounter + ", expected " + (expected - 1));
            check(!state.spawnedHordeMobs.contains(uuid), "killed horde mob is still in the list of horde mobs");
            mobs.get(1).remove(Entity.RemovalReason.KILLED);
            check(UndeadNights.globalSpawnCounter == counterBefore, "counter after killing all horde mobs: " + UndeadNights.globalSpawnCounter + ", expected " + counterBefore);
        } finally {
            discard(mobs);
            if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
            if (player != null) removePlayer(player);
        }
    }

    // ================================================================ server state (save file)

    /** A data storage in its own folder: saves and loads the state through a file, like the world does. */
    private static net.minecraft.world.level.storage.SavedDataStorage storageIn(MinecraftServer server, java.nio.file.Path folder) {
        return new net.minecraft.world.level.storage.SavedDataStorage(folder, server.getFixerUpper(), server.registryAccess());
    }

    /** Saves the state to a file in the folder (only if it is marked as changed, like an autosave) and loads it from there. */
    private static StateSaverAndLoader saveToFileAndLoad(MinecraftServer server, java.nio.file.Path folder, StateSaverAndLoader state) {
        net.minecraft.world.level.storage.SavedDataStorage storage = storageIn(server, folder);
        storage.set(StateSaverAndLoader.createStateType(), state);
        storage.saveAndJoin();
        StateSaverAndLoader loaded = storageIn(server, folder).get(StateSaverAndLoader.createStateType());
        check(loaded != null, "no state file was written");
        return loaded;
    }

    private static java.nio.file.Path tempFolder() {
        try {
            return Files.createTempDirectory("undeadnights-gametest-state");
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void deleteFolder(java.nio.file.Path folder) {
        try (java.util.stream.Stream<java.nio.file.Path> files = Files.walk(folder)) {
            files.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
        } catch (java.io.IOException e) {
            UndeadNights.LOGGER.warn("Could not delete {}", folder, e);
        }
    }

    /** All fields of the state class (not the dirty flag of SavedData). */
    private static List<Field> stateFields() {
        List<Field> fields = new ArrayList<>();
        for (Field f : StateSaverAndLoader.class.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            fields.add(f);
        }
        return fields;
    }

    /**
     * Every field of the state gets a value that differs from its default, the state is saved to a file and loaded
     * again: all fields must have the same value. A new field that is not saved or not loaded makes this test fail.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void everyStateFieldSurvivesSaveAndLoad(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        java.nio.file.Path folder = tempFolder();
        try {
            StateSaverAndLoader state = new StateSaverAndLoader();
            StateSaverAndLoader defaults = new StateSaverAndLoader();
            int n = 0;
            for (Field f : stateFields()) {
                n++;
                Class<?> type = f.getType();
                Object value;
                if (type == int.class) value = 1000 + n;
                else if (type == long.class) value = 100000L + n;
                else if (type == double.class) value = n + 0.25;
                else if (type == boolean.class) value = !f.getBoolean(defaults);
                else if (type == UUID.class) value = UUID.randomUUID();
                else if (Set.class.isAssignableFrom(type)) value = new HashSet<>(Set.of(UUID.randomUUID(), UUID.randomUUID()));
                else if (java.util.Map.class.isAssignableFrom(type)) {
                    // UUID -> set of UUIDs, UUID -> Integer or UUID -> UUID
                    java.lang.reflect.Type valueType = ((java.lang.reflect.ParameterizedType) f.getGenericType()).getActualTypeArguments()[1];
                    java.util.Map<UUID, Object> map = new java.util.HashMap<>();
                    for (int i = 0; i < 2; i++) {
                        if (valueType == Integer.class) map.put(UUID.randomUUID(), n * 10 + i);
                        else if (valueType == UUID.class) map.put(UUID.randomUUID(), UUID.randomUUID());
                        else if (valueType instanceof java.lang.reflect.ParameterizedType p && Set.class.isAssignableFrom((Class<?>) p.getRawType()))
                            map.put(UUID.randomUUID(), new HashSet<>(Set.of(UUID.randomUUID(), UUID.randomUUID())));
                        else throw new GameTestAssertException(net.minecraft.network.chat.Component.literal("field " + f.getName() + " has a map type the test does not know: " + f.getGenericType()), 0);
                    }
                    value = map;
                }
                else throw new GameTestAssertException(net.minecraft.network.chat.Component.literal("field " + f.getName() + " has a type the test does not know: " + type.getName()), 0);
                if (type == boolean.class || type == UUID.class) {
                    f.set(state, value);
                } else if (Set.class.isAssignableFrom(type)) {
                    @SuppressWarnings("unchecked") Set<UUID> set = (Set<UUID>) f.get(state);
                    set.addAll((Set<UUID>) value);
                } else if (java.util.Map.class.isAssignableFrom(type)) {
                    @SuppressWarnings("unchecked") java.util.Map<UUID, Object> map = (java.util.Map<UUID, Object>) f.get(state);
                    map.putAll((java.util.Map<UUID, Object>) value);
                } else {
                    f.set(state, value);
                }
            }
            state.setDirty();
            StateSaverAndLoader loaded = saveToFileAndLoad(server, folder, state);
            List<String> lost = new ArrayList<>();
            for (Field f : stateFields()) {
                if (!java.util.Objects.equals(f.get(state), f.get(loaded))) {
                    lost.add(f.getName() + " (saved " + f.get(state) + ", loaded " + f.get(loaded) + ")");
                }
            }
            check(lost.isEmpty(), "fields not saved or not loaded: " + lost);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        } finally {
            deleteFolder(folder);
        }
        helper.succeed();
    }

    /**
     * spawn_horde works at any time of day, also outside of a horde night and during the grace period, and again for a
     * player who already got a horde. It only fails if no spawn position is found.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void spawnHordeCommandWorksAtAnyTimeOfDay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        ServerPlayer player = null;
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "2", "2"}))) {
            StateSaverAndLoader state = env.freshState();
            stateRef[0] = state;
            state.setGracePeriod(3);
            player = testPlayer(helper, CENTRE, CENTRE);
            chatKeys(player); // drop the login messages
            for (long dayTime : new long[]{1000, 6000, 18000, 6000}) {
                String when = "time " + dayTime;
                check(!state.getHordeNight() && state.isGracePeriodActive(), when + ": test setup: horde night or no grace period");
                List<Component> output = runAsConsole(level, "undeadnights spawn_horde " + player.getGameProfile().name());
                check(!hasKey(output, "command.failed"), when + ": spawn_horde failed: " + text(output));
                check(state.entitiesWithPendingHorde.contains(player.getUUID()), when + ": spawn_horde requested no horde: " + text(output));
                Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                state.setPrevNormalizedTimeOfDay(dayTime - 1);
                tickAt(level, dayTime);
                List<UUID> spawned = state.spawnedHordeMobs.stream().filter(u -> !before.contains(u)).toList();
                check(spawned.size() == 2, when + ": " + spawned.size() + " horde mobs spawned instead of 2");
                ServerPlayer target = player;
                check(spawned.stream().allMatch(u -> target.getUUID().equals(state.hordeMobTargetPlayers.get(u))), when + ": horde mobs do not remember their player");
                check(chatKeys(player).contains(KEY_HORDE_SPAWNED), when + ": no horde message");
                check(!state.entitiesWithPendingHorde.contains(player.getUUID()), when + ": horde still pending");
                discardHordeMobs(level, state);
            }
        } finally {
            setDayTime(level, time);
            if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
            if (player != null) removePlayer(player);
        }
        helper.succeed();
    }

    private static final String KEY_COMMAND_MOD_DISABLED = "message.undeadnights.command_spawn_horde_mod_disabled";
    private static final String KEY_COMMAND_MOB_SPAWNING_OFF = "message.undeadnights.command_spawn_horde_mob_spawning_off";
    private static final String KEY_COMMAND_HORDE_FAILED = "message.undeadnights.command_spawn_horde_failed";
    private static final String KEY_COMMAND_HORDE_FAILED_FOR = "message.undeadnights.command_spawn_horde_failed_for";

    /**
     * spawn_horde says why no horde comes and requests none (otherwise the horde would stay pending and come at any
     * later time): with the mod disabled and with spawn_monsters off, unless ignoreDoMobSpawningGamerule is on.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void spawnHordeCommandSaysWhyNoHordeComes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = null;
        try (TestEnv env = new TestEnv(level.getServer())) {
            StateSaverAndLoader state = env.freshState();
            player = testPlayer(helper, CENTRE, CENTRE);
            String[] commands = {"undeadnights spawn_horde", "undeadnights spawn_horde " + player.getGameProfile().name()};
            try (AutoCloseable disabled = TestConfig.override("undeadNightsEnabled", false)) {
                for (String command : commands) {
                    List<Component> output = runAsConsole(level, command);
                    check(hasKey(output, KEY_COMMAND_MOD_DISABLED) && output.size() == 1, "'" + command + "' with the mod disabled: " + text(output));
                    check(state.entitiesWithPendingHorde.isEmpty(), "'" + command + "' requested a horde with the mod disabled");
                }
            }
            // spawn_monsters and ignoreDoMobSpawningGamerule are off in the tests (commonSetup)
            check(!level.getServer().overworld().getGameRules().get(GameRules.SPAWN_MONSTERS), "test setup: spawn_monsters is on");
            for (String command : commands) {
                List<Component> output = runAsConsoleAsIs(level, command);
                check(hasKey(output, KEY_COMMAND_MOB_SPAWNING_OFF) && output.size() == 1, "'" + command + "' with spawn_monsters off: " + text(output));
                check(state.entitiesWithPendingHorde.isEmpty(), "'" + command + "' requested a horde with spawn_monsters off");
            }
            try (AutoCloseable ignore = TestConfig.override("ignoreDoMobSpawningGamerule", true)) {
                for (String command : commands) {
                    List<Component> output = runAsConsoleAsIs(level, command);
                    check(!hasKey(output, KEY_COMMAND_MOB_SPAWNING_OFF) && state.entitiesWithPendingHorde.contains(player.getUUID()),
                            "'" + command + "' with spawn_monsters off and ignoreDoMobSpawningGamerule: " + text(output));
                    state.entitiesWithPendingHorde.clear();
                }
            }
        } catch (GameTestAssertException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            net.petemc.undeadnights.command.SpawnHordeCommand.clearAllPendingCommandHordes();
            if (player != null) removePlayer(player);
        }
        helper.succeed();
    }

    /**
     * A horde requested by command that can not spawn (no spawn location: deep water, spawning in water is not allowed):
     * the player is told, and the console that gave the command too, with the name of the player. A player who
     * requested his own horde gets the message only once.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void failedCommandHordeIsReportedToTheSourceOfTheCommand(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = null;
        List<BlockPos> pad = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        try (TestEnv env = new TestEnv(level.getServer()).hordes(hordesConfig(1, new String[]{"minecraft:husk", "2", "2"}));
             AutoCloseable noWater = TestConfig.override("hordeWavesCanSpawnInWater", false)) {
            StateSaverAndLoader state = env.freshState();
            stateRef[0] = state;
            player = testPlayer(helper, 5.5, 5.5);
            ServerPlayer target = player;
            String name = player.getGameProfile().name();
            chatKeys(player); // drop the login messages
            pad.addAll(buildPad(level, player, true));
            state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L); // the time of day does not change
            // by the console
            List<Component> output = runAsConsole(level, "undeadnights spawn_horde " + name);
            check(state.entitiesWithPendingHorde.contains(player.getUUID()), "test setup: no horde requested: " + text(output));
            UndeadNights.hordeSpawner.tick(level, true);
            check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "the horde is still pending");
            check(state.spawnedHordeMobs.isEmpty(), "test setup: the horde spawned");
            check(chatKeys(player).contains(KEY_COMMAND_HORDE_FAILED), "the player was not told that the horde failed");
            Component failed = output.stream().filter(m -> KEY_COMMAND_HORDE_FAILED_FOR.equals(translationKey(m))).findFirst().orElse(null);
            check(failed != null && java.util.Arrays.stream(translationArgs(failed)).anyMatch(a -> (a instanceof Component c ? c.getString() : String.valueOf(a)).contains(name)),
                    "the console was not told that the horde for " + name + " failed: " + text(output));
            // by the player himself
            withDoMobSpawning(level, () -> {
                level.getServer().getCommands().performPrefixedCommand(target.createCommandSourceStack().withPermission(net.minecraft.server.permissions.LevelBasedPermissionSet.OWNER), "undeadnights spawn_horde " + name);
                return null;
            });
            check(state.entitiesWithPendingHorde.contains(player.getUUID()), "test setup: no horde requested by the player");
            UndeadNights.hordeSpawner.tick(level, true);
            List<String> keys = chatKeys(player);
            check(keys.stream().filter(KEY_COMMAND_HORDE_FAILED::equals).count() == 1 && !keys.contains(KEY_COMMAND_HORDE_FAILED_FOR),
                    "the player who requested his own horde got: " + keys);
        } catch (GameTestAssertException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
            for (BlockPos pos : pad) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            if (player != null) removePlayer(player);
        }
        helper.succeed();
    }

    /**
     * A horde requested by command while the time of day does not change (doDaylightCycle false): the pending horde and
     * the spawned horde mobs must be in the next save, also when nothing else in the state changed since the last save.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeSpawnedWhileTimeStandsStillIsSaved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        java.nio.file.Path folder = tempFolder();
        ServerPlayer player = null;
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        try (TestEnv env = new TestEnv(server).hordes(hordesConfig(1, new String[]{"minecraft:husk", "2", "2"}))) {
            StateSaverAndLoader state = env.freshState();
            stateRef[0] = state;
            player = testPlayer(helper, CENTRE, CENTRE);
            state.setPrevNormalizedTimeOfDay(level.getOverworldClockTime() % 24000L); // the time of day does not change
            net.minecraft.world.level.storage.SavedDataStorage storage = storageIn(server, folder);
            storage.set(StateSaverAndLoader.createStateType(), state);
            storage.saveAndJoin(); // autosave, nothing changes in the state after it except the horde

            List<Component> output = runAsConsole(level, "undeadnights spawn_horde " + player.getGameProfile().name());
            check(!hasKey(output, "command.failed"), "spawn_horde failed: " + text(output));
            StateSaverAndLoader afterCommand = saveToFileAndLoad(server, folder, state);
            check(afterCommand.entitiesWithPendingHorde.contains(player.getUUID()), "the pending horde of the command is not in the save");

            Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
            UndeadNights.hordeSpawner.tick(level, true); // same time of day: only the pending horde is processed
            List<UUID> spawned = state.spawnedHordeMobs.stream().filter(u -> !before.contains(u)).toList();
            check(spawned.size() == 2, "test setup: " + spawned.size() + " horde mobs spawned instead of 2");
            StateSaverAndLoader afterSpawn = saveToFileAndLoad(server, folder, state);
            check(afterSpawn.spawnedHordeMobs.containsAll(spawned), "the spawned horde mobs are not in the save");
            check(!afterSpawn.entitiesWithPendingHorde.contains(player.getUUID()), "the horde is still pending in the save");
        } finally {
            if (stateRef[0] != null) discardHordeMobs(level, stateRef[0]);
            if (player != null) removePlayer(player);
            deleteFolder(folder);
        }
        helper.succeed();
    }

    /** A save from 2.2.x has none of the keys added in 2.3.0: the state loads with their defaults. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void stateFromAnOlderVersionLoadsWithDefaults(GameTestHelper helper) {
        StateSaverAndLoader state = new StateSaverAndLoader();
        state.setDaysCounter(2);
        state.setHordeNight(true);
        state.setSpawnBossHorde(true);
        state.setBossHordePlayer(UUID.randomUUID()); // saved only when set, the old save had none
        net.minecraft.nbt.CompoundTag tag = state.save();
        for (String key : new String[]{"gracePeriodNotice", "playersNotifiedAboutGracePeriod", "bossHordePlayer", "currentHordeScale"}) {
            removeStateKey(tag, key);
        }
        StateSaverAndLoader loaded = StateSaverAndLoader.load(tag);
        check(loaded.getDaysCounter() == 2 && loaded.getHordeNight() && loaded.isSpawnBossHorde(), "values of the old save were not loaded");
        check(loaded.getGracePeriodNotice() == -1, "grace period notice from an old save: " + loaded.getGracePeriodNotice());
        check(loaded.playersNotifiedAboutGracePeriod.isEmpty(), "notified players from an old save");
        check(loaded.getCurrentHordeScale() == 0.0, "horde scale from an old save: " + loaded.getCurrentHordeScale());
        check(!loaded.isBossHordeFor(UUID.randomUUID()), "boss horde for a player from an old save without boss player");
        helper.succeed();
    }
}
