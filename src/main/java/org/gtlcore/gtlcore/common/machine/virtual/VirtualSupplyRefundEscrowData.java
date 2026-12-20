package org.gtlcore.gtlcore.common.machine.virtual;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.saveddata.SavedData;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.ToLongBiFunction;

/**
 * Per-dimension {@link SavedData} escrow preserving un-flushed virtual-supplier fluid refunds, tail item refunds, and
 * overflow unparseable quarantine tags across Creative/no-drop block removals and {@code > 1 MiB} drop-budget
 * explosions when neither the ME network nor adjacent tanks can immediately absorb them.
 * <p>
 * Entries are stored in raw {@link CompoundTag} form so temporary mod-registry absence during world boot never throws
 * out of {@link #load(CompoundTag)} or discards persisted records. Refunds carry an AE2 grid/player owner
 * {@code securityKey} ({@link #UNOWNED_SECURITY_KEY} when unowned, which restricts recovery strictly to the original
 * {@link BlockPos}) so unrelated Skyblock teams in the same dimension can never drain each other's escrowed materials.
 */
public final class VirtualSupplyRefundEscrowData extends SavedData {

    private static final Logger LOGGER = LogManager.getLogger();

    public static final String DATA_NAME = "gtlcore_virtual_supply_escrow";
    public static final long UNOWNED_SECURITY_KEY = -1L;
    public static final int MAX_ESCROW_REFUND_RECORDS = 4_096;
    public static final int MAX_ESCROW_QUARANTINE_RECORDS = 512;
    public static final int MAX_SINGLE_RECORD_NBT_BYTES = VirtualIngredientRegistry.MAX_TOTAL_SEALED_NBT_BYTES;
    public static final long MAX_TOTAL_ESCROW_NBT_BYTES = 16L * 1024L * 1024L;

    private static final String TAG_REFUNDS = "Refunds";
    private static final String TAG_QUARANTINE = "Quarantine";
    private static final String TAG_POS = "Pos";
    private static final String TAG_SECURITY_KEY = "SecurityKey";
    private static final String TAG_KEY = "Key";
    private static final String TAG_AMOUNT = "Amount";
    private static final String TAG_LEGACY_SLOT = "LegacySlot";
    private static final String TAG_DATA = "Data";

    private record RefundKey(long posLong, long securityKey, CompoundTag keyTag) {}

    private static final class RefundBucket {

        final long posLong;
        final long securityKey;
        final CompoundTag keyTag;
        final int nbtBytes;
        long amount;

        RefundBucket(long posLong, long securityKey, CompoundTag keyTag, long amount, int nbtBytes) {
            this.posLong = posLong;
            this.securityKey = securityKey;
            this.keyTag = keyTag;
            this.amount = amount;
            this.nbtBytes = nbtBytes;
        }
    }

    public record QuarantineRecord(long posLong, long securityKey, boolean legacySlot, CompoundTag rawTag,
                                   int nbtBytes) {}

    private final Map<RefundKey, RefundBucket> refunds = new LinkedHashMap<>();
    private final List<QuarantineRecord> quarantineRecords = new ArrayList<>();
    private long totalNbtBytes;

