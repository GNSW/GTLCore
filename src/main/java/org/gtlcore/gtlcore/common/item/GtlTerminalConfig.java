package org.gtlcore.gtlcore.common.item;

import org.gtlcore.gtlcore.common.block.BlockMap;

import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** The bound terminal is virtual, so keep its settings with the player across saves and respawns. */
public final class GtlTerminalConfig {

    private static final String KEY = "gtlcore:terminal";
    private static final String AE_NETWORKS = "SavedAeNetworks";
    private static final int MAX_AE_NETWORKS = 32;
    public static final int MAX_AE_NAME = 48;
    private final CompoundTag tag;

    private GtlTerminalConfig(CompoundTag tag) {
        this.tag = tag;
        if (!tag.contains("Shortcuts", Tag.TAG_COMPOUND)) {
            // Legacy configs defaulted to slot zero. An explicit -1 means the user cleared Build.
            int slot = tag.getInt("BuildSlot");
            CompoundTag shortcuts = child(tag, "Shortcuts");
            if (validSlot(slot)) shortcuts.putString(Integer.toString(slot), TerminalShortcuts.BUILD);
            tag.remove("BuildSlot");
        }
        if (!tag.contains("NoHatchMode")) tag.putBoolean("NoHatchMode", true);
        if (!tag.contains("BuildEnabled")) tag.putBoolean("BuildEnabled", true);
        if (!tag.contains("AeEnabled")) tag.putBoolean("AeEnabled", tag.getBoolean("AEMode") && boundAE() != null);
        if (!tag.contains("ShareAeEnabled")) tag.putBoolean("ShareAeEnabled", false);
    }

    private static CompoundTag child(CompoundTag parent, String key) {
        if (!parent.contains(key, Tag.TAG_COMPOUND)) parent.put(key, new CompoundTag());
        return parent.getCompound(key);
    }

    public static GtlTerminalConfig get(Player player) {
        var persisted = child(player.getPersistentData(), Player.PERSISTED_NBT_TAG);
        return new GtlTerminalConfig(child(persisted, KEY));
    }

    public static void receive(Player player, CompoundTag state) {
        if (player.level().isClientSide) child(player.getPersistentData(), Player.PERSISTED_NBT_TAG).put(KEY, state);
    }

    public CompoundTag snapshot() {
        return tag.copy();
    }

    CompoundTag buildSettings() {
        return tag;
    }

    private static boolean validSlot(int slot) {
        return slot >= 0 && slot < TerminalShortcuts.SLOTS;
    }

    public int selected() {
        int slot = tag.getInt("Selected");
        return slot == TerminalShortcuts.NONE || validSlot(slot) ? slot : 0;
    }

    public String shortcut(int slot) {
        if (!validSlot(slot)) return "";
        String id = tag.getCompound("Shortcuts").getString(Integer.toString(slot));
        return TerminalShortcuts.registered(id) ? id : "";
    }

    public int slotOf(String id) {
        for (int i = 0; i < TerminalShortcuts.SLOTS; ++i) {
            if (id.equals(shortcut(i))) return i;
        }
        return -1;
    }

    public boolean assignShortcut(int slot, String id) {
        if (!validSlot(slot) || (!id.isEmpty() && !TerminalShortcuts.registered(id))) return false;
        var slots = tag.getCompound("Shortcuts");
        if (id.isEmpty()) {
            slots.remove(Integer.toString(slot));
            if (slot == selected()) tag.putBoolean("BuildEnabled", false);
        } else {
            int old = slotOf(id);
            if (old >= 0) slots.remove(Integer.toString(old));
            slots.putString(Integer.toString(slot), id);
            select(slot);
        }
        return true;
    }

    private void select(int slot) {
        tag.putInt("Selected", slot);
        tag.putBoolean("BuildEnabled", TerminalShortcuts.BUILD.equals(shortcut(slot)));
    }

    public boolean buildActive() {
        return tag.getBoolean("BuildEnabled") && TerminalShortcuts.BUILD.equals(shortcut(selected()));
    }

    public int repeatCount() {
        return tag.getInt("RepeatCount");
    }

    public boolean noHatch() {
        return tag.getBoolean("NoHatchMode");
    }

    public boolean replace() {
        return tag.getBoolean("ReplaceMode");
    }

    public boolean flipped() {
        return tag.getBoolean("IsFlipped");
    }

    public boolean ae() {
        return aeEnabled() && boundAE() != null;
    }

    public boolean aeEnabled() {
        return tag.getBoolean("AeEnabled");
    }

    public boolean shareAeEnabled() {
        return tag.getBoolean("ShareAeEnabled");
    }

    @Nullable
    public GlobalPos sharedAePoint() {
        if (!tag.contains("SharedAePoint", Tag.TAG_COMPOUND)) return null;
        return GlobalPos.CODEC.parse(NbtOps.INSTANCE, tag.get("SharedAePoint")).result().orElse(null);
    }

    public boolean sharingAe() {
        return shareAeEnabled() && aeEnabled() && sharedAePoint() != null;
    }

