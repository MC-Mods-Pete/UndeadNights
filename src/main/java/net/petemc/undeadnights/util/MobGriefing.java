package net.petemc.undeadnights.util;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.petemc.undeadnights.config.MainConfig;

public final class MobGriefing {
    private MobGriefing() {
    }

    /**
     * True if the horde mob may break or blow up blocks: the mobGriefing gamerule (Fabric has no mob griefing event
     * like NeoForge), unless hordeMobsIgnoreMobGriefing is set.
     */
    public static boolean isAllowed(Entity mob) {
        return MainConfig.getHordeMobsIgnoreMobGriefing() || mob.level().getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING);
    }
}
