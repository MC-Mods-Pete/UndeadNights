package net.petemc.undeadnights.util;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.ForgeEventFactory;
import net.petemc.undeadnights.config.MainConfig;

public final class MobGriefing {
    private MobGriefing() {
    }

    /**
     * True if the horde mob may break or blow up blocks: the mobGriefing gamerule, through the Forge event so that
     * claim mods can forbid it too, unless hordeMobsIgnoreMobGriefing is set.
     */
    public static boolean isAllowed(Entity mob) {
        return MainConfig.getHordeMobsIgnoreMobGriefing()
                || ((mob.level() instanceof ServerLevel serverLevel) && ForgeEventFactory.getMobGriefingEvent(serverLevel, mob));
    }
}
