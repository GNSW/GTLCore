package org.gtlcore.gtlcore.client;

import org.gtlcore.gtlcore.api.event.SourceTooltipRegistrationEvent;
import org.gtlcore.gtlcore.client.ae2.wireless.WirelessAeClient;
import org.gtlcore.gtlcore.client.audio.PlushieMusicClient;
import org.gtlcore.gtlcore.client.bloom.BloomClient;
import org.gtlcore.gtlcore.client.renderer.entity.WheelchairRenderer;
import org.gtlcore.gtlcore.client.renderer.item.PlushieCurioRenderer;
import org.gtlcore.gtlcore.client.renderer.machine.HarmonyAnimationRenderer;
import org.gtlcore.gtlcore.common.CommonProxy;
import org.gtlcore.gtlcore.common.entity.AdvancedWheelchairEntity;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@OnlyIn(Dist.CLIENT)
public class ClientProxy extends CommonProxy {

    public ClientProxy() {
        super();
        init();
    }

    public static void init() {
        CraftingUnitModelProvider.initCraftingUnitModels();
        FMLJavaModLoadingContext.get().getModEventBus().addListener(
                org.gtlcore.gtlcore.client.renderer.item.PlushieColors::register);
        FMLJavaModLoadingContext.get().getModEventBus().addListener(
                org.gtlcore.gtlcore.client.renderer.item.PlushieColors::registerBlocks);
        FMLJavaModLoadingContext.get().getModEventBus().addListener(
                org.gtlcore.gtlcore.client.renderer.item.StructureMaterialColors::register);
        BloomClient.init();
        PlushieMusicClient.register();
        org.gtlcore.gtlcore.client.plushie.PlushieHeadClient.register();
        org.gtlcore.gtlcore.client.ftbquests.QuestTranslationsClient.init();
        org.gtlcore.gtlcore.client.monitor.EnergyMonitorRenderer.register(FMLJavaModLoadingContext.get().getModEventBus());
        org.gtlcore.gtlcore.client.monitor.MachineMonitorClient.register();
        WirelessAeClient.register(FMLJavaModLoadingContext.get().getModEventBus());
        FMLJavaModLoadingContext.get().getModEventBus().addListener(WheelchairRenderer::register);
        MinecraftForge.EVENT_BUS.addListener(ClientProxy::onWheelchairInput);
        HarmonyAnimationRenderer.register(FMLJavaModLoadingContext.get().getModEventBus());
    }

    private static void onWheelchairInput(MovementInputUpdateEvent event) {
        if (event.getEntity().getControlledVehicle() instanceof AdvancedWheelchairEntity chair) {
            chair.setAscending(event.getInput().jumping);
        }
    }

    @Override
    protected void clientSetup(final FMLClientSetupEvent event) {
        super.clientSetup(event);
        if (ModList.get().isLoaded("curios")) {
            PlushieCurioRenderer.register();
        }
        event.enqueueWork(() -> {
            // Fire event to allow mods to register their own source tooltips
            FMLJavaModLoadingContext.get().getModEventBus().post(new SourceTooltipRegistrationEvent());
        });
    }
}
