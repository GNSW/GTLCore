package org.gtlcore.gtlcore.integration.kjs.content;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterColorHandlersEvent;
import net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions;
import net.minecraftforge.common.SoundActions;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.fluids.ForgeFlowingFluid;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;

import java.util.function.Consumer;

final class C2Fluid {

    private static final ResourceLocation SOURCE = C2Content.id("gelid_cryotheum");
    private static final ResourceLocation FLOWING = C2Content.id("flowing_gelid_cryotheum");
    private static final ResourceLocation BUCKET = C2Content.id("gelid_cryotheum_bucket");
    private static Item bucket;

    private C2Fluid() {}

    static void register(IEventBus bus) {
        bus.addListener(C2Fluid::registerFluid);
        if (FMLEnvironment.dist == Dist.CLIENT) bus.addListener(Client::colors);
    }

    private static FlowingFluid source() {
        return (FlowingFluid) ForgeRegistries.FLUIDS.getValue(SOURCE);
    }

    private static FlowingFluid flowing() {
        return (FlowingFluid) ForgeRegistries.FLUIDS.getValue(FLOWING);
    }

    private static void registerFluid(RegisterEvent event) {
        event.register(ForgeRegistries.Keys.FLUID_TYPES, registry -> {
            if (!ForgeRegistries.FLUID_TYPES.get().containsKey(SOURCE)) {
                registry.register(SOURCE, new Cryotheum());
            }
        });
        event.register(Registries.FLUID, registry -> {
            if (ForgeRegistries.FLUIDS.containsKey(SOURCE)) return;
            var properties = new ForgeFlowingFluid.Properties(() -> ForgeRegistries.FLUID_TYPES.get().getValue(SOURCE),
                    C2Fluid::source, C2Fluid::flowing)
                    .explosionResistance(100)
                    .bucket(() -> ForgeRegistries.ITEMS.getValue(BUCKET))
                    .block(() -> (LiquidBlock) ForgeRegistries.BLOCKS.getValue(SOURCE));
            registry.register(SOURCE, new ForgeFlowingFluid.Source(properties));
            registry.register(FLOWING, new ForgeFlowingFluid.Flowing(properties));
        });
        event.register(Registries.BLOCK, registry -> {
            if (!ForgeRegistries.BLOCKS.containsKey(SOURCE)) {
                registry.register(SOURCE, new LiquidBlock(C2Fluid::flowing,
                        BlockBehaviour.Properties.copy(Blocks.WATER).noCollission().strength(100).noLootTable()));
            }
        });
    }

    static void registerBucket(C2Content.ItemRegistration items) {
        items.add(BUCKET.getPath(), () -> bucket = new BucketItem(C2Fluid::source, new Item.Properties().stacksTo(1)));
    }

    private static final class Cryotheum extends FluidType {

        private Cryotheum() {
            super(Properties.create().descriptionId("fluid.kubejs.gelid_cryotheum").temperature(10).lightLevel(8)
                    .sound(SoundActions.BUCKET_FILL, SoundEvents.BUCKET_FILL)
                    .sound(SoundActions.BUCKET_EMPTY, SoundEvents.BUCKET_EMPTY));
        }

        @Override
        public void initializeClient(Consumer<IClientFluidTypeExtensions> consumer) {
            consumer.accept(new Client());
        }
    }

    private static final class Client implements IClientFluidTypeExtensions {

        private static final ResourceLocation STILL = C2Content.id("block/fluid/gelid_cryotheum");
        private static final ResourceLocation FLOW = C2Content.id("block/fluid/gelid_cryotheum_flow");

        @Override
        public ResourceLocation getStillTexture() {
            return STILL;
        }

        @Override
        public ResourceLocation getFlowingTexture() {
            return FLOW;
        }

        private static void colors(RegisterColorHandlersEvent.Item event) {
            if (bucket != null) event.register((stack, index) -> index == 1 ? 0xff2ab0fa : -1, bucket);
        }
    }
}
