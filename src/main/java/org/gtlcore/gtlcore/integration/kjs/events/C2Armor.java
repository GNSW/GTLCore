package org.gtlcore.gtlcore.integration.kjs.events;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;

import static org.gtlcore.gtlcore.integration.kjs.events.C2Events.*;

enum C2Armor {

    STAR("kubejs:magnetohydrodynamicallyconstrainedstarmatter", .4f),
    FERMIUM("kubejs:fermium", .2f),
    SPACE("kubejs:space_fermium", .2f),
    INFINITY("avaritia:infinity", .3f, "avaritia:infinity_pants", "avaritia:infinity_chestplate"),
    QUARK("gtceu:quarktech", 0),
    ADVANCED_QUARK("gtceu:quarktech", 0, "gtceu:quarktech_leggings", "gtceu:advanced_quarktech_chestplate");

    private static final C2Armor[] SETS = values();
    private final ResourceLocation boots;
    private final ResourceLocation leggings;
    private final ResourceLocation chestplate;
    private final ResourceLocation helmet;
    private final float maxSpeed;

    C2Armor(String prefix, float maxSpeed) {
        this(prefix, maxSpeed, prefix + "_leggings", prefix + "_chestplate");
    }

    C2Armor(String prefix, float maxSpeed, String legs, String chest) {
        boots = new ResourceLocation(prefix + "_boots");
        leggings = new ResourceLocation(legs);
        chestplate = new ResourceLocation(chest);
        helmet = new ResourceLocation(prefix + "_helmet");
        this.maxSpeed = maxSpeed;
    }

    private static ResourceLocation equipped(Player player, EquipmentSlot slot) {
        return BuiltInRegistries.ITEM.getKey(player.getItemBySlot(slot).getItem());
    }

    private static C2Armor worn(Player player) {
        if (player.getItemBySlot(EquipmentSlot.FEET).isEmpty()) return null;
        ResourceLocation feet = equipped(player, EquipmentSlot.FEET);
        for (C2Armor set : SETS) {
            if (set.boots.equals(feet) && set.leggings.equals(equipped(player, EquipmentSlot.LEGS)) &&
                    set.chestplate.equals(equipped(player, EquipmentSlot.CHEST)) && set.helmet.equals(equipped(player, EquipmentSlot.HEAD))) {
                return set;
            }
        }
        return null;
    }

    private static boolean grantsFlight(C2Armor set) {
        return set == STAR || set == FERMIUM || set == SPACE;
    }

    static boolean protects(Player player, String source) {
        var set = worn(player);
        return set == STAR || (source.equals("oxygen") || source.equals("drown")) &&
                (set == SPACE || set == QUARK || set == ADVANCED_QUARK);
    }

    static void tick(ServerPlayer player) {
        if (player.tickCount % 20 != 0) return;
        player.onUpdateAbilities();
        var set = worn(player);
        if (player.level().dimension().location().toString().equals("kubejs:create")) {
            if (set != STAR) {
                player.teleportTo(player.serverLevel().getServer().overworld(), 0.5, 100, 0.5, player.getYRot(), player.getXRot());
                player.kill();
                return;
            }
            player.level().getEntities(player, player.getBoundingBox().inflate(100), other ->
                    !(other instanceof ItemEntity) && other.distanceToSqr(player) <= 10000 &&
                            !other.getName().getString().equals(player.getName().getString())).forEach(entity -> entity.kill());
        }

        var tag = data(player);
        var abilities = player.getAbilities();
        if (grantsFlight(set)) {
            player.addEffect(new MobEffectInstance(MobEffects.SATURATION, 200, 0, false, false));
            if (tag.getBoolean("nv")) {
                player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 300, 0, false, false));
            }
            if (!abilities.mayfly) {
                abilities.mayfly = true;
                tag.putInt("fly", 1);
                tag.putInt("fspeed", 1);
                tag.putBoolean("nv", false);
            }
        } else if (tag.getInt("fly") == 1) {
            abilities.mayfly = false;
            tag.putInt("fly", 0);
            abilities.setFlyingSpeed(.05f);
            tag.putInt("fspeed", 1);
        }
        int charges = tag.getInt("tt");
        if (charges <= 20) tag.putInt("tt", charges + 1);
        if (holds(player, "kubejs:time_twister")) message(player, "可使用次数：" + (charges > 20 ? 20 : charges + 1));
    }

    static void changeSpeed(ServerPlayer player) {
        var set = worn(player);
        if (set == null || set.maxSpeed == 0) return;
        var abilities = player.getAbilities();
        var tag = data(player);
        if (player.isSteppingCarefully()) {
            abilities.setFlyingSpeed(.05f);
            tag.putInt("fspeed", 1);
            message(player, "飞行速度重置");
        } else if (abilities.getFlyingSpeed() < set.maxSpeed) {
            int speed = tag.getInt("fspeed");
            abilities.setFlyingSpeed(.05f * speed);
            tag.putInt("fspeed", speed + 1);
            message(player, "飞行速度x" + speed);
        } else {
            message(player, "达到极限");
            return;
        }
    }

    static void toggleVision(ServerPlayer player) {
        if (!grantsFlight(worn(player))) return;
        var tag = data(player);
        boolean enabled = tag.getBoolean("nv");
        tag.putBoolean("nv", !enabled);
        if (enabled) player.removeEffect(MobEffects.NIGHT_VISION);
        message(player, enabled ? "夜视关闭" : "夜视开启");
    }
}
