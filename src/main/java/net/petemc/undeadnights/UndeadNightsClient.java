package net.petemc.undeadnights;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Registers the built-in NeoForge config screen (Mods list, Config button) on the client. The main config is a server
 * config: NeoForge lets it be edited only in a singleplayer world that is not open to LAN. Texts: lang keys
 * {@code undeadnights.configuration.<option>} and {@code .tooltip}.
 */
@Mod(value = UndeadNights.MOD_ID, dist = Dist.CLIENT)
public class UndeadNightsClient {
    public UndeadNightsClient(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }
}
