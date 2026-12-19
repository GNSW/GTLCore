package org.gtlcore.gtlcore.mixin.skyblock;

import org.gtlcore.gtlcore.integration.kjs.C2Pack;
import org.gtlcore.gtlcore.integration.kjs.PendingTeamProfile;
import org.gtlcore.gtlcore.integration.kjs.client.TeamNameUpdate;

import net.minecraft.Util;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.GameProfileCache;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.authlib.GameProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;

@Pseudo
@Mixin(targets = "de.melanx.skyblockbuilder.util.RandomUtility", remap = false)
public abstract class TeamNamesMixin {

    // Only uncached display names of saved island members reach this call. The login path is separate.
    @Unique
    private static final Map<MinecraftServer, Map<UUID, PendingTeamProfile>> gtlcore$pendingNames = new WeakHashMap<>();

    @WrapOperation(method = "getGameProfiles",
                   at = @At(value = "INVOKE",
                            target = "Lde/melanx/skyblockbuilder/util/RandomUtility;fetchProfileOrUnknown(Lnet/minecraft/server/MinecraftServer;Ljava/util/UUID;Z)Lcom/mojang/authlib/GameProfile;"))
    private static GameProfile gtlcore$teamName(MinecraftServer server, UUID id, boolean secure, Operation<GameProfile> lookup) {
        if (!C2Pack.ENABLED || !server.isSameThread()) {
            return lookup.call(server, id, secure);
        }
        var owner = server.getSingleplayerProfile();
        if (owner != null && id.equals(owner.getId())) return owner;
        Map<UUID, PendingTeamProfile> names;
        synchronized (gtlcore$pendingNames) {
            names = gtlcore$pendingNames.computeIfAbsent(server, ignored -> new HashMap<>());
        }
        var existing = names.get(id);
        if (existing != null) return existing;
        var pending = new PendingTeamProfile(id);
        names.put(id, pending);
        CompletableFuture.supplyAsync(() -> lookup.call(server, id, secure), Util.ioPool())
                .whenCompleteAsync((profile, error) -> {
                    names.remove(id);
                    if (!server.isRunning() || error != null || profile == null || profile.getName() == null ||
                            "Unknown".equals(profile.getName()) || !id.equals(profile.getId())) {
                        pending.resolved.complete(null);
                        return;
                    }
                    var cache = server.getProfileCache();
                    var current = cache == null ? profile : cache.get(id).orElse(profile);
                    if (cache != null && current == profile) cache.add(profile);
                    if (server.isDedicatedServer()) TeamProfileCacheAccessor.gtlcore$addProfiles(Set.of(current));
                    else TeamNameUpdate.apply(server, current);
                    pending.resolved.complete(current);
                }, server);
        return pending;
    }

    @WrapOperation(method = "getGameProfiles",
                   at = @At(value = "INVOKE",
                            remap = true,
                            target = "Lnet/minecraft/server/players/GameProfileCache;add(Lcom/mojang/authlib/GameProfile;)V"))
    private static void gtlcore$doNotPersistPlaceholder(GameProfileCache cache, GameProfile profile, Operation<Void> add) {
        if (!(profile instanceof PendingTeamProfile)) add.call(cache, profile);
    }
}
