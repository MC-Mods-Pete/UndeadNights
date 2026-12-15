package net.petemc.undeadnights.casts;

public interface UndeadNightsExtendedPlayer {
    void undeadnights_setHordeLureEffect(boolean hordeLureValue);

    boolean undeadnights_hasHordeLureEffect();

    void undeadnights_setIsInCave(boolean hordeLureValue);

    boolean undeadnights_isInCave();

    boolean undeadnights_isInCaveDelayed();

    /** True if the current Lure Horde effect came from a killed mob (not from a potion). */
    void undeadnights_setLureEffectFromKill(boolean lureEffectFromKill);

    boolean undeadnights_isLureEffectFromKill();

    /** Game time until which a Lure Horde effect from a killed mob spawns no horde (see lureHordeCooldown). */
    void undeadnights_setLureHordeCooldownUntil(long gameTime);

    long undeadnights_getLureHordeCooldownUntil();
}
