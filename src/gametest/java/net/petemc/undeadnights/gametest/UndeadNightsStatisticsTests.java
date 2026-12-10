package net.petemc.undeadnights.gametest;

import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;
import java.util.function.Supplier;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.stats.ModStats;
import net.petemc.undeadnights.world.spawner.HordeSpawner;
import net.petemc.undeadnights.util.StateSaverAndLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.CENTRE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.SYNC;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.TEMPLATE;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.bossHordeEnv;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.chatKeys;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.check;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.discardHordeMobs;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.removePlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.testPlayer;
import static net.petemc.undeadnights.gametest.UndeadNightsGameTests.tickAt;
import static net.petemc.undeadnights.gametest.UndeadNightsHordeNightTests.cleanUp;
import static net.petemc.undeadnights.gametest.UndeadNightsHordeNightTests.nightEnv;
import static net.petemc.undeadnights.gametest.UndeadNightsHordeNightTests.players;
import static net.petemc.undeadnights.gametest.UndeadNightsHordeNightTests.run;
import static net.petemc.undeadnights.gametest.UndeadNightsHordeNightTests.runTest;
import static net.petemc.undeadnights.gametest.UndeadNightsHordeNightTests.stateBeforeTheHordeNight;

/**
 * The statistics of the mod (horde mobs killed, horde nights and waves survived, boss hordes defeated): registration,
 * scoreboard criteria and when they count. Same batch as the other synchronous tests.
 */
public class UndeadNightsStatisticsTests {
    private static final String KEY_HORDE_SPAWNED = "message.undeadnights.horde_spawned";
    private static final List<Supplier<Identifier>> ALL = List.of(
            ModStats.HORDE_MOBS_KILLED, ModStats.HORDE_NIGHTS_SURVIVED, ModStats.WAVES_SURVIVED, ModStats.BOSS_HORDES_DEFEATED);

    private static int stat(ServerPlayer player, Supplier<Identifier> stat) {
        return player.getStats().getValue(Stats.CUSTOM.get(stat.get()));
    }

    private static long count(List<String> keys, String key) {
        return keys.stream().filter(key::equals).count();
    }

    /** A zombie on the platform, as a horde mob (registered before it joins, like the spawner does) or not. */
    private static Zombie zombie(GameTestHelper helper, StateSaverAndLoader state, boolean hordeMob, List<Entity> entities) {
        ServerLevel level = helper.getLevel();
        Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        Vec3 pos = helper.absoluteVec(new Vec3(CENTRE + 3, 2, CENTRE));
        zombie.snapTo(pos.x, pos.y, pos.z, 0, 0);
        if (hordeMob) state.spawnedHordeMobs.add(zombie.getUUID());
        level.addFreshEntity(zombie);
        entities.add(zombie);
        return zombie;
    }

    /** Removes the test entities and the drops and experience of the killed mobs. */
    private static void removeEntities(GameTestHelper helper, List<Entity> entities) {
        entities.forEach(e -> { if (!e.isRemoved()) e.discard(); });
        AABB area = new AABB(helper.absolutePos(BlockPos.ZERO)).inflate(30);
        helper.getLevel().getEntitiesOfClass(ItemEntity.class, area).forEach(Entity::discard);
        helper.getLevel().getEntitiesOfClass(ExperienceOrb.class, area).forEach(Entity::discard);
    }

