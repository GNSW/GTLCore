package org.gtlcore.gtlcore.integration.kjs.content;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.crafting.Ingredient;

import dev.latvian.mods.kubejs.bindings.event.ItemEvents;
import dev.latvian.mods.kubejs.bindings.event.StartupEvents;
import dev.latvian.mods.kubejs.core.ItemKJS;
import dev.latvian.mods.kubejs.fluid.FluidBuilder;
import dev.latvian.mods.kubejs.item.ItemModificationEventJS;
import dev.latvian.mods.kubejs.item.custom.ItemArmorTierRegistryEventJS;
import dev.latvian.mods.kubejs.registry.RegistryEventJS;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.rhino.mod.util.color.SimpleColor;

import java.util.function.Consumer;

/** Native c2 registrations keep the pack's original builders, IDs, generated assets and tags. */
public final class C2Content {

    static final String STAR_MATTER = "magnetohydrodynamicallyconstrainedstarmatter";

    private C2Content() {}

    public static void register() {
        ItemEvents.ARMOR_TIER_REGISTRY.listenJava(ScriptType.STARTUP, null, event -> {
            var tiers = (ItemArmorTierRegistryEventJS) event;
            tier(tiers, STAR_MATTER, 10, 10, true);
            tier(tiers, "fermium", 10, 1, false);
            tier(tiers, "space_fermium", 14, 2, false);
            return null;
        });
        registry("item", C2Items::register);
        registry("block", C2Blocks::register);
        registry("fluid", registry -> {
            var fluid = (FluidBuilder) registry.create("gelid_cryotheum");
            fluid.flowingTexture(new ResourceLocation("kubejs", "block/fluid/gelid_cryotheum_flow"))
                    .stillTexture(new ResourceLocation("kubejs", "block/fluid/gelid_cryotheum"))
                    .temperature(10).luminosity(8).bucketColor(new SimpleColor(0x2ab0fa));
        });
        ItemEvents.MODIFICATION.listenJava(ScriptType.STARTUP, null, event -> {
            var items = (ItemModificationEventJS) event;
            fuel(items, "gtceu:raw_coal", 1600);
            fuel(items, "minecraft:diamond", 1_280_000);
            fuel(items, "minecraft:diamond_block", 12_800_000);
            fuel(items, "kubejs:diamond_compressed_block", 120_000_000);
            return null;
        });
    }

    private static void registry(String name, Consumer<RegistryEventJS<?>> register) {
        StartupEvents.REGISTRY.listenJava(ScriptType.STARTUP, name, event -> {
            register.accept((RegistryEventJS<?>) event);
            return null;
        });
    }

    private static void tier(ItemArmorTierRegistryEventJS tiers, String name, int enchantment, int knockback,
                             boolean starMatter) {
        tiers.add(name, tier -> {
            tier.setDurabilityMultiplier(-1);
            tier.setSlotProtections(starMatter ? new int[4] : new int[] { 16, 24, 22, 14 });
            tier.setEnchantmentValue(enchantment);
            tier.setEquipSound(SoundEvents.ARMOR_EQUIP_IRON);
            tier.setToughness(starMatter ? 0 : 10);
            tier.setKnockbackResistance(knockback);
            if (starMatter) {
                tier.setRepairIngredient(Ingredient.of(ItemTags.create(new ResourceLocation("forge", "ingots/" + name))));
            }
        });
    }

    private static void fuel(ItemModificationEventJS items, String id, int ticks) {
        var item = BuiltInRegistries.ITEM.get(new ResourceLocation(id));
        items.modify(Ingredient.of(item), target -> ((ItemKJS) target).kjs$setBurnTime(ticks));
    }
}
