package org.gtlcore.gtlcore.integration.kjs.client;

import org.gtlcore.gtlcore.mixin.skyblock.TeamProfileCacheAccessor;

import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;

import com.mojang.authlib.GameProfile;

import java.util.Set;

public final class TeamNameUpdate {

    private TeamNameUpdate() {}

    public static void apply(MinecraftServer server, GameProfile profile) {
        var client = Minecraft.getInstance();
        client.execute(() -> {
            if (client.getSingleplayerServer() == server) TeamProfileCacheAccessor.gtlcore$addProfiles(Set.of(profile));
        });
    }
}
