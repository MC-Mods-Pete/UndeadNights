package net.petemc.undeadnights.gametest;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.metadata.pack.PackFormat;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraftforge.event.AddPackFindersEvent;
import net.minecraftforge.eventbus.api.listener.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.RegisterEvent;
import net.petemc.undeadnights.UndeadNights;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Registers the methods of the test classes marked with {@link UndeadNightsGameTest} as GameTests (1.21.5+ registry
 * based system): one test function and one test instance per method, one test environment per batch. The environment
 * runs the {@link BatchSetup}/{@link BatchTeardown} methods of its batch (in all test classes).
 * <p>
 * Forge for 26.1 has no event for test instances and environments (NeoForge: RegisterGameTestsEvent). Both are data pack
 * registries, so they come from a small data pack that is written at the start (one JSON file per test and per batch,
 * made from the annotations) and added as a required pack.
 */
@Mod(UndeadNightsGameTestRegistration.MOD_ID)
@Mod.EventBusSubscriber(modid = UndeadNightsGameTestRegistration.MOD_ID)
public final class UndeadNightsGameTestRegistration {
    /** The GameTests are a mod of their own (only in the GameTest server run), the tests use the namespace of UndeadNights. */
    static final String MOD_ID = "undeadnights_gametest";
    private static final Identifier STRUCTURE = id("platform");
    private static final Identifier BATCH_ENVIRONMENT_TYPE = id("batch");

    private static final List<Class<?>> TEST_CLASSES = List.of(
            UndeadNightsGameTests.class,
            UndeadNightsBaseProtectionTests.class,
            UndeadNightsBlockBreakingTests.class,
            UndeadNightsCaveTests.class,
            UndeadNightsConfigUpdateTests.class,
            UndeadNightsDataTests.class,
            UndeadNightsDifficultyTests.class,
            UndeadNightsDimensionTests.class,
            UndeadNightsHordeMobTests.class,
            UndeadNightsHordeNightTests.class,
            UndeadNightsLightTests.class,
            UndeadNightsLureTests.class,
            UndeadNightsHordeTargetTests.class,
            UndeadNightsMixinTests.class,
            UndeadNightsServerConfigTests.class,
            UndeadNightsStatisticsTests.class);

    public UndeadNightsGameTestRegistration() {}

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(UndeadNights.MOD_ID, path);
    }

    private static List<Method> methods() {
        return TEST_CLASSES.stream().flatMap(c -> Arrays.stream(c.getDeclaredMethods())).toList();
    }

    private static List<Method> tests() {
        return methods().stream()
                .filter(m -> m.isAnnotationPresent(UndeadNightsGameTest.class))
                .sorted(Comparator.comparing(Method::getName))
                .toList();
    }

    private static Identifier testId(Method method) {
        return id(method.getName().toLowerCase(Locale.ROOT));
    }

    @SubscribeEvent
    public static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            for (Method method : tests()) {
                helper.register(testId(method), (Consumer<GameTestHelper>) gameTestHelper -> invoke(method, gameTestHelper));
            }
        });
        event.register(Registries.TEST_ENVIRONMENT_DEFINITION_TYPE, helper -> helper.register(BATCH_ENVIRONMENT_TYPE, BatchEnvironment.CODEC));
    }

    @SubscribeEvent
    public static void onAddPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.SERVER_DATA) return;
        Path pack = writeTestPack();
        PackLocationInfo location = new PackLocationInfo("undeadnights_gametests", Component.literal("UndeadNights GameTests"),
                PackSource.BUILT_IN, Optional.empty());
        event.addRepositorySource(packs -> {
            Pack testPack = Pack.readMetaAndCreate(location, new PathPackResources.PathResourcesSupplier(pack), PackType.SERVER_DATA,
                    new PackSelectionConfig(true, Pack.Position.TOP, false));
            if (testPack == null) throw new IllegalStateException("GameTest pack " + pack + " not readable");
            packs.accept(testPack);
        });
    }

    /** Writes the data pack with the test instances and environments (in the working directory of the run). */
    private static Path writeTestPack() {
        Path pack = Path.of("undeadnights_gametest_pack").toAbsolutePath();
        var gson = new GsonBuilder().setPrettyPrinting().create();
        try {
            if (Files.exists(pack)) {
                try (var files = Files.walk(pack)) {
                    for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
                }
            }
            Path data = pack.resolve("data").resolve(UndeadNights.MOD_ID);
            Files.createDirectories(data.resolve("test_instance"));
            Files.createDirectories(data.resolve("test_environment"));

            PackFormat format = SharedConstants.getCurrentVersion().packVersion(PackType.SERVER_DATA);
            JsonObject meta = new JsonObject();
            meta.addProperty("description", "UndeadNights GameTests");
            meta.addProperty("min_format", format.major());
            meta.addProperty("max_format", format.major());
            JsonObject mcmeta = new JsonObject();
            mcmeta.add("pack", meta);
            Files.writeString(pack.resolve("pack.mcmeta"), gson.toJson(mcmeta));

            Set<String> batches = new TreeSet<>();
            for (Method method : tests()) {
                UndeadNightsGameTest test = method.getAnnotation(UndeadNightsGameTest.class);
                batches.add(test.batch());
                JsonObject instance = new JsonObject();
                instance.addProperty("type", "minecraft:function");
                instance.addProperty("function", testId(method).toString());
                instance.addProperty("environment", id(test.batch()).toString());
                instance.addProperty("structure", STRUCTURE.toString());
                instance.addProperty("max_ticks", test.timeoutTicks());
                Files.writeString(data.resolve("test_instance").resolve(testId(method).getPath() + ".json"), gson.toJson(instance));
            }
            for (String batch : batches) {
                JsonObject environment = new JsonObject();
                environment.addProperty("type", BATCH_ENVIRONMENT_TYPE.toString());
                environment.addProperty("batch", batch);
                Files.writeString(data.resolve("test_environment").resolve(batch + ".json"), gson.toJson(environment));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return pack;
    }

    private static void invoke(Method method, Object argument) {
        try {
            method.setAccessible(true);
            method.invoke(null, argument);
        } catch (InvocationTargetException e) {
            // the GameTest framework needs to see its own exceptions (failed assertions)
            if (e.getCause() instanceof RuntimeException runtime) throw runtime;
            if (e.getCause() instanceof Error error) throw error;
            throw new IllegalStateException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Test environment of one batch: runs its {@link BatchSetup} methods before and its {@link BatchTeardown} methods after the batch. */
    record BatchEnvironment(String batch) implements TestEnvironmentDefinition<Unit> {
        static final MapCodec<BatchEnvironment> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                Codec.STRING.fieldOf("batch").forGetter(BatchEnvironment::batch)).apply(i, BatchEnvironment::new));

        @Override
        public Unit setup(ServerLevel level) {
            for (Method method : methods()) {
                BatchSetup setup = method.getAnnotation(BatchSetup.class);
                if (setup != null && setup.value().equals(batch)) invoke(method, level);
            }
            return Unit.INSTANCE;
        }

        @Override
        public void teardown(ServerLevel level, Unit saveData) {
            for (Method method : methods()) {
                BatchTeardown teardown = method.getAnnotation(BatchTeardown.class);
                if (teardown != null && teardown.value().equals(batch)) invoke(method, level);
            }
        }

        @Override
        public MapCodec<BatchEnvironment> codec() {
            return CODEC;
        }
    }
}
