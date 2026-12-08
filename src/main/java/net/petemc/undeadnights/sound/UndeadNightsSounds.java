package net.petemc.undeadnights.sound;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.petemc.undeadnights.UndeadNights;

import java.util.function.Supplier;

public class UndeadNightsSounds {
    private static final SoundEvent HORDE_SCREAM_EVENT = registerSoundEvent("horde_scream");

    public static final Supplier<SoundEvent> HORDE_SCREAM = () -> HORDE_SCREAM_EVENT;

    private static SoundEvent registerSoundEvent(String name) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(UndeadNights.MOD_ID, name);
        return Registry.register(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id));
    }

    public static void registerSounds() {
        UndeadNights.LOGGER.info("Registering sounds for {}", UndeadNights.MOD_ID);
    }
}
