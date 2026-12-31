package org.gtlcore.gtlcore.client.ae2;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;

import appeng.blockentity.networking.CableBusBlockEntity;
import appeng.blockentity.networking.CableBusTESR;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

/** Move CableBusTESR's no-op check before bounding boxes, frustum tests, lighting and poses. */
public final class CableRenderFilter {

    private BlockEntityType<?> checkedType;
    private boolean standardRenderer;
    private BlockEntity[] scratch;

    @Nullable
    public BlockEntity[] select(BlockEntity[] entries, Long2ObjectMap<?> breaking, BlockEntityRenderDispatcher dispatcher) {
        var player = Minecraft.getInstance().player;
        if (player == null) return entries;
        boolean damage = !breaking.isEmpty();
        int kept = 0;
        for (int i = 0; i < entries.length; i++) {
            BlockEntity entity = entries[i];
            if (entity.getClass() == CableBusBlockEntity.class) {
                var cable = (CableBusBlockEntity) entity;
                // The dispatcher maps types to renderers. Recheck the mapping every pass,
                // and the dynamic flag every visit, even if the section hasn't been rebuilt.
                if (checkedType != cable.getType()) {
                    checkedType = cable.getType();
                    var renderer = dispatcher.getRenderer(cable);
                    standardRenderer = renderer != null && renderer.getClass() == CableBusTESR.class;
                }
                if (standardRenderer && !cable.getCableBus().isRequiresDynamicRender() &&
                        !(damage && breaking.containsKey(cable.getBlockPos().asLong())) &&
                        !cable.hasCustomOutlineRendering(player)) {
                    if (kept == i) {
                        if (scratch == null || scratch.length < entries.length) scratch = new BlockEntity[entries.length];
                        System.arraycopy(entries, 0, scratch, 0, kept);
                    }
                    continue;
                }
            }
            if (kept < i) scratch[kept] = entity;
            kept++;
        }
        if (kept == entries.length) return entries;
        if (kept == 0) return null;
        return Arrays.copyOf(scratch, kept);
    }
}
