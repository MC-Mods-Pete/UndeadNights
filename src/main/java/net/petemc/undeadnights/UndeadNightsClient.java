package net.petemc.undeadnights;

import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.entity.Entity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.petemc.undeadnights.client.render.DemolitionZombieRenderer;
import net.petemc.undeadnights.client.render.EliteZombieRenderer;
import net.petemc.undeadnights.client.render.HordeZombieRenderer;

// This class will not load on dedicated servers. Accessing client side code from here is safe.
@Mod(value = UndeadNights.MOD_ID, dist = Dist.CLIENT)
// You can use EventBusSubscriber to automatically register all static methods in the class annotated with @SubscribeEvent
@EventBusSubscriber(modid = UndeadNights.MOD_ID, value = Dist.CLIENT)
public class UndeadNightsClient {

    public static boolean dayCountEnabled = false;

    // since 26.4 the entity renderers are a client registry, keyed by the id of the entity type
    private static final DeferredRegister<EntityRendererProvider<?>> ENTITY_RENDERERS =
            DeferredRegister.create(ClientRegistries.ENTITY_RENDERER, UndeadNights.MOD_ID);

    static {
        renderer("horde_zombie", HordeZombieRenderer::new);
        renderer("demolition_zombie", DemolitionZombieRenderer::new);
        renderer("elite_zombie", EliteZombieRenderer::new);
    }

    private static <T extends Entity> void renderer(String entityName, EntityRendererProvider<T> provider) {
        ENTITY_RENDERERS.register(entityName, () -> provider);
    }

    public UndeadNightsClient(ModContainer modContainer, IEventBus modEventBus) {
        ENTITY_RENDERERS.register(modEventBus);

        // Allows NeoForge to create a config screen for this mod's configs.
        // The config screen is accessed by going to the Mods screen > clicking on your mod > clicking on config.
        // Do not forget to add translations for your config options to the en_us.json file.
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);

        //modContainer.registerConfig(ModConfig.Type.CLIENT, MainConfig.SPEC_CLIENT);
    }

    @SubscribeEvent
    static void onClientSetup(FMLClientSetupEvent event) {
        UndeadNights.LOGGER.info("Initializing DayCount mod for Forge");
    }
}