    public static VirtualSupplyRefundEscrowData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                VirtualSupplyRefundEscrowData::load,
                VirtualSupplyRefundEscrowData::new,
                DATA_NAME);
    }

    public static long securityKeyForUuid(@Nullable UUID ownerUuid) {
        if (ownerUuid == null) {
            return UNOWNED_SECURITY_KEY;
        }
        long mixed = VirtualSupplyMissingScanner.mix64(ownerUuid.getMostSignificantBits() ^
                Long.rotateLeft(ownerUuid.getLeastSignificantBits(), 17) ^ 0x555549445F534543L);
        return mixed == UNOWNED_SECURITY_KEY ? -2L : mixed;
    }

    public static long securityKeyForPlayerId(int ae2PlayerId) {
        if (ae2PlayerId < 0) {
            return UNOWNED_SECURITY_KEY;
        }
        long mixed = VirtualSupplyMissingScanner.mix64(0x4145325F504C523AL ^ (ae2PlayerId & 0xFFFFFFFFL));
        return mixed == UNOWNED_SECURITY_KEY ? -3L : mixed;
    }

    /**
     * Skyblock multi-team isolation predicate: owned records ({@code bucketSecurityKey != -1L}) are claimable strictly
     * by machines sharing the exact verified {@code securityKey}, whereas unowned/legacy records ({@code -1L}) are
     * strictly bound to their original {@code bucketPosLong} and never drained remotely across the dimension.
     */
    public static boolean canClaimRefund(long bucketPosLong, long bucketSecurityKey,
                                         long claimerPosLong, long claimerSecurityKey) {
        if (bucketSecurityKey != UNOWNED_SECURITY_KEY) {
            return claimerSecurityKey == bucketSecurityKey;
        }
        return bucketPosLong == claimerPosLong;
    }

    public static VirtualSupplyRefundEscrowData load(CompoundTag tag) {
        VirtualSupplyRefundEscrowData data = new VirtualSupplyRefundEscrowData();
        if (tag.contains(TAG_REFUNDS, Tag.TAG_LIST)) {
            ListTag list = tag.getList(TAG_REFUNDS, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                try {
                    CompoundTag entry = list.getCompound(i);
                    long posLong = entry.getLong(TAG_POS);
                    long securityKey = entry.contains(TAG_SECURITY_KEY, Tag.TAG_ANY_NUMERIC) ?
                            entry.getLong(TAG_SECURITY_KEY) : UNOWNED_SECURITY_KEY;
                    CompoundTag keyTag = entry.getCompound(TAG_KEY);
                    long amount = entry.getLong(TAG_AMOUNT);
                    if (!keyTag.isEmpty() && amount > 0L) {
                        data.depositRawRefundInternal(posLong, securityKey, keyTag, amount, false);
                    }
                } catch (RuntimeException ex) {
                    LOGGER.error("Skipped malformed entry {} in {} {}", i, DATA_NAME, TAG_REFUNDS, ex);
                }
            }
        }
        if (tag.contains(TAG_QUARANTINE, Tag.TAG_LIST)) {
            ListTag qList = tag.getList(TAG_QUARANTINE, Tag.TAG_COMPOUND);
            for (int i = 0; i < qList.size(); i++) {
                try {
                    CompoundTag entry = qList.getCompound(i);
                    long posLong = entry.getLong(TAG_POS);
                    long securityKey = entry.contains(TAG_SECURITY_KEY, Tag.TAG_ANY_NUMERIC) ?
                            entry.getLong(TAG_SECURITY_KEY) : UNOWNED_SECURITY_KEY;
                    boolean legacySlot = entry.getBoolean(TAG_LEGACY_SLOT);
                    CompoundTag payload = entry.getCompound(TAG_DATA);
                    if (!payload.isEmpty()) {
                        data.depositQuarantineTagInternal(posLong, securityKey, legacySlot, payload, false);
                    }
                } catch (RuntimeException ex) {
                    LOGGER.error("Skipped malformed entry {} in {} {}", i, DATA_NAME, TAG_QUARANTINE, ex);
                }
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        if (!refunds.isEmpty()) {
            ListTag list = new ListTag();
            for (RefundBucket bucket : refunds.values()) {
                if (bucket.amount <= 0L) continue;
                CompoundTag entry = new CompoundTag();
                entry.putLong(TAG_POS, bucket.posLong);
                if (bucket.securityKey != UNOWNED_SECURITY_KEY) {
                    entry.putLong(TAG_SECURITY_KEY, bucket.securityKey);
                }
                entry.put(TAG_KEY, bucket.keyTag.copy());
                entry.putLong(TAG_AMOUNT, bucket.amount);
                list.add(entry);
            }
            if (!list.isEmpty()) {
                tag.put(TAG_REFUNDS, list);
            }
        }
        if (!quarantineRecords.isEmpty()) {
            ListTag qList = new ListTag();
            for (QuarantineRecord record : quarantineRecords) {
                CompoundTag entry = new CompoundTag();
                entry.putLong(TAG_POS, record.posLong());
                if (record.securityKey() != UNOWNED_SECURITY_KEY) {
                    entry.putLong(TAG_SECURITY_KEY, record.securityKey());
                }
                entry.putBoolean(TAG_LEGACY_SLOT, record.legacySlot());
                entry.put(TAG_DATA, record.rawTag().copy());
                qList.add(entry);
            }
            tag.put(TAG_QUARANTINE, qList);
        }
        return tag;
    }

    public boolean isEmpty() {
        return refunds.isEmpty() && quarantineRecords.isEmpty();
    }

    public boolean hasPendingRefunds() {
        return !refunds.isEmpty();
    }

    public int quarantineRecordCount() {
        return quarantineRecords.size();
    }

    /**
     * Escrows an un-flushed real {@link AEKey} refund tagged with {@code securityKey} (stripping {@code > 64 KiB} fluid
     * NBT with a warning if needed so fluid volume is still conserved within bounded world-save memory).
     *
     * @return {@code true} if admitted into persistent escrow
     */
    public boolean depositRefund(BlockPos pos, long securityKey, AEKey key, long amount) {
        if (pos == null || key == null || amount <= 0L || VirtualIngredientRegistry.isVirtualWrapperKey(key)) {
            return false;
        }
        AEKey safeKey = key;
        if (key instanceof AEFluidKey fluidKey) {
            if (fluidKey.getFluid() == Fluids.EMPTY) {
                return false;
            }
            CompoundTag fluidTag = fluidKey.getTag();
            if (fluidTag != null && fluidTag.sizeInBytes() > VirtualIngredientRegistry.MAX_ENTRY_NBT_BYTES) {
                GTLCore.LOGGER.warn(
                        "Stripped oversized fluid NBT ({} B) while escrowing {} mB of '{}' at {} to keep world save bounded",
                        fluidTag.sizeInBytes(), amount, fluidKey.getId(), pos);
                safeKey = AEFluidKey.of(fluidKey.getFluid());
            }
        }
        CompoundTag serialized = safeKey.toTagGeneric();
        return depositRawRefund(pos.asLong(), securityKey, serialized, amount);
    }

    /** Position-bound raw {@link CompoundTag} refund deposit ({@code securityKey = -1L}) for standalone tests. */
    public boolean depositRawRefund(long posLong, CompoundTag keyTag, long amount) {
        return depositRawRefund(posLong, UNOWNED_SECURITY_KEY, keyTag, amount);
    }

    /** Owner/security-isolated raw {@link CompoundTag} refund deposit. */
    public boolean depositRawRefund(long posLong, long securityKey, CompoundTag keyTag, long amount) {
        return depositRawRefundInternal(posLong, securityKey, keyTag, amount, true);
    }

    private boolean depositRawRefundInternal(long posLong, long securityKey, CompoundTag keyTag, long amount,
                                             boolean markDirty) {
        if (keyTag == null || keyTag.isEmpty() || amount <= 0L) {
            return false;
        }
        CompoundTag copy = keyTag.copy();
        RefundKey mapKey = new RefundKey(posLong, securityKey, copy);
        RefundBucket existing = refunds.get(mapKey);
        if (existing != null) {
            existing.amount = existing.amount > Long.MAX_VALUE - amount ? Long.MAX_VALUE : existing.amount + amount;
            if (markDirty) {
                setDirty();
            }
            return true;
        }
        int entryBytes = copy.sizeInBytes() + 56;
        if (refunds.size() >= MAX_ESCROW_REFUND_RECORDS ||
                entryBytes > MAX_SINGLE_RECORD_NBT_BYTES ||
                totalNbtBytes + entryBytes > MAX_TOTAL_ESCROW_NBT_BYTES) {
            LOGGER.warn("Escrow capacity reached ({} records, {} B); rejected new refund key ({} B, amount={}) at {}",
                    refunds.size(), totalNbtBytes, entryBytes, amount, BlockPos.of(posLong));
            return false;
        }
        refunds.put(mapKey, new RefundBucket(posLong, securityKey, copy, amount, entryBytes));
        totalNbtBytes += entryBytes;
        if (markDirty) {
            setDirty();
        }
        return true;
    }

    public boolean depositQuarantineTag(long posLong, long securityKey, boolean legacySlot, CompoundTag rawTag) {
        return depositQuarantineTagInternal(posLong, securityKey, legacySlot, rawTag, true);
    }

    private boolean depositQuarantineTagInternal(long posLong, long securityKey, boolean legacySlot,
                                                 CompoundTag rawTag, boolean markDirty) {
        if (rawTag == null || rawTag.isEmpty()) {
            return false;
        }
        int entryBytes = rawTag.sizeInBytes() + 40;
        if (quarantineRecords.size() >= MAX_ESCROW_QUARANTINE_RECORDS ||
                entryBytes > MAX_SINGLE_RECORD_NBT_BYTES ||
                totalNbtBytes + entryBytes > MAX_TOTAL_ESCROW_NBT_BYTES) {
            LOGGER.warn("Escrow quarantine cap reached ({} records, {} B); rejected tag ({} B) at {}",
                    quarantineRecords.size(), totalNbtBytes, entryBytes, BlockPos.of(posLong));
            return false;
        }
        quarantineRecords.add(new QuarantineRecord(posLong, securityKey, legacySlot, rawTag.copy(), entryBytes));
        totalNbtBytes += entryBytes;
        if (markDirty) {
            setDirty();
        }
        return true;
    }

    /** Returns the total escrowed refund amount currently stored at {@code posLong} for {@code keyTag}. */
    public long getRawRefundAmount(long posLong, CompoundTag keyTag) {
        if (keyTag == null) return 0L;
        long total = 0L;
        for (RefundBucket bucket : refunds.values()) {
            if (bucket.posLong == posLong && bucket.amount > 0L && bucket.keyTag.equals(keyTag)) {
                total = total > Long.MAX_VALUE - bucket.amount ? Long.MAX_VALUE : total + bucket.amount;
            }
        }
        return total;
    }

    /**
     * Drains up to {@code maxRecords} escrowed refund buckets matching optional {@code filterPosLong} using
     * {@code consumer} (which returns how much of {@code amount} was accepted, {@code 0..amount}).
     */
    public long drainRawRefunds(@Nullable Long filterPosLong, int maxRecords,
                                ToLongBiFunction<CompoundTag, Long> consumer) {
        return drainMatchingBuckets(
                bucket -> filterPosLong == null || bucket.posLong == filterPosLong,
                maxRecords,
                consumer);
    }

    /**
     * Drains up to {@code maxRecords} escrowed refund buckets claimable by an online supplier at
     * {@code claimerPosLong} with verified identity {@code claimerSecurityKey} under
     * {@link #canClaimRefund(long, long, long, long)}.
     */
    public long drainClaimableRawRefunds(long claimerPosLong, long claimerSecurityKey, int maxRecords,
                                         ToLongBiFunction<CompoundTag, Long> consumer) {
        return drainMatchingBuckets(
                bucket -> canClaimRefund(bucket.posLong, bucket.securityKey, claimerPosLong, claimerSecurityKey),
                maxRecords,
                consumer);
    }

    /**
     * Reclaims up to {@code maxRecords} escrowed refund buckets stored specifically at {@code posLong} that are
     * claimable by {@code claimerSecurityKey}.
     */
    public long reclaimPositionRawRefunds(long posLong, long claimerSecurityKey, int maxRecords,
                                          ToLongBiFunction<CompoundTag, Long> consumer) {
        return drainMatchingBuckets(
                bucket -> bucket.posLong == posLong &&
                        canClaimRefund(bucket.posLong, bucket.securityKey, posLong, claimerSecurityKey),
                maxRecords,
                consumer);
    }

    private long drainMatchingBuckets(Predicate<RefundBucket> filter, int maxRecords,
                                      ToLongBiFunction<CompoundTag, Long> consumer) {
        Objects.requireNonNull(filter);
        Objects.requireNonNull(consumer);
        if (refunds.isEmpty() || maxRecords <= 0) {
            return 0L;
        }
        long totalAccepted = 0L;
        int processed = 0;
        boolean changed = false;
        Iterator<Map.Entry<RefundKey, RefundBucket>> it = refunds.entrySet().iterator();
        while (it.hasNext() && processed < maxRecords) {
            RefundBucket bucket = it.next().getValue();
            if (!filter.test(bucket)) {
                continue;
            }
            if (bucket.amount <= 0L) {
                totalNbtBytes = Math.max(0L, totalNbtBytes - bucket.nbtBytes);
                it.remove();
                changed = true;
                continue;
            }
            processed++;
            long accepted = Math.max(0L, Math.min(bucket.amount, consumer.applyAsLong(bucket.keyTag, bucket.amount)));
            if (accepted > 0L) {
                totalAccepted += accepted;
                bucket.amount -= accepted;
                changed = true;
                if (bucket.amount <= 0L) {
                    totalNbtBytes = Math.max(0L, totalNbtBytes - bucket.nbtBytes);
                    it.remove();
                }
            }
        }
        if (changed) {
            setDirty();
        }
        return totalAccepted;
    }

    /**
     * Flushes up to {@code maxRecords} escrowed refunds claimable by {@code (claimerPosLong, claimerSecurityKey)}
     * directly into that supplier's online {@link MEStorage}.
     */
    public long flushToOnlineStorage(MEStorage storage, IActionSource source,
                                     long claimerPosLong, long claimerSecurityKey, int maxRecords) {
        if (storage == null || refunds.isEmpty() || maxRecords <= 0) {
            return 0L;
        }
        return drainClaimableRawRefunds(claimerPosLong, claimerSecurityKey, maxRecords, (keyTag, amount) -> {
            AEKey key = AEKey.fromTagGeneric(keyTag);
            if (key == null || VirtualIngredientRegistry.isVirtualWrapperKey(key)) {
                return 0L;
            }
            return storage.insert(key, amount, Actionable.MODULATE, source);
        });
    }

    /**
     * Reclaims position-local quarantine records when a {@code VirtualIngredientSupplyMachine} is placed back at
     * {@code posLong} and has free quarantine capacity. Records tagged with a {@code securityKey} are claimable only
     * by machines sharing that exact verified key; legacy/unowned records are strictly position-bound like refunds.
     */
    public List<QuarantineRecord> claimQuarantineForPosition(long posLong, long claimerSecurityKey, int maxRecords) {
        if (quarantineRecords.isEmpty() || maxRecords <= 0) {
            return List.of();
        }
        List<QuarantineRecord> claimed = new ArrayList<>();
        Iterator<QuarantineRecord> it = quarantineRecords.iterator();
        while (it.hasNext() && claimed.size() < maxRecords) {
            QuarantineRecord record = it.next();
            if (record.posLong() == posLong &&
                    canClaimRefund(record.posLong(), record.securityKey(), posLong, claimerSecurityKey)) {
                claimed.add(record);
                totalNbtBytes = Math.max(0L, totalNbtBytes - record.nbtBytes());
                it.remove();
            }
        }
        if (!claimed.isEmpty()) {
            setDirty();
        }
        return claimed;
    }
}
