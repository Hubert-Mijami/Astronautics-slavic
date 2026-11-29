package com.encdata.astronautics.events.client;

import com.encdata.astronautics.Astronautics;
import net.createmod.catnip.config.ui.BaseConfigScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(value = Astronautics.MOD_ID, dist = Dist.CLIENT)
public final class AstronauticsNeoForgeClient {
    public AstronauticsNeoForgeClient(ModContainer modContainer) {
        modContainer.registerExtensionPoint(IConfigScreenFactory.class,
                (container, screen) -> new BaseConfigScreen(screen, Astronautics.MOD_ID));
    }
}
