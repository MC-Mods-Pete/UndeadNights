package net.petemc.undeadnights.gametest;

import net.minecraft.world.entity.EntityTypes;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.casts.UndeadNightsExtendedPlayer;
import net.petemc.undeadnights.effect.ModEffects;
import net.petemc.undeadnights.util.RandomExtention;
import net.petemc.undeadnights.util.SpawnProcess;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.chatKeys;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.chatMessages;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hasKey;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.text;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.hordesConfig;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.ints;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.removePlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runAsConsole;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.runWhen;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;

/**
 * Hordes in other dimensions (option hordeDimensions): spawn search in the End (only on ground, never over the void)
 * and in the Nether (always the cave search, the heightmap ends on the roof there), lure effects and spawn_horde in
 * dimensions without hordes. The areas in the other dimension are force loaded first; each test waits until they tick
 * entities and then runs in a single tick.
 */
public class UndeadNightsDimensionTests {
    private static final String KEY_HORDE_SPAWNED = "message.undeadnights.horde_spawned";
    private static final String HUSKS = hordesConfig(1, new String[]{"minecraft:husk", "3", "3"});
    private static final int DISTANCE_MIN = 6;
    private static final int DISTANCE_MAX = 7;

    /** Runs a test body that uses a TestEnv and turns the checked exception of close() into a test failure. */
    private interface Body {
        void run() throws Exception;
    }

    /**
     * Force loads the chunks around {@code centre} (radius in blocks) in the level, waits until they tick entities,
     * then runs the body in one tick and unloads the chunks again.
     */
    /** Number of running tests that need a force loaded chunk, by level and chunk; tests of a batch share areas. */
    private static final java.util.Map<ResourceKey<Level>, java.util.Map<Long, Integer>> CHUNK_USERS = new java.util.HashMap<>();
    /** Chunks forced by these tests (not by someone else before), they are released when no test needs them. */
    private static final Set<String> FORCED_BY_TESTS = new HashSet<>();

