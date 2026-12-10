package net.petemc.undeadnights.gametest;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a GameTest of the test classes. Since 1.21.5 GameTests are registry entries instead of annotated
 * methods; {@link UndeadNightsGameTestRegistration} turns every marked method into a test function and test instance.
 * Same meaning as the old {@code @GameTest(batch, timeoutTicks)}: tests of one batch run together in one environment.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@interface UndeadNightsGameTest {
    String batch();
    int timeoutTicks() default 100;
}
