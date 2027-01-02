package org.gtlcore.gtlcore.common;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.common.data.*;
import org.gtlcore.gtlcore.common.data.machines.GeneratorMachine;
import org.gtlcore.gtlcore.common.machine.multiblock.part.ae.PatternBufferProxyUIFactory;
import org.gtlcore.gtlcore.config.ConfigHolder;
import org.gtlcore.gtlcore.integration.ae2.InfinityCellGuiHandler;
import org.gtlcore.gtlcore.integration.ae2.storage.CircuitInfinityCellHandler;
import org.gtlcore.gtlcore.integration.ae2.storage.FastInfinityCellHandler;
import org.gtlcore.gtlcore.integration.ae2.storage.InfinityCellHandler;
import org.gtlcore.gtlcore.integration.ae2.wireless.CuriosTerminalLocator;
import org.gtlcore.gtlcore.integration.ae2.wireless.GTLWirelessAeContent;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAeNetworkRuntime;
import org.gtlcore.gtlcore.integration.ae2.wireless.WirelessAePackets;
import org.gtlcore.gtlcore.integration.ftbu.AreaShape;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.content.C2Content;
import org.gtlcore.gtlcore.integration.kjs.events.C2Events;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes;
import org.gtlcore.gtlcore.integration.kjs.world.C2World;
import org.gtlcore.gtlcore.network.GTLNetworkHandler;
import org.gtlcore.gtlcore.network.GtlTerminalHotbarPackets;
import org.gtlcore.gtlcore.network.GtlTerminalPackets;
import org.gtlcore.gtlcore.network.InfiniteSprayCanPackets;

import com.gregtechceu.gtceu.api.GTCEuAPI;
import com.gregtechceu.gtceu.api.data.chemical.material.event.MaterialEvent;
import com.gregtechceu.gtceu.api.data.chemical.material.event.MaterialRegistryEvent;
import com.gregtechceu.gtceu.api.data.chemical.material.event.PostMaterialEvent;
import com.gregtechceu.gtceu.api.machine.MachineDefinition;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.condition.RecipeConditionType;

import com.lowdragmc.lowdraglib.gui.factory.UIFactory;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

import appeng.api.storage.StorageCells;
import appeng.core.AELog;

import static org.gtlcore.gtlcore.api.registries.GTLRegistration.REGISTRATE;

public class CommonProxy {

    public CommonProxy() {
        CommonProxy.init();
        IEventBus eventBus = FMLJavaModLoadingContext.get().getModEventBus();
        C2World.register(eventBus);
        if (C2Pack.ENABLED) {
            eventBus.addListener(C2Pack::addPack);
            C2Content.register(eventBus);
            C2Events.register(eventBus);
            eventBus.addListener((FMLLoadCompleteEvent event) -> event.enqueueWork(C2Recipes::prepare));
        }
        REGISTRATE.registerEventListeners(eventBus);
        GTLStats.register(eventBus);
        GTLEntities.register(eventBus);
        GTLRecipes.register(eventBus);
        GTLPlushies.register(eventBus);
        GTLStructureContent.register(eventBus);
        GTLWirelessAeContent.register(eventBus);
        org.gtlcore.gtlcore.integration.gtmt.monitor.EnergyMonitorContent.register(eventBus);
        org.gtlcore.gtlcore.integration.monitor.MachineMonitorContent.register(eventBus);
        WirelessAeNetworkRuntime.register(MinecraftForge.EVENT_BUS);
        WirelessAePackets.register();
        org.gtlcore.gtlcore.network.ManipulatorPackets.register();
        InfiniteSprayCanPackets.register();
        GtlTerminalPackets.register();
        GtlTerminalHotbarPackets.register();
        org.gtlcore.gtlcore.network.PlushieHeadPackets.register();
        MinecraftForge.EVENT_BUS.addListener(org.gtlcore.gtlcore.common.command.WineJumpCommand::register);
        MinecraftForge.EVENT_BUS.addListener(org.gtlcore.gtlcore.common.structure.material.StructureMaterials::onItemTooltip);
        org.gtlcore.gtlcore.integration.ftbquests.QuestTranslationNetwork.register();
        CuriosTerminalLocator.register();
        eventBus.addListener(this::commonSetup);
        eventBus.addListener(this::clientSetup);
        eventBus.addListener(this::addMaterialRegistries);
        eventBus.addListener(this::addMaterials);
        eventBus.addListener(this::modifyMaterials);
        eventBus.addGenericListener(RecipeConditionType.class, this::registerRecipeConditions);
        eventBus.addGenericListener(GTRecipeType.class, this::registerRecipeTypes);
        eventBus.addGenericListener(MachineDefinition.class, this::registerMachines);
    }

    public static void init() {
        GTLCreativeModeTabs.init();
        ConfigHolder.init();
        AreaShape.register();
        UIFactory.register(PatternBufferProxyUIFactory.INSTANCE);
        // 触发内置结构预设加载（读取 classpath 下的 platforms/*.mbs）
        org.gtlcore.gtlcore.common.structure.registry.StructureTemplateRegistry.presetCount();
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        StorageCells.addCellHandler(InfinityCellHandler.INSTANCE);
        StorageCells.addCellHandler(FastInfinityCellHandler.INSTANCE);
        StorageCells.addCellHandler(CircuitInfinityCellHandler.INSTANCE);
        StorageCells.addCellGuiHandler(new InfinityCellGuiHandler());
        event.enqueueWork(this::postRegistrationInitialization).whenComplete((res, err) -> {
            if (err != null) {
                AELog.warn(err);
            }
        });
    }

    public void postRegistrationInitialization() {
        org.gtlcore.gtlcore.integration.ae2.manipulator.ManipulatorNetwork.register();
        GTLItems.InitUpgrades();
        GTLNetworkHandler.INSTANCE.init();
    }

    protected void clientSetup(final FMLClientSetupEvent event) {}

    // You MUST have this for custom materials.
    // Remember to register them not to GT's namespace, but your own.
    private void addMaterialRegistries(MaterialRegistryEvent event) {
        GTCEuAPI.materialManager.createRegistry(GTLCore.MOD_ID);
    }

    // As well as this.
    private void addMaterials(MaterialEvent event) {
        GTLMaterials.init();
    }

    // This is optional, though.
    private void modifyMaterials(PostMaterialEvent event) {}

    private void registerRecipeTypes(GTCEuAPI.RegisterEvent<ResourceLocation, GTRecipeType> event) {
        GTLRecipeTypes.init();
    }

    private void registerRecipeConditions(GTCEuAPI.RegisterEvent<ResourceLocation, RecipeConditionType<?>> event) {
        GTLRecipeConditions.init();
    }

    private void registerMachines(GTCEuAPI.RegisterEvent<ResourceLocation, MachineDefinition> event) {
        GTLMachines.init();
        GeneratorMachine.LARGE_SEMI_FLUID_GENERATOR.setRecipeTypes(new GTRecipeType[] { GTLRecipeTypes.SEMI_FLUID_GENERATOR_FUELS });
    }
}
