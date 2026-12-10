package net.petemc.undeadnights.gametest;

import net.petemc.undeadnights.config.MainConfig;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/**
 * Overrides the cached config values of {@link MainConfig} for a GameTest batch and restores them afterwards.
 * Only touches the fields of the loaded config ({@link MainConfig#INSTANCE}), the file itself is not changed.
 */
final class TestConfig {
    private static final Map<String, Object> SAVED = new HashMap<>();

    private TestConfig() {}

    /** Sets a value for the whole batch, {@link #restore()} sets the original value again. */
    static void set(String field, Object value) {
        Field f = field(field);
        try {
            SAVED.putIfAbsent(field, f.get(MainConfig.INSTANCE));
            f.set(MainConfig.INSTANCE, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sets a value for a single test, closing the returned scope sets the previous value again. */
    static AutoCloseable override(String field, Object value) {
        Field f = field(field);
        try {
            Object previous = f.get(MainConfig.INSTANCE);
            f.set(MainConfig.INSTANCE, value);
            return () -> f.set(MainConfig.INSTANCE, previous);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static void restore() {
        for (Map.Entry<String, Object> e : SAVED.entrySet()) {
            try {
                field(e.getKey()).set(MainConfig.INSTANCE, e.getValue());
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }
        SAVED.clear();
    }

    private static Field field(String name) {
        try {
            Field f = MainConfig.class.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (NoSuchFieldException e) {
            throw new IllegalStateException("Unknown MainConfig field " + name, e);
        }
    }
}
