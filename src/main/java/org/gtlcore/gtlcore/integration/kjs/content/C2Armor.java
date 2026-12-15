package org.gtlcore.gtlcore.integration.kjs.content;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.crafting.Ingredient;

enum C2Armor implements ArmorMaterial {

    STAR_MATTER("magnetohydrodynamicallyconstrainedstarmatter", 10, 10),
    FERMIUM("fermium", 10, 1),
    SPACE_FERMIUM("space_fermium", 14, 2);

    private static final int[] DURABILITY = { 13, 15, 16, 11 };
    private static final int[] PROTECTION = { 16, 24, 22, 14 };

    private final String path;
    private final int enchantment;
    private final float knockback;

    C2Armor(String path, int enchantment, float knockback) {
        this.path = path;
        this.enchantment = enchantment;
        this.knockback = knockback;
    }

    String path() {
        return path;
    }

    @Override
    public String getName() {
        return "kubejs:" + path;
    }

    @Override
    public int getDurabilityForType(ArmorItem.Type type) {
        // Preserve the original -1 durability multiplier and non-damageable stacks.
        return -DURABILITY[type.getSlot().getIndex()];
    }

    @Override
    public int getDefenseForType(ArmorItem.Type type) {
        return this == STAR_MATTER ? 0 : PROTECTION[type.getSlot().getIndex()];
    }

    @Override
    public int getEnchantmentValue() {
        return enchantment;
    }

    @Override
    public SoundEvent getEquipSound() {
        return SoundEvents.ARMOR_EQUIP_IRON;
    }

    @Override
    public Ingredient getRepairIngredient() {
        return this == STAR_MATTER ? Ingredient.of(ItemTags.create(new ResourceLocation("forge", "ingots/" + path))) :
                ArmorMaterials.IRON.getRepairIngredient();
    }

    @Override
    public float getToughness() {
        return this == STAR_MATTER ? 0 : 10;
    }

    @Override
    public float getKnockbackResistance() {
        return knockback;
    }
}
