package org.gtlcore.gtlcore.mixin.ae2.client;

import net.minecraft.world.phys.AABB;

import appeng.blockentity.AEBaseBlockEntity;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(AEBaseBlockEntity.class)
public abstract class AEBaseBlockEntityBoundsMixin {

    @Unique
    private AABB gtlcore$unitBounds;

    // Only AE2's base implementation returns a fixed unit cube. Subclasses that
    // override the bounds (e.g. larger machines) still run their own implementation.
    @WrapMethod(method = "getRenderBoundingBox", remap = false)
    private AABB gtlcore$reuseUnitBounds(Operation<AABB> original) {
        var pos = ((AEBaseBlockEntity) (Object) this).getBlockPos();
        var box = gtlcore$unitBounds;
        if (box != null && box.minX == pos.getX() && box.minY == pos.getY() && box.minZ == pos.getZ()) return box;

        box = original.call();
        if (box.minX == pos.getX() && box.minY == pos.getY() && box.minZ == pos.getZ() &&
                box.maxX == pos.getX() + 1 && box.maxY == pos.getY() + 1 && box.maxZ == pos.getZ() + 1) {
            gtlcore$unitBounds = box;
        }
        return box;
    }
}
