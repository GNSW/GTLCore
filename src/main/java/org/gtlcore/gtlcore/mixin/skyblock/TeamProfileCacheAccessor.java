package org.gtlcore.gtlcore.mixin.skyblock;

import com.mojang.authlib.GameProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.Set;

@Pseudo
@Mixin(targets = "de.melanx.skyblockbuilder.client.GameProfileCache", remap = false)
public interface TeamProfileCacheAccessor {

    @Invoker("addProfiles")
    static void gtlcore$addProfiles(Set<GameProfile> profiles) {
        throw new AssertionError();
    }
}
