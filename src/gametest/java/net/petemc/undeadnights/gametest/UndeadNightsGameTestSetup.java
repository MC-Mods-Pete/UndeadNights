package net.petemc.undeadnights.gametest;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.api.ModInitializer;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Unit;
import net.petemc.undeadnights.UndeadNights;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

/**
 * Registers the test environment type {@code undeadnights:batch}. Since 1.21.5 GameTests run per test environment
 * instead of per batch; every batch has an environment of this type ({@code data/undeadnights/test_environment/<batch>.json}),
 * which runs the {@link BatchSetup}/{@link BatchTeardown} methods of its batch (in all test classes) before and after its tests.
 */
public class UndeadNightsGameTestSetup implements ModInitializer {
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

    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.TEST_ENVIRONMENT_DEFINITION_TYPE,
                Identifier.fromNamespaceAndPath(UndeadNights.MOD_ID, "batch"), BatchEnvironment.CODEC);
    }

    private static List<Method> methods() {
        return TEST_CLASSES.stream().flatMap(c -> Arrays.stream(c.getDeclaredMethods())).toList();
    }

    private static void invoke(Method method, Object argument) {
        try {
            method.setAccessible(true);
            method.invoke(null, argument);
        } catch (InvocationTargetException e) {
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
