package org.gtlcore.gtlcore.integration.kjs.events;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import static org.gtlcore.gtlcore.integration.kjs.events.C2Events.*;

final class C2Travel {

    private static final String FLAT = "kubejs:flat";
    private static final String VOID = "kubejs:void";
    private static final String ANCIENT = "kubejs:ancient_world";
    private static final String NETHER = "minecraft:the_nether";

    private C2Travel() {}

    static void obsidian(ServerPlayer player, BlockPos pos, boolean crying) {
        if (!emptyHands(player)) return;
        String target = crying ? FLAT : VOID;
        String adjacent = crying ? VOID : FLAT;
        String suffix = crying ? "_f" : "_v";
        CompoundTag tag = data(player);
        String here = dimension(player);
        if (here.equals(target)) {
            String back = tag.getString("dim" + suffix);
            double scale = adjacent.equals(back) ? 1 : 10;
            teleport(player, back, pos.getX() / scale, tag.getDouble("y" + suffix), pos.getZ() / scale);
        } else {
            int scale = adjacent.equals(here) ? 1 : 10;
            tag.putDouble("y" + suffix, player.getY() + 1);
            tag.putString("dim" + suffix, here);
            platform(player, target, new BlockPos(pos.getX() * scale, 63, pos.getZ() * scale),
                    crying ? Blocks.CRYING_OBSIDIAN : Blocks.OBSIDIAN);
        }
    }

    static void reactor(ServerPlayer player, BlockPos pos) {
        boolean netherData = holds(player, "kubejs:nether_data");
        if (!emptyHands(player) && !netherData) return;
        var level = player.serverLevel();
        String here = dimension(player);
        CompoundTag tag = data(player);
        if (here.equals(ANCIENT) || here.equals(NETHER)) {
            String key = here.equals(ANCIENT) ? "aw" : "ne";
            teleport(player, tag.getString("dim_" + key), tag.getDouble("pos_" + key + "_x"),
                    tag.getDouble("pos_" + key + "_y"), tag.getDouble("pos_" + key + "_z"));
            return;
        }
        String key;
        if (matches(level, pos, BuiltInRegistries.BLOCK.get(new ResourceLocation("gtceu", "steel_block")), Blocks.DIAMOND_BLOCK)) {
            key = "aw";
        } else if (matches(level, pos, Blocks.GOLD_BLOCK, Blocks.EMERALD_BLOCK)) {
            if (!netherData) {
                message(player, "kubejs.message.c2.reactor.data_required");
                return;
            }
            key = "ne";
        } else {
            message(player, "kubejs.message.c2.reactor.invalid_structure");
            return;
        }
        tag.putString("dim_" + key, here);
        tag.putDouble("pos_" + key + "_x", player.getX());
        tag.putDouble("pos_" + key + "_y", player.getY());
        tag.putDouble("pos_" + key + "_z", player.getZ());
        platform(player, key.equals("aw") ? ANCIENT : NETHER, new BlockPos(0, 127, 0), level.getBlockState(pos).getBlock());
    }

    private static boolean matches(Level level, BlockPos pos, Block edge, Block corner) {
        if (edge == Blocks.AIR) return false;
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (x == 0 && z == 0) continue;
                if (!level.getBlockState(pos.offset(x, 0, z)).is(x == 0 || z == 0 ? edge : corner)) return false;
            }
        }
        return true;
    }

    static void changeSlot(ServerPlayer player) {
        if (!is(player.getMainHandItem(), PEARL)) return;
        CompoundTag tag = data(player);
        int slot = Math.floorMod(tag.getInt("pearl") + (player.isSteppingCarefully() ? -1 : 1), 11);
        tag.putInt("pearl", slot);
        message(player, "kubejs.message.c2.pearl.slot", slot);
    }

    static void pearl(ServerPlayer player) {
        CompoundTag tag = data(player);
        int slot = tag.getInt("pearl");
        if (player.isSteppingCarefully()) {
            tag.putDouble("posx" + slot, player.getX());
            tag.putDouble("posy" + slot, player.getY());
            tag.putDouble("posz" + slot, player.getZ());
            tag.putString("dim_b" + slot, dimension(player));
            player.playNotifySound(SoundEvents.ENDERMAN_AMBIENT, SoundSource.AMBIENT, 1, 1);
            message(player, "kubejs.message.c2.pearl.saved");
        } else if (teleport(player, tag.getString("dim_b" + slot), tag.getDouble("posx" + slot),
                tag.getDouble("posy" + slot), tag.getDouble("posz" + slot))) {
                    player.playNotifySound(SoundEvents.ENDERMAN_TELEPORT, SoundSource.AMBIENT, 1, 1);
                }
    }

    private static boolean emptyHands(ServerPlayer player) {
        return player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty();
    }

    private static String dimension(ServerPlayer player) {
        return player.level().dimension().location().toString();
    }

    private static void platform(ServerPlayer player, String dimension, BlockPos floor, Block block) {
        if (teleport(player, dimension, floor.getX(), floor.getY() + 1, floor.getZ())) {
            player.level().setBlockAndUpdate(floor, block.defaultBlockState());
        }
    }

    private static boolean teleport(ServerPlayer player, String dimension, double x, double y, double z) {
        ResourceLocation id = ResourceLocation.tryParse(dimension);
        if (id == null || dimension.isEmpty() || !Level.isInSpawnableBounds(BlockPos.containing(x, y, z))) return false;
        ServerLevel target = player.serverLevel().getServer().getLevel(ResourceKey.create(Registries.DIMENSION, id));
        if (target == null) return false;
        // Match the old /tp coordinate parser, which centers integral horizontal coordinates.
        if (x == Math.rint(x)) x += 0.5;
        if (z == Math.rint(z)) z += 0.5;
        player.teleportTo(target, x, y, z, player.getYRot(), player.getXRot());
        return player.level() == target;
    }
}
