package net.petemc.undeadnights;

import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.petemc.undeadnights.render.DemolitionZombieRenderer;
import net.petemc.undeadnights.render.EliteZombieRenderer;
import net.petemc.undeadnights.render.HordeZombieRenderer;
import net.petemc.undeadnights.entity.ModEntities;

public class UndeadNightsClient implements ClientModInitializer {

	@Override
	public void onInitializeClient() {
        register(ModEntities.HORDE_ZOMBIE, HordeZombieRenderer::new);
        register(ModEntities.DEMOLITION_ZOMBIE, DemolitionZombieRenderer::new);
        register(ModEntities.ELITE_ZOMBIE, EliteZombieRenderer::new);
	}

    // since 26.4 the entity renderers are a client registry, keyed by the id of the entity type (like EntityRenderers does)
    private static <T extends Entity> void register(EntityType<? extends T> type, EntityRendererProvider<T> provider) {
        Registry.register(BuiltInClientRegistries.ENTITY_RENDERER, BuiltInRegistries.ENTITY_TYPE.getKey(type), provider);
    }
}
