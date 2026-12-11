package net.petemc.undeadnights.client;

import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.eventbus.api.bus.BusGroup;
import net.minecraftforge.registries.DeferredRegister;
import net.petemc.undeadnights.UndeadNights;
import net.petemc.undeadnights.client.render.DemolitionZombieRenderer;
import net.petemc.undeadnights.client.render.EliteZombieRenderer;
import net.petemc.undeadnights.client.render.HordeZombieRenderer;

// since 26.4 the entity renderers are a client registry, keyed by the id of the entity type (like EntityRenderers does)
public class ModEntityRenderers {
    public static final DeferredRegister<EntityRendererProvider<?>> ENTITY_RENDERERS =
            DeferredRegister.create(ClientRegistries.ENTITY_RENDERER, UndeadNights.MOD_ID);

    static {
        renderer("horde_zombie", HordeZombieRenderer::new);
        renderer("demolition_zombie", DemolitionZombieRenderer::new);
        renderer("elite_zombie", EliteZombieRenderer::new);
    }

    private static <T extends Entity> void renderer(String entityName, EntityRendererProvider<T> provider) {
        ENTITY_RENDERERS.register(entityName, () -> provider);
    }

    public static void register(BusGroup modBusGroup) {
        ENTITY_RENDERERS.register(modBusGroup);
    }
}
