package net.petemc.undeadnights.util;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.event.EventHooks;
import net.petemc.undeadnights.config.MainConfig;

public final class MobGriefing {
    private MobGriefing() {
    }

    /**
     * True if the horde mob may break or blow up blocks: the mobGriefing gamerule, through the NeoForge event so that
     * claim mods can forbid it too, unless hordeMobsIgnoreMobGriefing is set.
     */
    public static boolean isAllowed(Entity mob) {
        return MainConfig.getHordeMobsIgnoreMobGriefing()
                || ((mob.level() instanceof ServerLevel serverLevel) && EventHooks.canEntityGrief(serverLevel, mob));
    }
}
