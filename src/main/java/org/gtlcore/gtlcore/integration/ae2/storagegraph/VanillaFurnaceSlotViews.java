package org.gtlcore.gtlcore.integration.ae2.storagegraph;

import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.wrapper.InvWrapper;
import net.minecraftforge.items.wrapper.SidedInvWrapper;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.MEStorage;
import appeng.me.storage.ExternalStorageFacade;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiPredicate;

/** Reference adapter for Forge 1.20.1 vanilla furnace families. No arbitrary handler inference. */
public final class VanillaFurnaceSlotViews {

    private VanillaFurnaceSlotViews() {}

    /** Implement on ExternalStorageFacadeMixin using its live extractableOnly field. */
    public interface FacadeVisibility {

        boolean gtlcore$isExtractableOnly();
    }

    private static final WeakIdentityMap<MEStorage, View> VIEWS = new WeakIdentityMap<>();

    // These field names are from Forge, not mapped Minecraft fields. Alternatively use a Forge accessor mixin.
    private record SidedFields(Field inv, Field side) {

        static SidedFields resolve() {
            try {
                Field inv = SidedInvWrapper.class.getDeclaredField("inv");
                Field side = SidedInvWrapper.class.getDeclaredField("side");
                if (!inv.trySetAccessible() || !side.trySetAccessible()) return null;
                return new SidedFields(inv, side);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                return null;
            }
        }
    }

    private static final SidedFields SIDED = SidedFields.resolve();

