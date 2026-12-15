package org.gtlcore.gtlcore.client;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraftforge.fml.ModList;

import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicBoolean;

/** Overlap first-use class transformation with the integrated server's data loading. */
public final class WorldEntryClasses {

    private static final AtomicBoolean STARTED = new AtomicBoolean();

    private WorldEntryClasses() {}

    public static void prepare() {
        if (ForkJoinPool.getCommonPoolParallelism() < 2 || !STARTED.compareAndSet(false, true)) return;
        // Use Forge's existing metadata. No extra jar walk and no static initializers,
        // plugin callbacks or JEI registration on the worker.
        var mods = ModList.get();
        if (!mods.isLoaded("jei")) return;
        var gameLoader = WorldEntryClasses.class.getClassLoader();
        ForkJoinPool.commonPool().execute(() -> {
            // Forge's event transformer resolves parent classes using the context
            // loader, even when the target class was requested with an explicit loader.
            var worker = Thread.currentThread();
            var previous = worker.getContextClassLoader();
            try {
                worker.setContextClassLoader(gameLoader);
                load("gtceu", "com.gregtechceu.gtceu.data.recipe.", "com.gregtechceu.gtceu.integration.jei.");
                // These are linked for the first level, player and local connection.
                // Keep actual level construction and network setup on their owning threads.
                for (String name : new String[] {
                        "server.level.ServerLevel", "server.level.ChunkMap", "server.level.ServerChunkCache",
                        "world.level.chunk.LevelChunk", "world.level.chunk.storage.ChunkSerializer",
                        "client.server.IntegratedServer", "server.players.PlayerList", "server.level.ServerPlayer",
                        "server.network.ServerConnectionListener", "server.network.ServerGamePacketListenerImpl",
                        "client.multiplayer.ClientLevel", "client.multiplayer.ClientPacketListener",
                        "client.player.LocalPlayer"
                }) {
                    link("net.minecraft." + name, gameLoader);
                }
                load(GTLCore.MOD_ID, "org.gtlcore.gtlcore.integration.jei.", "org.gtlcore.gtlcore.client.preview.");
                load("embeddium", "me.jellysquid.mods.sodium.client.render.chunk.", "me.jellysquid.mods.sodium.client.world.");
                load("jei", "mezz.jei.library.", "mezz.jei.gui.");
                load("jeresources", "jeresources.jei.", "jeresources.registry.");
            } finally {
                worker.setContextClassLoader(previous);
            }
        });
    }

    private static void load(String mod, String first, String second) {
        if (!ModList.get().isLoaded(mod)) return;
        var file = ModList.get().getModFileById(mod);
        if (file == null) return;
        var loader = WorldEntryClasses.class.getClassLoader();
        for (var entry : file.getFile().getScanResult().getClasses()) {
            String name = entry.clazz().getClassName();
            if (!name.startsWith(first) && !name.startsWith(second)) continue;
            link(name, loader);
        }
    }

    private static void link(String name, ClassLoader loader) {
        try {
            Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError ignored) {
            // Optional integrations are resolved on demand by their owning plugin.
        }
    }
}
