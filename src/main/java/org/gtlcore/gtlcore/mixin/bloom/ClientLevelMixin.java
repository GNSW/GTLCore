package org.gtlcore.gtlcore.mixin.bloom;

import org.gtlcore.gtlcore.client.bloom.BloomClient;
import org.gtlcore.gtlcore.client.bloom.SectionMeshes;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Track received block-state changes independently of renderer/backend dirty hooks. */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {

    @ModifyReturnValue(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("RETURN"))
    private boolean gtlcore$bloom$state(boolean changed, BlockPos pos, BlockState state, int flags, int recursion) {
        if (changed && SectionMeshes.tracking() && (Object) this == Minecraft.getInstance().level)
            BloomClient.MESHES.dirtyBlock(pos.getX(), pos.getY(), pos.getZ());
        return changed;
    }
}
