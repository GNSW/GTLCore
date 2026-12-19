package org.gtlcore.gtlcore.utils;

import org.gtlcore.gtlcore.integration.ae2.storage.FastCellStore;
import org.gtlcore.gtlcore.integration.ae2.storage.InfinityCellDataStorage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;

public class StorageManager extends SavedData {

    private final Object2ObjectMap<UUID, InfinityCellDataStorage> disks;
    private FastCellStore fastCells;

    public StorageManager() {
        disks = new Object2ObjectOpenHashMap<>();
        this.setDirty();
    }

    private StorageManager(Object2ObjectMap<UUID, InfinityCellDataStorage> disks) {
        this.disks = disks;
        this.setDirty();
    }

    @Override
    public @NotNull CompoundTag save(@NotNull CompoundTag nbt) {
        // Keep uncommitted migrations in this save. LevelEvent.Save supplies the final
        // barrier, so the writer can run while vanilla serializes the rest of the world.
        if (fastCells != null) fastCells.prepareSave();
        ListTag diskList = new ListTag();
        for (Map.Entry<UUID, InfinityCellDataStorage> entry : disks.entrySet()) {
            UUID uuid = entry.getKey();
            InfinityCellDataStorage storage = entry.getValue();

            if (uuid == null || storage == null) continue;

            CompoundTag disk = new CompoundTag();
            disk.putUUID("diskuuid", uuid);
            disk.put("diskdata", storage.toNbt());
            diskList.add(disk);
        }

        nbt.put("disklist", diskList);
        return nbt;
    }

    public static StorageManager readNbt(CompoundTag nbt) {
        Object2ObjectMap<UUID, InfinityCellDataStorage> disks = new Object2ObjectOpenHashMap<>();
        ListTag diskList = nbt.getList("disklist", CompoundTag.TAG_COMPOUND);
        for (int i = 0; i < diskList.size(); i++) {
            CompoundTag disk = diskList.getCompound(i);
            disks.put(disk.getUUID("diskuuid"), InfinityCellDataStorage.fromNbt(disk.getCompound("diskdata")));
        }
        return new StorageManager(disks);
    }

    public void updateDisk(UUID uuid, InfinityCellDataStorage infinityCellDataStorage) {
        disks.put(uuid, infinityCellDataStorage);
        setDirty();
    }

    public void removeDisk(UUID uuid) {
        disks.remove(uuid);
        setDirty();
    }

    public InfinityCellDataStorage getOrCreateDisk(UUID uuid, boolean isFastCell) {
        if (!disks.containsKey(uuid)) {
            updateDisk(uuid, new InfinityCellDataStorage(isFastCell));
        }
        return disks.get(uuid);
    }

    public void modifyDisk(UUID diskID, ListTag stackKeys, ListTag amounts, double totalAmount, boolean isFastCell) {
        InfinityCellDataStorage diskToModify = getOrCreateDisk(diskID, isFastCell);
        if (stackKeys != null && amounts != null) {
            diskToModify.stackKeys = stackKeys;
            diskToModify.amounts = amounts;
        }
        diskToModify.totalAmount = totalAmount;

        updateDisk(diskID, diskToModify);
    }

    public InfinityCellDataStorage fastDisk(UUID id) {
        var disk = disks.get(id);
        return disk != null && disk.isFastCell ? disk : null;
    }

    public FastCellStore fastCells() {
        return fastCells;
    }

    public static StorageManager getInstance(MinecraftServer server) {
        ServerLevel world = server.getLevel(ServerLevel.OVERWORLD);
        StorageManager manager = world.getDataStorage().computeIfAbsent(StorageManager::readNbt, StorageManager::new,
                "disk_manager");
        if (manager.fastCells == null) manager.fastCells = new FastCellStore(server.getWorldPath(LevelResource.ROOT), manager);
        return manager;
    }
}
