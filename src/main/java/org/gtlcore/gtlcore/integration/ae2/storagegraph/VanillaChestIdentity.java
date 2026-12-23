package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraftforge.items.wrapper.InvWrapper;

import appeng.api.stacks.AEKeyType;
import appeng.api.storage.MEStorage;
import appeng.me.storage.ExternalStorageFacade;

import java.lang.ref.WeakReference;

/**
 * Identifies a vanilla chest view by its current block position(s), not by the mutable BlockEntity instances.
 * Replacing one half of a double chest must not split the intact half into a second graph source.
 */
public final class VanillaChestIdentity {

    private record Location(WeakReference<ServerLevel> level, BlockPos target, AEKeyType keyType) {}

    private record Site(long levelId, long first, long second, AEKeyType keyType) {}

    private static final WeakIdentityMap<MEStorage, Location> LOCATIONS = new WeakIdentityMap<>();

    private VanillaChestIdentity() {}

    public static void register(ServerLevel level, BlockPos target, Object handler, ExternalStorageFacade facade) {
        if (level == null || target == null || handler == null || facade == null ||
                handler.getClass() != InvWrapper.class) {
            return;
        }
        BlockPos position = target.immutable();
        if (!isChest(level.getBlockState(position))) {
            return;
        }
        LOCATIONS.put(facade, new Location(new WeakReference<>(level), position, facade.getKeyType()));
        long id = resolve(level, position, facade.getKeyType());
        if (id != 0L) {
            ExternalInventoryIdentity.put(facade, id);
        }
    }

    /**
     * Re-resolves the chest on every graph collection so a facade kept across a block replacement cannot keep a stale
     * id.
     */
    public static long currentIdentity(MEStorage storage) {
        Location location = LOCATIONS.get(storage);
        if (location == null) {
            return 0L;
        }
        ServerLevel level = location.level().get();
        if (level == null) {
            return 0L;
        }
        return resolve(level, location.target(), location.keyType());
    }

    public static void clear() {
        LOCATIONS.clear();
    }

    private static long resolve(ServerLevel level, BlockPos target, AEKeyType keyType) {
        if (keyType == null || !level.hasChunkAt(target)) {
            return 0L;
        }
        BlockState state = level.getBlockState(target);
        if (!isChest(state)) {
            return 0L;
        }
        ChestType type = state.getValue(ChestBlock.TYPE);
        if (type == ChestType.SINGLE) {
            if (!(level.getBlockEntity(target) instanceof ChestBlockEntity chest) || chest.isRemoved()) {
                return 0L;
            }
            return siteId(level, target.asLong(), target.asLong(), keyType, chest);
        }
        BlockPos partner = target.relative(ChestBlock.getConnectedDirection(state));
        if (!level.hasChunkAt(partner)) {
            return 0L;
        }
        var self = level.getBlockEntity(target);
        var other = level.getBlockEntity(partner);
        if (!(self instanceof ChestBlockEntity selfChest) || selfChest.isRemoved() ||
                !(other instanceof ChestBlockEntity otherChest) || otherChest.isRemoved()) {
            return 0L;
        }
        BlockState partnerState = level.getBlockState(partner);
        if (!isChest(partnerState) || partnerState.getValue(ChestBlock.TYPE) == ChestType.SINGLE ||
                !partnerState.is(state.getBlock())) {
            return 0L;
        }
        long first = target.asLong();
        long second = partner.asLong();
        return siteId(level, Math.min(first, second), Math.max(first, second), keyType, selfChest);
    }

    private static long siteId(ServerLevel level, long first, long second, AEKeyType keyType, Object owner) {
        long levelId = ExternalIdentityKeyRegistry.intern(level);
        if (levelId == 0L) {
            return 0L;
        }
        return ExternalIdentityKeyRegistry.internValue(owner, new Site(levelId, first, second, keyType));
    }

    private static boolean isChest(BlockState state) {
        return state.is(Blocks.CHEST) || state.is(Blocks.TRAPPED_CHEST);
    }
}
