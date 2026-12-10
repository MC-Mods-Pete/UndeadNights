package net.petemc.undeadnights.gametest;

import net.minecraft.world.entity.Entity;

/** Public entry for the GameTest mixins (the helpers of UndeadNightsGameTests are package-private). */
public final class UndeadNightsGameTestsAccess {
    private UndeadNightsGameTestsAccess() {}

    public static void entityJoined(Entity entity) {
        UndeadNightsGameTests.entityJoined(entity);
    }
}
