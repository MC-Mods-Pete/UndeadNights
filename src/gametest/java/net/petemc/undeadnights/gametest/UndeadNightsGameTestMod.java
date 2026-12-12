package net.petemc.undeadnights.gametest;

import net.minecraftforge.fml.common.Mod;

/**
 * The GameTests are a mod of their own: Forge 1.21 loads a mod from one folder only, and the tests are not part of the
 * released jar. Forge finds the test classes by their {@code @GameTestHolder} annotation.
 */
@Mod(UndeadNightsGameTestMod.MOD_ID)
public class UndeadNightsGameTestMod {
    public static final String MOD_ID = "undeadnights_gametest";
}