    public void setSharedAePoint(@Nullable GlobalPos point) {
        if (point == null) {
            tag.remove("SharedAePoint");
            tag.putBoolean("ShareAeEnabled", false);
        } else {
            tag.put("SharedAePoint", GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, point).result().orElseThrow());
        }
    }

    public boolean dismantle() {
        return tag.getBoolean("DismantleMode");
    }

    @Nullable
    public GlobalPos boundAE() {
        return TerminalBuildBehavior.getBoundAE(tag);
    }

    public int tier(String type) {
        Block selected = TerminalBuildBehavior.getSelectedTierBlock(tag, type);
        if (selected == null) return -1;
        Block[] blocks = BlockMap.tierBlockMap.get(type).get();
        for (int i = 0; i < blocks.length; i++) {
            if (blocks[i] == selected) return i;
        }
        return -1;
    }

    public void setAeNode(@Nullable GlobalPos position) {
        if (position == null) {
            setSharedAePoint(null);
            tag.remove("BoundAE");
            tag.putBoolean("AEMode", false);
            return;
        }
        if (!position.equals(boundAE())) tag.remove("SharedAePoint");
        CompoundTag node = new CompoundTag();
        node.putInt("X", position.pos().getX());
        node.putInt("Y", position.pos().getY());
        node.putInt("Z", position.pos().getZ());
        node.putString("dim", position.dimension().location().toString());
        tag.put("BoundAE", node);
        tag.putBoolean("AeEnabled", true);
        tag.putBoolean("AEMode", true);
        rememberAe(position);
    }

    public List<GlobalPos> savedAeNetworks() {
        var result = new ArrayList<GlobalPos>();
        for (Tag entry : tag.getList(AE_NETWORKS, Tag.TAG_COMPOUND)) {
            GlobalPos.CODEC.parse(NbtOps.INSTANCE, ((CompoundTag) entry).getCompound("Position"))
                    .result().ifPresent(result::add);
        }
        GlobalPos bound = boundAE();
        if (bound != null && !result.contains(bound)) result.add(0, bound);
        return result;
    }

    public String aeName(GlobalPos pos) {
        for (Tag entry : tag.getList(AE_NETWORKS, Tag.TAG_COMPOUND)) {
            var network = (CompoundTag) entry;
            if (sameAeNetwork(network, pos)) return network.getString("Name");
        }
        return "";
    }

    public Component aeDisplayName(GlobalPos pos) {
        String note = aeName(pos);
        return note.isBlank() ? Component.translatable("gtlcore.terminal.ae.network_at", pos.pos().toShortString()) : Component.literal(note);
    }

    public void forgetAe(GlobalPos pos) {
        if (pos.equals(boundAE())) setAeNode(null);
        var networks = tag.getList(AE_NETWORKS, Tag.TAG_COMPOUND);
        for (int i = networks.size() - 1; i >= 0; --i) {
            if (sameAeNetwork(networks.getCompound(i), pos)) networks.remove(i);
        }
    }

    public void renameAe(GlobalPos pos, String name) {
        rememberAe(pos).putString("Name", name.strip().replaceAll("[\\p{Cntrl}§]", ""));
    }

    private CompoundTag rememberAe(GlobalPos pos) {
        ListTag list = tag.getList(AE_NETWORKS, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); ++i) {
            var network = list.getCompound(i);
            if (sameAeNetwork(network, pos)) {
                list.remove(i);
                list.add(0, network);
                return network;
            }
        }
        var network = new CompoundTag();
        network.put("Position", GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, pos).result().orElseThrow());
        list.add(0, network);
        while (list.size() > MAX_AE_NETWORKS) list.remove(list.size() - 1);
        tag.put(AE_NETWORKS, list);
        return network;
    }

    private static boolean sameAeNetwork(CompoundTag network, GlobalPos pos) {
        return network.contains("Position", Tag.TAG_COMPOUND) && GlobalPos.CODEC
                .parse(NbtOps.INSTANCE, network.get("Position")).result().filter(pos::equals).isPresent();
    }

    /** Only bounded settings edits are accepted from clients. AE nodes are validated by the server. */
    public boolean update(String key, int value) {
        switch (key) {
            case "Selected" -> {
                if (value != TerminalShortcuts.NONE && !validSlot(value)) return false;
                select(value);
            }
            case "RepeatCount" -> {
                if (value < 0 || value > 648) return false;
                tag.putInt(key, value);
            }
            case "AeEnabled" -> {
                if (value != 0 && value != 1) return false;
                tag.putBoolean("AeEnabled", value == 1);
                tag.putBoolean("AEMode", value == 1 && boundAE() != null);
            }
            case "BuildEnabled", "NoHatchMode", "ReplaceMode", "IsFlipped", "ShareAeEnabled", "DismantleMode" -> {
                if (value != 0 && value != 1) return false;
                if ("ShareAeEnabled".equals(key) && value == 1 && (!ae() || sharedAePoint() == null)) return false;
                tag.putBoolean(key, value == 1);
            }
            default -> {
                var category = BlockMap.tierBlockMap.get(key);
                if (category == null || value < -1 || value >= category.get().length) return false;
                CompoundTag tiers = child(tag, "TierSelections");
                if (value == -1) tiers.remove(key);
                else tiers.putString(key, BuiltInRegistries.BLOCK.getKey(category.get()[value]).toString());
            }
        }
        return true;
    }
}
