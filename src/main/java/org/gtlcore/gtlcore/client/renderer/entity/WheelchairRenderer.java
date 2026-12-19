package org.gtlcore.gtlcore.client.renderer.entity;

import org.gtlcore.gtlcore.common.data.GTLEntities;
import org.gtlcore.gtlcore.common.data.GTLItems;
import org.gtlcore.gtlcore.common.entity.WheelchairEntity;

import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.EntityRenderersEvent;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

public final class WheelchairRenderer extends EntityRenderer<WheelchairEntity> {

    // 扶手内宽 9 像素，ExtendedAE 鱼大模型双臂展开约 18 像素。
    private static final float FISHBIG_SCALE = 9.0F / 18.0F;

    private final ItemRenderer itemRenderer;
    private final ItemStack model;

    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(GTLEntities.WHEELCHAIR.get(),
                context -> new WheelchairRenderer(context, GTLItems.WHEELCHAIR.asStack()));
        event.registerEntityRenderer(GTLEntities.ADVANCED_WHEELCHAIR.get(),
                context -> new WheelchairRenderer(context, GTLItems.ADVANCED_WHEELCHAIR.asStack()));
    }

    private WheelchairRenderer(EntityRendererProvider.Context context, ItemStack model) {
        super(context);
        this.model = model;
        itemRenderer = context.getItemRenderer();
        shadowRadius = GTLEntities.WHEELCHAIR.get().getWidth() / 2;
    }

    @Override
    public void render(WheelchairEntity chair, float yaw, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffers, int packedLight) {
        poseStack.pushPose();
        poseStack.translate(0, 0.5, 0);
        poseStack.mulPose(Axis.YP.rotationDegrees(-yaw));
        itemRenderer.renderStatic(model, ItemDisplayContext.NONE, packedLight, OverlayTexture.NO_OVERLAY,
                poseStack, buffers, chair.level(), chair.getId());
        ItemStack fishbig = chair.getFishbig();
        if (!fishbig.isEmpty()) {
            // 以轮椅模型中心为原点，座面中心位于 (8, 11, 8.5)。鱼大默认朝北，脚踏朝南。
            poseStack.translate(0, WheelchairEntity.SEAT_HEIGHT - 0.5, (8.5 - 8) / 16.0);
            poseStack.mulPose(Axis.YP.rotationDegrees(180));
            poseStack.scale(FISHBIG_SCALE, FISHBIG_SCALE, FISHBIG_SCALE);
            poseStack.translate(0, 0.5, 0);
            itemRenderer.renderStatic(fishbig, ItemDisplayContext.NONE, packedLight, OverlayTexture.NO_OVERLAY,
                    poseStack, buffers, chair.level(), chair.getId());
        }
        poseStack.popPose();
        super.render(chair, yaw, partialTick, poseStack, buffers, packedLight);
    }

    @Override
    public ResourceLocation getTextureLocation(WheelchairEntity chair) {
        return InventoryMenu.BLOCK_ATLAS;
    }
}
