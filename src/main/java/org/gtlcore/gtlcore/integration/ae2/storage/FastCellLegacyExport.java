package org.gtlcore.gtlcore.integration.ae2.storage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.util.DirectoryLock;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.UUID;

/** Offline downgrade of a stopped world's backup. Never write to the source world. */
public final class FastCellLegacyExport {

    private FastCellLegacyExport() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("Expected world backup and output directory");
        Path world = Path.of(args[0]).toRealPath();
        Path output = Path.of(args[1]).toRealPath();
        if (output.startsWith(world) || DirectoryLock.isLocked(world)) throw new IOException("Use a stopped world backup and an external output directory");
        Path data = world.resolve("data");
        CompoundTag manager = NbtIo.readCompressed(data.resolve("disk_manager.dat").toFile());
        if (!(manager.getCompound("data").get("disklist") instanceof ListTag list)) throw new IOException("Invalid disk_manager.dat");
        var disks = new LinkedHashMap<UUID, CompoundTag>();
        for (var tag : list) {
            if (!(tag instanceof CompoundTag entry) || !entry.hasUUID("diskuuid") ||
                    !entry.contains("diskdata", CompoundTag.TAG_COMPOUND) ||
                    disks.put(entry.getUUID("diskuuid"), entry) != null)
                throw new IOException("Invalid or duplicate disk_manager.dat entry");
        }

        var exported = new HashSet<UUID>();
        var directory = data.resolve("gtlcore/fast_infinity_cells");
        var checkpoint = new FastCellCheckpoint(directory);
        checkpoint.open(true);
        for (var it = disks.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            if (!checkpoint.retired(entry.getKey())) continue;
            if (!entry.getValue().getCompound("diskdata").getBoolean("isFastCell")) throw new IOException("Conflicting retired disk UUID " + entry.getKey());
            exported.add(entry.getKey());
            it.remove();
        }
        try (var files = Files.newDirectoryStream(directory, "*.gfc")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                UUID id = UUID.fromString(name.substring(0, name.length() - 4));
                CompoundTag previous = disks.get(id);
                if (checkpoint.retired(id) || !exported.add(id) || previous != null && !previous.getCompound("diskdata").getBoolean("isFastCell")) {
                    throw new IOException("Conflicting disk UUID " + id);
                }
                var cell = new InfinityCellDataStorage(true);
                var total = BigInteger.ZERO;
                for (var record : new FastCellFile(file).readComplete().values()) {
                    var amount = record.amount();
                    total = total.add(amount);
                    if (total.bitLength() > 127) throw new IOException("Legacy Int128 capacity exceeded for " + id);
                    cell.stackKeys.add(record.key());
                    cell.amounts.add(new LongArrayTag(new long[] { amount.shiftRight(64).longValue(), amount.longValue() }));
                }
                if (total.signum() == 0) {
                    disks.remove(id);
                    continue;
                }
                cell.totalAmount = total.doubleValue();
                var entry = new CompoundTag();
                entry.putUUID("diskuuid", id);
                entry.put("diskdata", cell.toNbt());
                disks.put(id, entry);
            }
        }
        if (exported.isEmpty() && !Files.isRegularFile(directory.resolve("retired")) || DirectoryLock.isLocked(world))
            throw new IOException("No fast cells found or world in use");
        var converted = new ListTag();
        converted.addAll(disks.values());
        manager.getCompound("data").put("disklist", converted);
        Path folder = Files.createTempDirectory(output, "fast-cell-export-");
        Path temp = folder.resolve("disk_manager.dat.tmp");
        NbtIo.writeCompressed(manager, temp.toFile());
        Path result = Files.move(temp, folder.resolve("disk_manager.dat"));
        System.out.println("Converted " + exported.size() + " fast cell files. Legacy data saved to " + result);
    }
}
