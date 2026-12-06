package org.gtlcore.gtlcore.common.machine.multiblock.part.assembly;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/**
 * 机器过滤 ME 库存输入总成的供料名单。
 * <p>
 * 名单支持不过滤、黑名单和白名单三种模式，不设固定槽位上限。切换模式不会清空条目，空白名单在白名单模式下不供料。
 */
final class AssemblyFilter {

    static final String TAG = "MachineFilterRules";

    private final ArrayList<AEKey> entries = new ArrayList<>();
    private final Set<AEKey> members = new HashSet<>();
    private Mode mode = Mode.OFF;

    AssemblyFilter() {}

    Mode mode() {
        return this.mode;
    }

    void cycleMode() {
        this.mode = this.mode.next();
    }

    int size() {
        return this.entries.size();
    }

    AEKey get(int index) {
        return this.entries.get(index);
    }

    boolean accepts(AEKey key) {
        return switch (this.mode) {
            case OFF -> true;
            case BLACKLIST -> !this.members.contains(key);
            case WHITELIST -> this.members.contains(key);
        };
    }

    boolean add(AEKey key) {
        if ((key instanceof AEItemKey || key instanceof AEFluidKey) && this.members.add(key)) {
            this.entries.add(key);
            return true;
        }
        return false;
    }

    boolean remove(AEKey key) {
        if (!this.members.remove(key)) {
            return false;
        }
        this.entries.remove(key);
        return true;
    }

    CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putByte("Mode", (byte) this.mode.ordinal());
        ListTag keys = new ListTag();
        for (AEKey key : this.entries) {
            keys.add(key.toTagGeneric());
        }
        tag.put("Entries", keys);
        return tag;
    }

    void load(CompoundTag tag) {
        this.mode = Mode.fromId(tag.getByte("Mode"));
        this.entries.clear();
        this.members.clear();
        ListTag keys = tag.getList("Entries", 10);
        for (int i = 0; i < keys.size(); i++) {
            this.add(AEKey.fromTagGeneric(keys.getCompound(i)));
        }
    }

    enum Mode {

        OFF("filter_off"),
        BLACKLIST("filter_blacklist"),
        WHITELIST("filter_whitelist");

        final String label;

        Mode(String label) {
            this.label = "gui.gtlcore.assembly." + label;
        }

        Mode next() {
            return switch (this) {
                case OFF -> BLACKLIST;
                case BLACKLIST -> WHITELIST;
                case WHITELIST -> OFF;
            };
        }

        static Mode fromId(int id) {
            return switch (id) {
                case 1 -> BLACKLIST;
                case 2 -> WHITELIST;
                default -> OFF;
            };
        }
    }
}
