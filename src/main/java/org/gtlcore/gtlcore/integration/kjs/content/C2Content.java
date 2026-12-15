package org.gtlcore.gtlcore.integration.kjs.content;

import com.gregtechceu.gtceu.api.item.RendererBlockItem;
import com.gregtechceu.gtceu.common.block.CoilBlock;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Native c2 registrations keep the original registry keys, including the kubejs namespace. */
public final class C2Content {

    private static final ResourceLocation TAB = id("tab");
    private static final ResourceLocation RAW_COAL = new ResourceLocation("gtceu", "raw_coal");
    private static final ResourceLocation COMPRESSED = id("diamond_compressed_block");
    private static final List<String> BLOCKS = new ArrayList<>();
    private static final List<Item> ITEMS = new ArrayList<>();

    private C2Content() {}

    public static void register(IEventBus modBus) {
        modBus.addListener(C2Content::registerContent);
        modBus.addListener(C2Content::creative);
        C2Fluid.register(modBus);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGHEST, C2Content::fuel);
    }

    static ResourceLocation id(String path) {
        return new ResourceLocation("kubejs", path);
    }

    private static void registerContent(RegisterEvent event) {
        event.register(Registries.BLOCK, registry -> C2Blocks.register((name, factory) -> {
            // Core loads after KubeJS. An explicit startup override owns both the block and its item.
            if (ForgeRegistries.BLOCKS.containsKey(id(name))) return;
            registry.register(id(name), factory.get());
            BLOCKS.add(name);
        }));
        event.register(Registries.ITEM, registry -> {
            ItemRegistration items = (name, factory) -> {
                if (ForgeRegistries.ITEMS.containsKey(id(name))) return;
                var item = factory.get();
                registry.register(id(name), item);
                ITEMS.add(item);
            };
            C2Items.register(items);
            for (String name : BLOCKS) {
                items.add(name, () -> {
                    Block block = ForgeRegistries.BLOCKS.getValue(id(name));
                    return block instanceof CoilBlock ? new RendererBlockItem(block, new Item.Properties()) :
                            new BlockItem(block, new Item.Properties());
                });
            }
            C2Fluid.registerBucket(items);
        });
    }

    private static void creative(BuildCreativeModeTabContentsEvent event) {
        if (TAB.equals(event.getTabKey().location())) ITEMS.forEach(event::accept);
    }

    private static void fuel(FurnaceFuelBurnTimeEvent event) {
        var item = event.getItemStack().getItem();
        if (item == Items.DIAMOND) event.setBurnTime(1_280_000);
        else if (item == Items.DIAMOND_BLOCK) event.setBurnTime(12_800_000);
        else if (item == ForgeRegistries.ITEMS.getValue(RAW_COAL)) event.setBurnTime(1600);
        else if (item == ForgeRegistries.ITEMS.getValue(COMPRESSED)) event.setBurnTime(120_000_000);
    }

    interface ItemRegistration {

        void add(String name, Supplier<Item> factory);

        default void add(String name) {
            add(name, () -> new Item(new Item.Properties()));
        }
    }
}