    private static void inLoadedArea(GameTestHelper helper, ServerLevel level, BlockPos centre, int radius, Body body) {
        List<ChunkPos> chunks = new ArrayList<>();
        java.util.Map<Long, Integer> users = CHUNK_USERS.computeIfAbsent(level.dimension(), k -> new java.util.HashMap<>());
        for (int x = (centre.getX() - radius) >> 4; x <= (centre.getX() + radius) >> 4; x++) {
            for (int z = (centre.getZ() - radius) >> 4; z <= (centre.getZ() + radius) >> 4; z++) {
                ChunkPos chunk = new ChunkPos(x, z);
                chunks.add(chunk);
                if (users.merge(chunk.pack(), 1, Integer::sum) == 1 && !level.getForceLoadedChunks().contains(chunk.pack())) {
                    level.setChunkForced(x, z, true);
                    FORCED_BY_TESTS.add(level.dimension().identifier() + "/" + chunk.pack());
                }
            }
        }
        // A fresh world has to generate the area first, which takes real time, while the GameTest server ticks as
        // fast as it can: the 400 ticks of a test can be over before the chunks tick entities. Generate the area and
        // the 2 chunks around it (needed for entity ticking) now, on the server thread.
        int minX = ((centre.getX() - radius) >> 4) - 2, maxX = ((centre.getX() + radius) >> 4) + 2;
        int minZ = ((centre.getZ() - radius) >> 4) - 2, maxZ = ((centre.getZ() + radius) >> 4) + 2;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                level.getChunk(x, z);
            }
        }
        // wait for all chunks of the area: another test of the batch may have forced them, they may not tick yet
        runWhen(helper, () -> chunks.stream().allMatch(c -> level.isPositionEntityTicking(c.getMiddleBlockPosition(centre.getY()))), () -> {
            try {
                body.run();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            } finally {
                for (ChunkPos c : chunks) {
                    if (users.merge(c.pack(), -1, Integer::sum) <= 0) {
                        users.remove(c.pack());
                        if (FORCED_BY_TESTS.remove(level.dimension().identifier() + "/" + c.pack())) {
                            level.setChunkForced(c.x(), c.z(), false);
                        }
                    }
                }
            }
            helper.succeed();
        });
    }

    private static ServerLevel dimension(GameTestHelper helper, ResourceKey<Level> key) {
        ServerLevel level = helper.getLevel().getServer().getLevel(key);
        check(level != null, "test setup: the server has no " + key.identifier());
        return level;
    }

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, BlockState state) {
        for (BlockPos pos : BlockPos.betweenClosed(from, to)) {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        }
    }

    /** A test player moved to the position in the level. */
    private static ServerPlayer playerAt(GameTestHelper helper, ServerLevel level, BlockPos feet, List<ServerPlayer> players) {
        ServerPlayer player = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-" + players.size()));
        players.add(player);
        player.teleportTo(level, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5, java.util.Set.of(), 0, 0, true);
        check(player.level() == level, "test setup: player not in " + level.dimension().identifier());
        chatKeys(player);
        return player;
    }

    /** Lets the spawner process the pending horde of the player (time of day stands still), at most {@code ticks} times. */
    private static void processPendingHorde(StateSaverAndLoader state, ServerPlayer player, int ticks) {
        state.setPrevNormalizedTimeOfDay(player.level().getServer().overworld().getOverworldClockTime() % 24000L);
        state.entitiesWithPendingHorde.add(player.getUUID());
        for (int i = 0; i < ticks && state.entitiesWithPendingHorde.contains(player.getUUID()); i++) {
            UndeadNights.hordeSpawner.tick(player.level().getServer().overworld(), true);
        }
    }

    private static List<Mob> newHordeMobs(ServerLevel level, StateSaverAndLoader state, Set<UUID> before, AABB area) {
        return level.getEntitiesOfClass(Mob.class, area, m -> state.spawnedHordeMobs.contains(m.getUUID()) && !before.contains(m.getUUID()));
    }

    /**
     * End with hordeDimensions including it: a stone floor only on one side of the player, void on the other side.
     * The horde spawns, and every mob stands on the floor, never over the void (no ground check: the heightmap is the
     * bottom of the world there).
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 400)
    public void hordeInTheEndSpawnsOnlyOnGround(GameTestHelper helper) {
        ServerLevel end = dimension(helper, Level.END);
        BlockPos centre = new BlockPos(500, 64, 0); // void between the main island and the outer islands
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> mobs = new ArrayList<>();
        inLoadedArea(helper, end, centre, 16, () -> {
            try (TestEnv env = new TestEnv(end.getServer()).hordes(HUSKS);
                 AutoCloseable dimensions = TestConfig.override("hordeDimensions", List.of("minecraft:overworld", "minecraft:the_end"));
                 AutoCloseable min = TestConfig.override("distanceMin", DISTANCE_MIN);
                 AutoCloseable max = TestConfig.override("distanceMax", DISTANCE_MAX)) {
                // the whole column down to the bottom of the world: since 26.3 there is end stone far below (y 3) here
                fill(end, new BlockPos(centre.getX() - 16, end.getMinY(), centre.getZ() - 16), centre.offset(16, 8, 16), Blocks.AIR.defaultBlockState());
                fill(end, centre.offset(-12, -1, -12), centre.offset(12, -1, 0), Blocks.STONE.defaultBlockState());
                ServerPlayer player = playerAt(helper, end, centre.offset(0, 0, -1), players);
                StateSaverAndLoader state = env.freshState();
                AABB area = new AABB(centre).inflate(20, 80, 20);
                int hordes = 0;
                for (int i = 0; i < 12; i++) {
                    Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                    processPendingHorde(state, player, 1);
                    List<Mob> spawned = newHordeMobs(end, state, before, area);
                    mobs.addAll(spawned);
                    if (!spawned.isEmpty()) hordes++;
                    for (Mob mob : spawned) {
                        check(mob.blockPosition().getY() == centre.getY() && end.getBlockState(mob.blockPosition().below()).is(Blocks.STONE),
                                "horde mob in the End not on the floor: " + mob.blockPosition() + " on " + end.getBlockState(mob.blockPosition().below()) + " (floor at y " + (centre.getY() - 1) + ", z <= 0)");
                    }
                    mobs.forEach(Entity::discard);
                }
                check(hordes >= 3, "only " + hordes + " of 12 hordes spawned in the End");
                check(chatKeys(player).contains(KEY_HORDE_SPAWNED), "no horde spawned message in the End");
            } finally {
                mobs.forEach(Entity::discard);
                fill(end, centre.offset(-12, -1, -12), centre.offset(12, -1, 0), Blocks.AIR.defaultBlockState());
                players.forEach(UndeadNightsGameTests::removePlayer);
            }
        });
    }

    /**
     * Nether with hordeDimensions including it: the player is in a closed room under the Nether roof, cave spawning
     * is off and the player has no cave flag. The horde still uses the cave search (dimension with a ceiling) and
     * spawns in the room, not on top of the Nether roof.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 400)
    public void hordeInTheNetherUsesTheCaveSearch(GameTestHelper helper) {
        netherRoomHorde(helper, HUSKS, null, spawned ->
                check(spawned.size() == 3, "horde in the Nether: " + spawned.size() + " mobs at " + spawned.stream().map(Entity::blockPosition).toList()));
    }

    /** Spawns one horde for a player in a closed stone room under the Nether roof and checks the mobs are in it. */
    private static void netherRoomHorde(GameTestHelper helper, String hordesJson, JsonObject difficulty, java.util.function.Consumer<List<Mob>> checks) {
        ServerLevel nether = dimension(helper, Level.NETHER);
        BlockPos centre = new BlockPos(200, 70, 200);
        int half = 14;
        int shell = 5; // thick walls: a partial path from a natural cave next to a thin wall would count as found
        BlockPos shellFrom = centre.offset(-half - shell, -shell, -half - shell);
        BlockPos shellTo = centre.offset(half + shell, 2 + shell, half + shell);
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> mobs = new ArrayList<>();
        inLoadedArea(helper, nether, centre, half + shell + 2, () -> {
            TestEnv env = new TestEnv(nether.getServer()).hordes(hordesJson);
            if (difficulty != null) env.difficulty(difficulty);
            try (env;
                 AutoCloseable dimensions = TestConfig.override("hordeDimensions", List.of("minecraft:overworld", "minecraft:the_nether"));
                 AutoCloseable caves = TestConfig.override("hordeWavesCanSpawnInCaves", false);
                 AutoCloseable distance = TestConfig.override("caveSpawnDistance", 8)) {
                fill(nether, shellFrom, shellTo, Blocks.STONE.defaultBlockState());
                fill(nether, centre.offset(-half + 1, 0, -half + 1), centre.offset(half - 1, 2, half - 1), Blocks.AIR.defaultBlockState());
                ServerPlayer player = playerAt(helper, nether, centre, players);
                check(!((UndeadNightsExtendedPlayer) player).undeadnights_isInCave(), "test setup: player has the cave flag");
                StateSaverAndLoader state = env.freshState();
                Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                processPendingHorde(state, player, 45);
                check(!state.entitiesWithPendingHorde.contains(player.getUUID()), "horde still pending after the cave search");
                List<Mob> spawned = newHordeMobs(nether, state, before, new AABB(centre).inflate(30, 128, 30));
                mobs.addAll(spawned);
                check(!spawned.isEmpty(), "no horde spawned in the Nether");
                for (Mob mob : spawned) {
                    BlockPos pos = mob.blockPosition();
                    check(Math.abs(pos.getX() - centre.getX()) < half && Math.abs(pos.getZ() - centre.getZ()) < half
                                    && pos.getY() >= centre.getY() && pos.getY() <= centre.getY() + 2,
                            "horde mob in the Nether not in the room: " + pos);
                }
                check(chatKeys(player).contains(KEY_HORDE_SPAWNED), "no horde spawned message in the Nether");
                checks.accept(spawned);
            } finally {
                mobs.forEach(Entity::discard);
                fill(nether, shellFrom, shellTo, Blocks.NETHERRACK.defaultBlockState());
                players.forEach(UndeadNightsGameTests::removePlayer);
            }
        });
    }

    /**
     * Horde config variant 2 with a "dimension" per horde. Each horde is {@code {mobId, dimension}} (one mob, dimension
     * null = no field, the loader defaults to the Overworld).
     */
    private static String hordesWithDimensions(String[]... hordes) {
        String[][] mobs = new String[hordes.length][];
        for (int i = 0; i < hordes.length; i++) mobs[i] = new String[]{hordes[i][0], "1", "1"};
        JsonObject json = JsonParser.parseString(hordesConfig(1, mobs)).getAsJsonObject();
        JsonArray array = json.getAsJsonArray("hordes");
        for (int i = 0; i < hordes.length; i++) {
            if (hordes[i][1] != null) array.get(i).getAsJsonObject().addProperty("dimension", hordes[i][1]);
        }
        return TestEnv.pretty(json);
    }

    private static JsonObject possibleHordes(String mode, int... ids) {
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject hordes = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsHordes");
        hordes.add("listOfPossibleHordes", ints(ids));
        hordes.addProperty("hordeSelectionMode", mode);
        return difficulty;
    }

    private static final String HORDES_PER_DIMENSION = hordesWithDimensions(
            new String[]{"minecraft:husk", null},                        // 1: Overworld (no field)
            new String[]{"minecraft:stray", "minecraft:the_nether"},     // 2: Nether
            new String[]{"minecraft:zombie_villager", "the_nether"},     // 3: Nether, short id
            new String[]{"minecraft:drowned", "minecraft:the_end"},      // 4: End, not in the list
            new String[]{"minecraft:zombie", "minecraft:overworld"},     // 5: Overworld
            new String[]{"minecraft:skeleton", "Bad Dimension!"});       // 6: broken id, fits no dimension

    /**
     * Horde selection per dimension (listOfPossibleHordes [1, 2, 3, 5, 6], horde 4 is an End horde outside the
     * list, horde 6 has a broken dimension id): the Overworld only gets 1 (no field) and 5, the Nether only 2 and 3
     * (also with the short id "the_nether"), the End has no horde in the list and falls back to the whole list. Sequential runs over the filtered list, random only
     * picks from it.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void hordeSelectionFollowsTheDimensionOfTheHorde(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        ServerLevel nether = dimension(helper, Level.NETHER);
        ServerLevel end = dimension(helper, Level.END);
        RandomExtention random = new RandomExtention();
        for (String mode : List.of("sequential", "random")) {
            try (TestEnv env = new TestEnv(overworld.getServer()).hordes(HORDES_PER_DIMENSION).difficulty(possibleHordes(mode, 1, 2, 3, 5, 6))) {
                env.freshState();
                for (Object[] expected : new Object[][]{{overworld, Set.of(1, 5)}, {nether, Set.of(2, 3)}, {end, Set.of(1, 2, 3, 5, 6)}}) {
                    ServerLevel level = (ServerLevel) expected[0];
                    @SuppressWarnings("unchecked") Set<Integer> ids = (Set<Integer>) expected[1];
                    List<Integer> picked = new ArrayList<>();
                    for (int i = 0; i < 40; i++) picked.add(SpawnProcess.selectHordeFromList(level, random) + 1);
                    check(new HashSet<>(picked).equals(ids), mode + " in " + level.dimension().identifier() + ": picked " + new HashSet<>(picked) + ", expected " + ids);
                    if (mode.equals("sequential")) {
                        for (int i = 1; i < picked.size(); i++) {
                            check(!picked.get(i).equals(picked.get(i - 1)), "sequential in " + level.dimension().identifier() + " picked " + picked.get(i) + " twice in a row: " + picked);
                        }
                    }
                }
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        helper.succeed();
    }

    /** End to end: a player in the Nether gets a Nether horde of the list, not one of the Overworld. */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 400)
    public void netherPlayerGetsTheNetherHorde(GameTestHelper helper) {
        String hordes = hordesWithDimensions(new String[]{"minecraft:husk", null}, new String[]{"minecraft:stray", "minecraft:the_nether"});
        netherRoomHorde(helper, hordes, possibleHordes("random", 1, 2), spawned ->
                check(spawned.stream().allMatch(m -> m.getType() == EntityTypes.STRAY), "horde in the Nether: " + spawned.stream().map(m -> m.getType().toShortString()).toList()));
    }

    /**
     * Lure effects only request a horde in a horde dimension: in the Nether (not in hordeDimensions) neither the Lure
     * Horde nor the Strong Lure Horde effect does, with the Nether in hordeDimensions both do.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void lureEffectsSpawnNoHordeInDimensionsWithoutHordes(GameTestHelper helper) {
        ServerLevel nether = dimension(helper, Level.NETHER);
        List<ServerPlayer> players = new ArrayList<>();
        JsonObject difficulty = TestEnv.defaultDifficulty();
        JsonObject lure = TestEnv.level(difficulty, 0).getAsJsonObject("difficultySettingsLureEffect");
        lure.addProperty("enableLureHordeEffect", true);
        lure.addProperty("lureHordeEffectSpawnsHorde", true);
        lure.addProperty("chanceForLureEffectToSpawnHorde", 1.0);
        lure.addProperty("strongLureHordeEffectSpawnsHorde", true);
        try (TestEnv env = new TestEnv(nether.getServer()).difficulty(difficulty)) {
            StateSaverAndLoader state = env.freshState();
            ServerPlayer player = playerAt(helper, nether, new BlockPos(0, 140, 0), players);
            for (boolean netherHasHordes : new boolean[]{false, true}) {
                List<String> dimensions = netherHasHordes ? List.of("minecraft:overworld", "minecraft:the_nether") : List.of("minecraft:overworld");
                try (AutoCloseable option = TestConfig.override("hordeDimensions", dimensions)) {
                    for (var effect : List.of(ModEffects.LURE_HORDE, ModEffects.STRONG_LURE_HORDE)) {
                        state.entitiesWithPendingHorde.clear();
                        state.entitiesWithReceivedHorde.clear();
                        ((UndeadNightsExtendedPlayer) player).undeadnights_setHordeLureEffect(false);
                        effect.value().applyEffectTick(player.level(), player, 0);
                        check(state.entitiesWithPendingHorde.contains(player.getUUID()) == netherHasHordes,
                                effect.value().getDescriptionId() + " in the Nether, Nether in hordeDimensions " + netherHasHordes
                                        + ": horde requested " + state.entitiesWithPendingHorde.contains(player.getUUID()));
                    }
                }
            }
            state.entitiesWithPendingHorde.clear();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            players.forEach(UndeadNightsGameTests::removePlayer);
        }
        helper.succeed();
    }

    private static final String NO_PLAYER = "message.undeadnights.command_spawn_horde_no_player";
    private static final String UNKNOWN_DIMENSION = "message.undeadnights.command_unknown_horde_dimension";

    /** The players the command names as not in a dimension with hordes. */
    private static List<String> namedInWrongDimension(List<Component> messages) {
        List<String> names = new ArrayList<>();
        for (Component message : messages) {
            if (message.getContents() instanceof TranslatableContents t && t.getKey().equals("message.undeadnights.command_spawn_horde_wrong_dimension")) {
                names.add(t.getArgs()[0] instanceof Component name ? name.getString() : String.valueOf(t.getArgs()[0]));
            }
        }
        return names;
    }

    /**
     * spawn_horde: a target outside the horde dimensions gets no horde and the command says why; without targets only
     * the players in the horde dimensions get a horde, the command names the others, and says so if nobody is in a
     * horde dimension. Ids in hordeDimensions that are no dimension of the server are named by both variants.
     */
    @GameTest(environment = "undeadnights:" + SYNC, structure = "undeadnights:platform", maxTicks = 100)
    public void spawnHordeCommandOnlyInHordeDimensions(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerLevel end = dimension(helper, Level.END);
        List<ServerPlayer> players = new ArrayList<>();
        try (TestEnv env = new TestEnv(level.getServer())) {
            StateSaverAndLoader state = env.freshState();
            ServerPlayer inEnd = playerAt(helper, end, new BlockPos(0, 120, 0), players);
            ServerPlayer inOverworld = testPlayer(helper, CENTRE, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-overworld"));
            players.add(inOverworld);

            List<Component> output = runAsConsole(level, "undeadnights spawn_horde " + inEnd.getGameProfile().name());
            check(output.stream().anyMatch(m -> m.getContents() instanceof TranslatableContents t && t.getKey().equals("message.undeadnights.command_spawn_horde_wrong_dimension")),
                    "no message for the target in the End: " + output);
            check(!state.entitiesWithPendingHorde.contains(inEnd.getUUID()), "horde requested for the player in the End");

            check(!hasKey(output, UNKNOWN_DIMENSION), "unknown dimension named with a valid hordeDimensions: " + text(output));

            output = runAsConsole(level, "undeadnights spawn_horde");
            check(state.entitiesWithPendingHorde.contains(inOverworld.getUUID()) && !state.entitiesWithPendingHorde.contains(inEnd.getUUID()),
                    "spawn_horde without targets: pending " + state.entitiesWithPendingHorde);
            check(hasKey(output, "message.undeadnights.command_spawn_horde_all") && !hasKey(output, NO_PLAYER)
                            && namedInWrongDimension(output).equals(List.of(inEnd.getGameProfile().name())),
                    "spawn_horde without targets, one player in the End: " + text(output));
            state.entitiesWithPendingHorde.clear();
            net.petemc.undeadnights.command.SpawnHordeCommand.clearAllPendingCommandHordes();

            try (AutoCloseable option = TestConfig.override("hordeDimensions", List.of("minecraft:the_nether"))) {
                output = runAsConsole(level, "undeadnights spawn_horde");
                check(state.entitiesWithPendingHorde.isEmpty(), "horde requested with nobody in a horde dimension: " + state.entitiesWithPendingHorde);
                check(hasKey(output, NO_PLAYER) && !hasKey(output, "message.undeadnights.command_spawn_horde_all")
                                && namedInWrongDimension(output).size() == 2,
                        "spawn_horde without targets, nobody in a horde dimension: " + text(output));
            }

            try (AutoCloseable option = TestConfig.override("hordeDimensions", List.of("minecraft:overworld", "minecraft:nether"))) {
                for (String command : new String[]{"undeadnights spawn_horde", "undeadnights spawn_horde " + inOverworld.getStringUUID()}) {
                    output = runAsConsole(level, command);
                    check(output.stream().anyMatch(m -> m.getContents() instanceof TranslatableContents t && t.getKey().equals(UNKNOWN_DIMENSION)
                                    && t.getArgs().length == 1 && "minecraft:nether".equals(String.valueOf(t.getArgs()[0]))),
                            command + ": unknown dimension minecraft:nether not named: " + text(output));
                    check(state.entitiesWithPendingHorde.contains(inOverworld.getUUID()), command + ": no horde in the Overworld with an unknown dimension in the list");
                }
            }
            state.entitiesWithPendingHorde.clear();
            net.petemc.undeadnights.command.SpawnHordeCommand.clearAllPendingCommandHordes();

            try (AutoCloseable option = TestConfig.override("hordeDimensions", List.of("minecraft:overworld", "minecraft:the_end"))) {
                runAsConsole(level, "undeadnights spawn_horde " + inEnd.getGameProfile().name());
                check(state.entitiesWithPendingHorde.contains(inEnd.getUUID()), "no horde requested for the player in the End with the End in hordeDimensions");
            }
            state.entitiesWithPendingHorde.clear();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        } finally {
            net.petemc.undeadnights.command.SpawnHordeCommand.clearAllPendingCommandHordes();
            players.forEach(UndeadNightsGameTests::removePlayer);
        }
        helper.succeed();
    }
}
