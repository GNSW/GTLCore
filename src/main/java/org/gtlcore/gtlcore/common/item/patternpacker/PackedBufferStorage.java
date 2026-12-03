package org.gtlcore.gtlcore.common.item.patternpacker;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import com.mojang.logging.LogUtils;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID)
public final class PackedBufferStorage {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String STORAGE_FOLDER = "gtlcore_packed_pattern_buffers";
    private static final Map<UUID, CompoundTag> CACHE = new ConcurrentHashMap<>();

    // Single-threaded FIFO executor prevents write/delete races on the same UUID
    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "GTLCore-PatternPacker-IO");
        thread.setDaemon(true);
        return thread;
    });

    private PackedBufferStorage() {}

    private static Path getStorageDir(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve(STORAGE_FOLDER);
    }

    public static UUID save(MinecraftServer server, CompoundTag data) {
        UUID id = UUID.randomUUID();
        CompoundTag copy = data.copy();
        CACHE.put(id, copy);

        Path dir = getStorageDir(server);
        Path target = dir.resolve(id + ".nbt");
        Path temp = dir.resolve(id + ".nbt.tmp");

        IO_EXECUTOR.execute(() -> {
            try {
                Files.createDirectories(dir);
                NbtIo.writeCompressed(copy, temp.toFile());
                try {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                LOGGER.error("Failed to write packed pattern buffer {}", id, e);
            }
        });
        return id;
    }

    @Nullable
    public static CompoundTag peekCopy(MinecraftServer server, UUID id) {
        CompoundTag cached = CACHE.get(id);
        if (cached != null) {
            return cached.copy();
        }

        Path file = getStorageDir(server).resolve(id + ".nbt");
        if (Files.exists(file)) {
            try {
                CompoundTag loaded = NbtIo.readCompressed(file.toFile());
                CACHE.put(id, loaded);
                return loaded.copy();
            } catch (IOException e) {
                LOGGER.error("Failed to read packed pattern buffer {}", id, e);
            }
        }
        return null;
    }

    public static void consume(MinecraftServer server, UUID id) {
        CACHE.remove(id);
        Path dir = getStorageDir(server);
        Path target = dir.resolve(id + ".nbt");
        Path temp = dir.resolve(id + ".nbt.tmp");

        IO_EXECUTOR.execute(() -> {
            try {
                Files.deleteIfExists(temp);
                Files.deleteIfExists(target);
            } catch (IOException e) {
                LOGGER.warn("Failed to delete consumed packed buffer file {}", target, e);
            }
        });
    }

    private static void flushAndClear() {
        Future<?> barrier = IO_EXECUTOR.submit(() -> {});
        try {
            barrier.get(10, TimeUnit.SECONDS);
        } catch (Throwable e) {
            LOGGER.error("Timed out flushing packed pattern buffer files during shutdown", e);
        }
        CACHE.clear();
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        flushAndClear();
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        CACHE.clear();
    }
}
