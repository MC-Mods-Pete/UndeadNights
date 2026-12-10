package net.petemc.undeadnights.gametest;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Static method run before the tests of a batch, like the old {@code @BeforeBatch} (takes the {@code ServerLevel}). */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@interface BatchSetup {
    String value();
}