    /** Call before the existing whole-container identity registration in of(IItemHandler). */
    public static boolean tryRegister(IItemHandler handler, ExternalStorageFacade facade) {
        if (handler == null || facade == null || !(facade instanceof FacadeVisibility) || facade.getKeyType() != AEKeyType.items()) return false;
        Container owner;
        Direction side = null;
        try {
            if (handler.getClass() == SidedInvWrapper.class && SIDED != null) {
                owner = (WorldlyContainer) SIDED.inv().get(handler);
                side = (Direction) SIDED.side().get(handler);
                if (side == null) return false;
            } else if (handler.getClass() == InvWrapper.class) {
                owner = ((InvWrapper) handler).getInv();
            } else {
                return false;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return false;
        }
        if (owner == null || !supported(owner.getClass())) return false;
        if (!(owner instanceof WorldlyContainer worldly) || !(owner instanceof BlockEntity blockEntity)) return false;
        if (blockEntity.isRemoved() || worldly.getContainerSize() != expectedSlots(worldly)) return false;
        int[] slots = mapping(worldly, side);
        if (!validMapping(slots, handler.getSlots(), worldly.getContainerSize())) return false;
        // Same interner/domain as the existing full InvWrapper path; no position hash or face in identity.
        long domain = ExternalIdentityKeyRegistry.internPair(worldly, AEKeyType.items(), AEKeyType.items());
        if (domain == 0) return false;
        VIEWS.put(facade, new View(worldly, blockEntity, handler, side, slots, domain));
        ExternalInventoryIdentity.put(facade, domain);
        return true;
    }

    private static boolean supported(Class<?> type) {
        return type == FurnaceBlockEntity.class || type == BlastFurnaceBlockEntity.class || type == SmokerBlockEntity.class || type == BrewingStandBlockEntity.class;
    }

    private static int expectedSlots(WorldlyContainer owner) {
        return owner instanceof BrewingStandBlockEntity ? 5 : 3;
    }

    private static int[] mapping(WorldlyContainer owner, Direction side) {
        if (side != null) return owner.getSlotsForFace(side).clone();
        int[] result = new int[owner.getContainerSize()];
        for (int i = 0; i < result.length; i++) result[i] = i;
        return result;
    }

    private static boolean validMapping(int[] slots, int localCount, int physicalCount) {
        if (slots.length != localCount) return false;
        boolean[] seen = new boolean[physicalCount];
        for (int slot : slots) {
            if (slot < 0 || slot >= physicalCount || seen[slot]) return false;
            seen[slot] = true;
        }
        return true;
    }

    public static View viewOf(MEStorage facade) {
        return VIEWS.get(facade);
    }

    public static void clear() {
        VIEWS.clear();
    }

    /** Null means the slot-aware read cannot be proven. Do not publish partial results. */
    public static Map<SourceId, Map<AEKey, Long>> prepare(StorageGraphSnapshot snapshot,
                                                          BiPredicate<SourceRoute, AEKey> visible) {
        if (VIEWS.size() == 0) return Map.of();
        Map<SourceId, Map<AEKey, Long>> result = new HashMap<>();
        for (Source source : snapshot.sources()) {
            boolean slotted = viewOf(source.physical()) != null;
            for (MEStorage leaf : source.views()) slotted |= viewOf(leaf) != null;
            for (SourceRoute route : source.routes()) slotted |= viewOf(leaf(source, route)) != null;
            if (!slotted) continue;
            if (source.kind() != SourceKind.FINITE || source.routes().isEmpty()) return null;
            long domain = 0;
            for (MEStorage storage : source.views()) {
                View view = viewOf(storage);
                if (view == null || !view.valid()) return null;
                if (domain != 0 && domain != view.domain) return null;
                domain = view.domain;
            }
            PhysicalItemSlotAccounting.Union<AEKey> union = new PhysicalItemSlotAccounting.Union<>();
            for (SourceRoute route : source.routes()) {
                MEStorage storage = leaf(source, route);
                View view = viewOf(storage);
                if (view == null || !view.valid() || !(storage instanceof FacadeVisibility visibility)) return null;
                if (domain != 0 && domain != view.domain) return null;
                domain = view.domain;
                if (!view.observe(union, route, visibility.gtlcore$isExtractableOnly(), visible)) return null;
            }
            result.put(source.id(), union.amounts());
        }
        return result;
    }

    private static MEStorage leaf(Source source, SourceRoute route) {
        return route.leafView() == null ? source.physical() : route.leafView();
    }

    public static final class View {

        private final WorldlyContainer owner;
        private final BlockEntity blockEntity;
        private final IItemHandler handler;
        private final Direction side;
        private final int[] physicalSlots;
        private final long domain;

        private View(WorldlyContainer owner, BlockEntity blockEntity, IItemHandler handler, Direction side, int[] slots, long domain) {
            this.owner = owner;
            this.blockEntity = blockEntity;
            this.handler = handler;
            this.side = side;
            this.physicalSlots = slots;
            this.domain = domain;
        }

        private boolean valid() {
            return !blockEntity.isRemoved() && owner.getContainerSize() == expectedSlots(owner) && handler.getSlots() == physicalSlots.length && Arrays.equals(physicalSlots, mapping(owner, side));
        }

        private PhysicalItemSlotAccounting.SlotId slotId(int local) {
            return new PhysicalItemSlotAccounting.SlotId(domain, physicalSlots[local]);
        }

        /** Match AE2 ItemHandlerFacade display policy; do not use the operation ledger for read probes. */
        private boolean observe(PhysicalItemSlotAccounting.Union<AEKey> union, SourceRoute route,
                                boolean extractableOnly, BiPredicate<SourceRoute, AEKey> visible) {
            for (int i = 0; i < physicalSlots.length; i++) {
                ItemStack stack = handler.getStackInSlot(i);
                if (stack.isEmpty()) continue;
                AEItemKey key = AEItemKey.of(stack);
                int count = stack.getCount();
                if (key == null || count <= 0 || !visible.test(route, key)) continue;
                if (extractableOnly && handler.extractItem(i, 1, true).isEmpty() && handler.extractItem(i, count, true).isEmpty()) continue;
                if (!union.observe(slotId(i), key, count)) return false;
            }
            return true;
        }

        /** SIMULATE only, after outer AE2 bus/access checks. Native Forge simulation is the permission oracle. */
        public long simulate(PhysicalItemSlotAccounting.Ledger<AEItemKey> ledger, AEKey what, long amount, boolean insert) {
            if (!(what instanceof AEItemKey key) || amount <= 0 || !valid()) return 0L;
            int remaining = (int) Math.min(Integer.MAX_VALUE, amount);
            int requested = remaining;
            for (int local = 0; local < physicalSlots.length && remaining > 0; local++) {
                final int slot = local;
                if (!insert && !key.matches(handler.getStackInSlot(slot))) continue;
                final int request = remaining;
                int got = ledger.apply(slotId(slot), key, request, insert, probe -> {
                    if (insert) {
                        // Furnace.canPlaceItem rejects a second empty bucket if the fuel slot
                        // already contains one. Native simulation sees the physical slot, not
                        // our earlier virtual insertion. This also covers mixed full/sided views.
                        if (owner instanceof AbstractFurnaceBlockEntity && physicalSlots[slot] == 1 && probe > request && key.toStack(1).is(Items.BUCKET)) return 0;
                        ItemStack leftover = handler.insertItem(slot, key.toStack(probe), true);
                        if (!leftover.isEmpty() && !key.matches(leftover)) return -1;
                        return probe - leftover.getCount();
                    }
                    ItemStack taken = handler.extractItem(slot, probe, true);
                    if (!taken.isEmpty() && !key.matches(taken)) return -1;
                    return taken.getCount();
                });
                remaining -= got;
            }
            return requested - remaining;
        }
    }
}