    /**
     * The English texts of the mod. The server language of Forge for 26.1 has only the vanilla texts (NeoForge also
     * loads the texts of the mods), the client shows the names of the statistics.
     */
    private static com.google.gson.JsonObject modTexts() {
        try {
            java.nio.file.Path lang = net.minecraftforge.fml.ModList.getModFileById(UndeadNights.MOD_ID).getFile()
                    .findResource("assets", UndeadNights.MOD_ID, "lang", "en_us.json");
            return com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(lang)).getAsJsonObject();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The four statistics are registered, have a name in the lang file and can be used as scoreboard criteria. */
    @UndeadNightsGameTest(batch = SYNC)
    public static void statisticsAreRegistered(GameTestHelper helper) {
        for (Supplier<Identifier> stat : ALL) {
            Identifier id = stat.get();
            check(BuiltInRegistries.CUSTOM_STAT.containsKey(id), id + " is not registered");
            String name = id.toString().replace(':', '.');
            check(modTexts().has("stat." + name), "no translation for stat." + name);
            check(ObjectiveCriteria.byName("minecraft.custom:" + name).isPresent(), "no scoreboard criterion minecraft.custom:" + name);
        }
        helper.succeed();
    }

    /**
     * A killed horde mob counts for the player with the kill credit, like the vanilla kill statistics: the player that
     * killed it, or the owner of the tamed wolf. Not for zombies that are no horde mobs, not if no player killed it.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void hordeMobKillsCountForThePlayerWithTheKillCredit(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, () -> {
            try (TestEnv env = new TestEnv(level.getServer())) {
                StateSaverAndLoader state = env.freshState();
                ServerPlayer player = testPlayer(helper, CENTRE - 2, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-0"));
                ServerPlayer owner = testPlayer(helper, CENTRE - 4, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-1"));
                players.add(player);
                players.add(owner);

                zombie(helper, state, true, entities).hurt(player.damageSources().playerAttack(player), 1000);
                check(stat(player, ModStats.HORDE_MOBS_KILLED) == 1 && stat(owner, ModStats.HORDE_MOBS_KILLED) == 0,
                        "horde mob killed by the player: " + stat(player, ModStats.HORDE_MOBS_KILLED) + "/" + stat(owner, ModStats.HORDE_MOBS_KILLED));

                zombie(helper, state, false, entities).hurt(player.damageSources().playerAttack(player), 1000);
                check(stat(player, ModStats.HORDE_MOBS_KILLED) == 1, "zombie that is no horde mob counted");

                Wolf wolf = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
                Vec3 pos = helper.absoluteVec(new Vec3(CENTRE + 1, 2, CENTRE));
                wolf.snapTo(pos.x, pos.y, pos.z, 0, 0);
                level.addFreshEntity(wolf);
                entities.add(wolf);
                wolf.tame(owner);
                zombie(helper, state, true, entities).hurt(wolf.damageSources().mobAttack(wolf), 1000);
                check(stat(owner, ModStats.HORDE_MOBS_KILLED) == 1 && stat(player, ModStats.HORDE_MOBS_KILLED) == 1,
                        "horde mob killed by the tamed wolf: " + stat(owner, ModStats.HORDE_MOBS_KILLED) + "/" + stat(player, ModStats.HORDE_MOBS_KILLED));

                zombie(helper, state, true, entities).kill(level);
                check(stat(player, ModStats.HORDE_MOBS_KILLED) == 1 && stat(owner, ModStats.HORDE_MOBS_KILLED) == 1, "horde mob that died without a player counted");
            } finally {
                removeEntities(helper, entities);
                players.forEach(UndeadNightsGameTests::removePlayer);
            }
        });
    }

    /**
     * Additional waves every 5 seconds for two players. A wave counts as survived when the player does not die until
     * the next wave for them or the end of the horde night. The second player dies (and respawns) in the middle of the
     * night: the wave before the death does not count, and the horde night is not survived.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void hordeNightsAndWavesSurvived(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> {
                n.addProperty("spawnAdditionalWaves", true);
                n.addProperty("cooldownBetweenWaves", 5);
            })) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;
                players.addAll(players(helper, 2));
                ServerPlayer survivor = players.get(0);
                ServerPlayer dies = players.get(1);
                run(level, state, 12000, 12900, true);
                long survivorWaves = count(chatKeys(survivor), KEY_HORDE_SPAWNED);
                long wavesBeforeDeath = count(chatKeys(dies), KEY_HORDE_SPAWNED);
                check(survivorWaves >= 2 && wavesBeforeDeath >= 2, "test setup: waves " + survivorWaves + "/" + wavesBeforeDeath);
                check(stat(survivor, ModStats.WAVES_SURVIVED) == survivorWaves - 1 && stat(dies, ModStats.WAVES_SURVIVED) == wavesBeforeDeath - 1,
                        "waves survived before the next wave: " + stat(survivor, ModStats.WAVES_SURVIVED) + " of " + survivorWaves
                                + ", " + stat(dies, ModStats.WAVES_SURVIVED) + " of " + wavesBeforeDeath);

                dies.kill((ServerLevel) dies.level());
                check(!dies.isAlive(), "test setup: player did not die");
                dies.setHealth(dies.getMaxHealth()); // respawned
                run(level, state, 12901, 13400, true);
                long wavesAfterDeath = count(chatKeys(dies), KEY_HORDE_SPAWNED);
                survivorWaves += count(chatKeys(survivor), KEY_HORDE_SPAWNED);
                check(wavesAfterDeath >= 1, "test setup: no wave after the respawn");

                run(level, state, 22400, 22600, true); // morning
                check(!state.getHordeNight(), "horde night not over in the morning");
                survivorWaves += count(chatKeys(survivor), KEY_HORDE_SPAWNED);
                wavesAfterDeath += count(chatKeys(dies), KEY_HORDE_SPAWNED);
                check(stat(survivor, ModStats.HORDE_NIGHTS_SURVIVED) == 1, "survivor: horde nights survived " + stat(survivor, ModStats.HORDE_NIGHTS_SURVIVED));
                check(stat(dies, ModStats.HORDE_NIGHTS_SURVIVED) == 0, "player that died: horde nights survived " + stat(dies, ModStats.HORDE_NIGHTS_SURVIVED));
                check(stat(survivor, ModStats.WAVES_SURVIVED) == survivorWaves,
                        "survivor: waves survived " + stat(survivor, ModStats.WAVES_SURVIVED) + " of " + survivorWaves);
                check(stat(dies, ModStats.WAVES_SURVIVED) == wavesBeforeDeath - 1 + wavesAfterDeath,
                        "player that died: waves survived " + stat(dies, ModStats.WAVES_SURVIVED) + ", expected " + (wavesBeforeDeath - 1 + wavesAfterDeath));
                check(state.playersWithOpenWave.isEmpty() && state.playersDiedInHordeNight.isEmpty() && state.pendingWavesForStatistics.isEmpty(),
                        "statistics state not cleared after the horde night");
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    /** Waves that fail (here: spawn cap reached) do not count, the horde night itself does. */
    @UndeadNightsGameTest(batch = SYNC)
    public static void wavesThatDoNotSpawnDoNotCount(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = nightEnv(level, n -> {
                n.addProperty("spawnAdditionalWaves", true);
                n.addProperty("cooldownBetweenWaves", 5);
            }); AutoCloseable cap = TestConfig.override("hordeMobsSpawnCap", 0)) {
                StateSaverAndLoader state = stateBeforeTheHordeNight(env);
                stateRef[0] = state;
                players.addAll(players(helper, 1));
                ServerPlayer player = players.get(0);
                List<Long> waves = run(level, state, 12000, 12900, true);
                check(waves.size() >= 2 && count(chatKeys(player), KEY_HORDE_SPAWNED) == 0, "test setup: waves " + waves + ", horde spawned messages with spawn cap 0");
                run(level, state, 22400, 22600, true); // morning
                check(stat(player, ModStats.WAVES_SURVIVED) == 0, "waves without a horde counted: " + stat(player, ModStats.WAVES_SURVIVED));
                check(stat(player, ModStats.HORDE_NIGHTS_SURVIVED) == 1, "horde night without a horde not survived");
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    /** The boss horde counts as a wave, and its mobs are remembered for the boss player. */
    @UndeadNightsGameTest(batch = SYNC)
    public static void bossHordeMobsAreRemembered(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        long time = level.getOverworldClockTime();
        List<ServerPlayer> players = new ArrayList<>();
        StateSaverAndLoader[] stateRef = new StateSaverAndLoader[1];
        runTest(helper, () -> {
            try (TestEnv env = bossHordeEnv(level)) {
                StateSaverAndLoader state = env.freshState();
                stateRef[0] = state;
                players.addAll(players(helper, 1));
                ServerPlayer player = players.get(0);
                state.setHordeNight(true);
                HordeSpawner.bossHordeTime = 21500;
                state.setPrevNormalizedTimeOfDay(21499);
                tickAt(level, 21500);
                check(state.isBossHordeFor(player.getUUID()) && state.pendingWavesForStatistics.contains(player.getUUID()), "test setup: boss wave not triggered");
                Set<UUID> before = new HashSet<>(state.spawnedHordeMobs);
                tickAt(level, 21501);
                Set<UUID> bossMobs = new HashSet<>(state.spawnedHordeMobs);
                bossMobs.removeAll(before);
                check(!bossMobs.isEmpty(), "test setup: no boss horde");
                check(bossMobs.equals(state.bossHordeMobs.get(player.getUUID())), "boss horde mobs " + bossMobs + ", remembered " + state.bossHordeMobs);
                check(state.playersWithOpenWave.contains(player.getUUID()) && !state.pendingWavesForStatistics.contains(player.getUUID()),
                        "boss horde does not count as a wave");
                tickAt(level, 22500); // morning
                check(stat(player, ModStats.WAVES_SURVIVED) == 1 && stat(player, ModStats.HORDE_NIGHTS_SURVIVED) == 1,
                        "boss horde night: waves " + stat(player, ModStats.WAVES_SURVIVED) + ", nights " + stat(player, ModStats.HORDE_NIGHTS_SURVIVED));
                discardHordeMobs(level, state);
                check(state.bossHordeMobs.isEmpty(), "boss horde still remembered after its mobs were removed: " + state.bossHordeMobs);
            } finally {
                cleanUp(level, time, stateRef[0], players);
            }
        });
    }

    /**
     * A boss horde is defeated when all its mobs died, killed by anyone. If one of them is removed without dying, it can
     * no longer be defeated. A player that is offline gets it on the next login; the state is saved.
     */
    @UndeadNightsGameTest(batch = SYNC)
    public static void bossHordeIsDefeatedWhenAllItsMobsDied(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<ServerPlayer> players = new ArrayList<>();
        List<Entity> entities = new ArrayList<>();
        runTest(helper, () -> {
            try (TestEnv env = new TestEnv(level.getServer())) {
                StateSaverAndLoader state = env.freshState();
                ServerPlayer player = testPlayer(helper, CENTRE - 2, CENTRE, new GameProfile(UUID.randomUUID(), "test-player-0"));
                players.add(player);

                Zombie first = zombie(helper, state, true, entities);
                Zombie second = zombie(helper, state, true, entities);
                state.bossHordeMobs.put(player.getUUID(), new HashSet<>(Set.of(first.getUUID(), second.getUUID())));
                first.kill((ServerLevel) first.level());
                check(stat(player, ModStats.BOSS_HORDES_DEFEATED) == 0 && state.bossHordeMobs.containsKey(player.getUUID()), "boss horde defeated with one mob left");
                second.hurt(player.damageSources().playerAttack(player), 1000);
                check(stat(player, ModStats.BOSS_HORDES_DEFEATED) == 1 && state.bossHordeMobs.isEmpty(), "boss horde not defeated: " + stat(player, ModStats.BOSS_HORDES_DEFEATED));

                Zombie removed = zombie(helper, state, true, entities);
                Zombie last = zombie(helper, state, true, entities);
                state.bossHordeMobs.put(player.getUUID(), new HashSet<>(Set.of(removed.getUUID(), last.getUUID())));
                removed.discard();
                check(state.bossHordeMobs.isEmpty(), "boss horde still remembered after one of its mobs was removed");
                last.kill((ServerLevel) last.level());
                check(stat(player, ModStats.BOSS_HORDES_DEFEATED) == 1, "boss horde with a removed mob defeated");

                GameProfile offline = new GameProfile(UUID.randomUUID(), "test-player-offline");
                Zombie offlineBoss = zombie(helper, state, true, entities);
                state.bossHordeMobs.put(offline.id(), new HashSet<>(Set.of(offlineBoss.getUUID())));
                offlineBoss.kill((ServerLevel) offlineBoss.level());
                check(Integer.valueOf(1).equals(state.bossHordesDefeatedOffline.get(offline.id())), "boss horde of the offline player: " + state.bossHordesDefeatedOffline);

                state.pendingWavesForStatistics.add(player.getUUID());
                state.playersWithOpenWave.add(offline.id());
                state.playersDiedInHordeNight.add(player.getUUID());
                state.bossHordeMobs.put(player.getUUID(), new HashSet<>(Set.of(first.getUUID(), second.getUUID())));
                StateSaverAndLoader loaded = TestEnv.saveAndLoad(state);
                check(loaded.pendingWavesForStatistics.equals(state.pendingWavesForStatistics) && loaded.playersWithOpenWave.equals(state.playersWithOpenWave)
                                && loaded.playersDiedInHordeNight.equals(state.playersDiedInHordeNight) && loaded.bossHordeMobs.equals(state.bossHordeMobs)
                                && loaded.bossHordesDefeatedOffline.equals(state.bossHordesDefeatedOffline),
                        "statistics state not saved: " + loaded.bossHordeMobs + " " + loaded.bossHordesDefeatedOffline);
                state.bossHordeMobs.clear();

                ServerPlayer late = testPlayer(helper, CENTRE - 4, CENTRE, offline);
                players.add(late);
                check(stat(late, ModStats.BOSS_HORDES_DEFEATED) == 1 && state.bossHordesDefeatedOffline.isEmpty(),
                        "boss horde not given on login: " + stat(late, ModStats.BOSS_HORDES_DEFEATED));
            } finally {
                removeEntities(helper, entities);
                players.forEach(UndeadNightsGameTests::removePlayer);
            }
        });
    }
}
