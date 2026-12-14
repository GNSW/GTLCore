package org.gtlcore.gtlcore.integration.kjs;

import com.mojang.authlib.GameProfile;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** A transient island member name. Never persist it to the server's profile cache. */
public final class PendingTeamProfile extends GameProfile {

    public final CompletableFuture<GameProfile> resolved = new CompletableFuture<>();

    public PendingTeamProfile(UUID id) {
        super(id, "Unknown");
    }
}
