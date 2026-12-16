package net.petemc.undeadnights.util;

import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gamerules.GameRules;
import net.petemc.undeadnights.config.MainConfig;

public final class MobGriefing {
    private MobGriefing() {
    }

    /**
     * True if the horde mob may break or blow up blocks: the mobGriefing gamerule (Fabric has no mob griefing event
     * like NeoForge), unless hordeMobsIgnoreMobGriefing is set.
     */
    public static boolean isAllowed(Entity mob) {
        return MainConfig.getHordeMobsIgnoreMobGriefing()
                || ((mob.level() instanceof ServerLevel serverLevel) && serverLevel.getGameRules().get(GameRules.MOB_GRIEFING));
    }
}
