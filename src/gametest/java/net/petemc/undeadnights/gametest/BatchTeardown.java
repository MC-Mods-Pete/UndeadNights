package net.petemc.undeadnights.gametest;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Static method run after the tests of a batch, like the old {@code @AfterBatch} (takes the {@code ServerLevel}). */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@interface BatchTeardown {
    String value();
}
