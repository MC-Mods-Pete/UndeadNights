package net.petemc.undeadnights.gametest;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.petemc.undeadnights.UndeadNights;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Registers the methods of the test classes marked with {@link UndeadNightsGameTest} as GameTests (1.21.5+ registry
 * based system): one test function and one test instance per method, one test environment per batch. The environment
 * runs the {@link BatchSetup}/{@link BatchTeardown} methods of its batch (in all test classes).
 */
@EventBusSubscriber(modid = UndeadNights.MOD_ID)
public final class UndeadNightsGameTestRegistration {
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

    private UndeadNightsGameTestRegistration() {}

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
    public static void onRegisterGameTests(RegisterGameTestsEvent event) {
        Map<String, Holder<TestEnvironmentDefinition<?>>> environments = new HashMap<>();
        for (Method method : tests()) {
            UndeadNightsGameTest test = method.getAnnotation(UndeadNightsGameTest.class);
            Holder<TestEnvironmentDefinition<?>> environment = environments.computeIfAbsent(test.batch(),
                    batch -> event.registerEnvironment(id(batch), new BatchEnvironment(batch)));
            ResourceKey<Consumer<GameTestHelper>> function = ResourceKey.create(Registries.TEST_FUNCTION, testId(method));
            event.registerTest(testId(method), new FunctionGameTestInstance(function,
                    new TestData<>(environment, STRUCTURE, test.timeoutTicks(), 0, true)));
        }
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
