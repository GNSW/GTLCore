package org.gtlcore.gtlcore.mixin.skyblock;

import org.gtlcore.gtlcore.integration.kjs.PendingTeamProfile;

import net.minecraftforge.network.PacketDistributor;

import com.mojang.authlib.GameProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

@Pseudo
@Mixin(targets = "de.melanx.skyblockbuilder.network.SkyNetwork", remap = false)
public abstract class TeamProfileNetworkMixin {

    @Invoker("sendProfilesInBatches")
    protected abstract void gtlcore$sendProfiles(PacketDistributor.PacketTarget target, Set<GameProfile> profiles);

    // If the player joined while a query was in flight, update only the original packet recipients.
    @Inject(method = "sendProfilesInBatches", at = @At("RETURN"))
    private void gtlcore$followUp(PacketDistributor.PacketTarget target, Set<GameProfile> profiles, CallbackInfo ci) {
        for (var profile : profiles) {
            if (profile instanceof PendingTeamProfile pending) {
                pending.resolved.thenAccept(result -> {
                    if (result != null) gtlcore$sendProfiles(target, Set.of(result));
                });
            }
        }
    }
}
