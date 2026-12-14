package org.gtlcore.gtlcore.integration.kjs.world;

import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.data.worldgen.GTLayerPattern;
import com.gregtechceu.gtceu.api.data.worldgen.WorldGenLayers;
import com.gregtechceu.gtceu.common.data.GTMaterials;
import com.gregtechceu.gtceu.common.data.GTOres;
import com.gregtechceu.gtceu.integration.kjs.events.GTOreVeinEventJS;

import net.minecraft.resources.ResourceLocation;

import static org.gtlcore.gtlcore.integration.kjs.world.C2World.ids;

final class C2Veins {

    private C2Veins() {}

    static void register(GTOreVeinEventJS event) {
        modify(event, "gtceu:mica_vein",
                new Layer(3, GTMaterials.Kyanite, 2, 4),
                new Layer(2, GTMaterials.Mica, 1, 1),
                new Layer(1, GTMaterials.Pollucite, 1, 1));
        modify(event, "gtceu:apatite_vein",
                new Layer(3, GTMaterials.Apatite, 2, 4),
                new Layer(2, GTMaterials.TricalciumPhosphate, 1, 1));
        add(event, "kubejs:quartzite_vein_aw", 20, 40, 0.3f, 30, 60,
                ids("kubejs:ancient_world", "kubejs:ganymede"),
                new Layer(3, GTMaterials.Quartzite, 2, 4),
                new Layer(3, GTMaterials.Barite, 2, 4),
                new Layer(4, GTMaterials.NetherQuartz, 2, 4));
        add(event, "kubejs:sulfur_vein_aw", 100, 50, 0.2f, 0, 30,
                ids("kubejs:ancient_world", "kubejs:ganymede", "ad_astra:glacio"),
                new Layer(3, GTMaterials.Sulfur, 2, 4),
                new Layer(2, GTMaterials.Pyrite, 1, 1),
                new Layer(1, GTMaterials.Sphalerite, 1, 1));
        add(event, "kubejs:stibnite_vein_aw", 70, 40, 0.25f, 30, 60,
                ids("kubejs:ancient_world", "kubejs:pluto"),
                new Layer(1, GTMaterials.Copper, 1, 2),
                new Layer(1, GTMaterials.Stibnite, 1, 3));
        add(event, "kubejs:topaz_vein_aw", 70, 40, 0.25f, 20, 60,
                ids("kubejs:ancient_world", "kubejs:ganymede", "kubejs:barnarda"),
                new Layer(1, GTMaterials.BlueTopaz, 2, 4),
                new Layer(1, GTMaterials.Topaz, 1, 3));
        add(event, "kubejs:certus_quartz_vein_aw", 40, 40, 0.25f, 10, 60,
                ids("kubejs:ancient_world", "kubejs:ceres", "kubejs:barnarda"),
                new Layer(3, GTMaterials.Quartzite, 2, 4),
                new Layer(2, GTMaterials.CertusQuartz, 1, 4),
                new Layer(1, GTMaterials.Barite, 1, 1));
        add(event, "kubejs:beryllium_vein_aw", 30, 30, 0.75f, -20, 20,
                ids("kubejs:ancient_world"),
                new Layer(3, GTMaterials.Beryllium, 3, 4),
                new Layer(4, GTMaterials.Emerald, 2, 4));
        add(event, "kubejs:molybdenum_vein_aw", 10, 10, 0.5f, 20, 50,
                ids("kubejs:ancient_world", "kubejs:ceres", "ad_astra:glacio"),
                new Layer(3, GTMaterials.Wulfenite, 2, 4),
                new Layer(2, GTMaterials.Molybdenite, 1, 1),
                new Layer(1, GTMaterials.Molybdenum, 1, 1),
                new Layer(1, GTMaterials.Powellite, 1, 1));
        add(event, "kubejs:saltpeter_vein_aw", 10, 40, 0.75f, 5, 45,
                ids("kubejs:ancient_world", "kubejs:titan", "ad_astra:glacio"),
                new Layer(2, GTMaterials.Saltpeter, 2, 4),
                new Layer(2, GTMaterials.Diatomite, 1, 1),
                new Layer(1, GTMaterials.Electrotine, 1, 1),
                new Layer(1, GTMaterials.Alunite, 1, 1));
        add(event, "kubejs:bauxite_vein_ad", 40, 40, 0.3f, 10, 70,
                ids("ad_astra:moon", "kubejs:ganymede"),
                new Layer(2, GTMaterials.Bauxite, 2, 4),
                new Layer(2, GTMaterials.Ilmenite, 1, 2),
                new Layer(1, GTMaterials.Aluminium, 1, 1));
        add(event, "kubejs:monazite_vein_ad", 30, 40, 0.25f, 20, 40,
                ids("ad_astra:moon", "kubejs:ceres", "ad_astra:glacio"),
                new Layer(3, GTMaterials.Bastnasite, 2, 4),
                new Layer(1, GTMaterials.Monazite, 1, 1),
                new Layer(1, GTMaterials.Neodymium, 1, 1));
        add(event, "kubejs:pitchblende_vein_ad", 10, 40, 1f, 30, 60,
                ids("ad_astra:moon", "kubejs:titan", "kubejs:pluto"),
                new Layer(2, GTMaterials.Pitchblende, 2, 4),
                new Layer(3, GTMaterials.Uraninite, 1, 1),
                new Layer(1, GTMaterials.Thorium, 1, 1));
        add(event, "kubejs:plutonium_vein_ad", 10, 40, 1f, 30, 40,
                ids("ad_astra:moon", "kubejs:pluto", "kubejs:barnarda"),
                new Layer(1, GTMaterials.Plutonium239, 1, 1),
                new Layer(3, GTMaterials.Uraninite, 1, 1),
                new Layer(2, GTMaterials.Thorium, 1, 1));
        add(event, "kubejs:apatite_vein_ad", 30, 40, 0.25f, 10, 80,
                ids("ad_astra:mars", "kubejs:enceladus", "kubejs:barnarda"),
                new Layer(3, GTMaterials.Apatite, 2, 4),
                new Layer(3, GTMaterials.TricalciumPhosphate, 1, 1),
                new Layer(1, GTMaterials.Pyrochlore, 1, 1));
        add(event, "kubejs:sheldonite_vein_ad", 10, 30, 0.2f, 5, 50,
                ids("ad_astra:mars", "kubejs:enceladus", "ad_astra:glacio"),
                new Layer(3, GTMaterials.Bornite, 2, 4),
                new Layer(2, GTMaterials.Cooperite, 1, 1),
                new Layer(2, GTMaterials.Platinum, 1, 1),
                new Layer(1, GTMaterials.Palladium, 1, 1));
        add(event, "kubejs:scheelite_vein_ad", 20, 30, 0.7f, 20, 60,
                ids("ad_astra:mars", "ad_astra:glacio", "kubejs:barnarda"),
                new Layer(3, GTMaterials.Scheelite, 2, 4),
                new Layer(2, GTMaterials.Tungstate, 1, 4),
                new Layer(1, GTMaterials.Lithium, 1, 1));
        add(event, "kubejs:olivine_vein_ad", 20, 30, 0.25f, -20, 10,
                ids("ad_astra:venus", "kubejs:io", "kubejs:enceladus"),
                new Layer(1, GTMaterials.Bentonite, 2, 4),
                new Layer(1, GTMaterials.Magnetite, 1, 1),
                new Layer(2, GTMaterials.Olivine, 1, 1),
                new Layer(1, GTMaterials.GlauconiteSand, 1, 1));
        add(event, "kubejs:desh_vein_ad", 20, 30, 0.2f, 10, 30,
                ids("ad_astra:venus", "kubejs:titan"),
                new Layer(1, GTMaterials.get("desh"), 2, 4),
                new Layer(2, GTMaterials.Magnesite, 1, 1));
        add(event, "kubejs:sulfur_vein_ad", 40, 40, 0.3f, 10, 30,
                ids("ad_astra:venus", "kubejs:io", "kubejs:barnarda"),
                new Layer(2, GTMaterials.Sulfur, 2, 4),
                new Layer(1, GTMaterials.Pyrite, 1, 2),
                new Layer(3, GTMaterials.Sphalerite, 1, 1));
        add(event, "kubejs:calorite_vein_ad", 20, 40, 0.3f, 10, 30,
                ids("ad_astra:mercury", "ad_astra:glacio"),
                new Layer(1, GTMaterials.get("calorite"), 2, 3),
                new Layer(2, GTMaterials.Cobalt, 1, 2),
                new Layer(1, GTMaterials.Magnesite, 1, 1));
        add(event, "kubejs:nickel_vein_ad", 40, 40, 0.25f, -10, 60,
                ids("ad_astra:mercury", "kubejs:pluto"),
                new Layer(1, GTMaterials.Garnierite, 2, 4),
                new Layer(2, GTMaterials.Nickel, 1, 1),
                new Layer(1, GTMaterials.Cobaltite, 1, 1),
                new Layer(1, GTMaterials.Pentlandite, 1, 1));
        add(event, "kubejs:ostrum_vein_ad", 40, 40, 0.25f, 0, 60,
                ids("kubejs:ceres", "ad_astra:glacio"),
                new Layer(1, GTMaterials.get("ostrum"), 2, 4),
                new Layer(2, GTMaterials.Gold, 1, 4));
        add(event, "kubejs:naquadah_vein_ad", 20, 40, 0.25f, -10, 20,
                ids("kubejs:io", "kubejs:pluto", "kubejs:barnarda"),
                new Layer(2, GTMaterials.Naquadah, 2, 4),
                new Layer(1, GTMaterials.Plutonium239, 2, 4));
        add(event, "kubejs:zircon_vein_ad", 20, 40, 0.25f, 0, 20,
                ids("kubejs:ganymede", "kubejs:titan"),
                new Layer(2, GTMaterials.get("zircon"), 1, 4),
                new Layer(1, GTMaterials.Grossular, 2, 4),
                new Layer(1, GTMaterials.Pyrolusite, 2, 4),
                new Layer(1, GTMaterials.Tantalite, 1, 2));
        add(event, "kubejs:celestine_vein_ad", 40, 80, 0.25f, 10, 20,
                ids("kubejs:io", "ad_astra:glacio"),
                new Layer(1, GTMaterials.get("celestine"), 1, 4),
                new Layer(1, GTMaterials.Cooperite, 2, 3),
                new Layer(2, GTMaterials.Trona, 2, 4));
    }

    private static void modify(GTOreVeinEventJS event, String id, Layer... layers) {
        event.modify(new ResourceLocation(id), vein -> vein.layeredVeinGenerator(generator -> generator
                .withLayerPattern(() -> {
                    var pattern = GTLayerPattern.builder(GTOres.OVERWORLD_RULES);
                    apply(pattern, layers);
                    return pattern.build();
                })));
    }

    private static void add(GTOreVeinEventJS event, String id, int weight, int clusterSize, float density,
                            int min, int max, ResourceLocation[] dimensions, Layer... layers) {
        event.add(new ResourceLocation(id), vein -> {
            vein.weight(weight);
            vein.clusterSize(clusterSize);
            vein.density(density);
            vein.discardChanceOnAirExposure(0);
            vein.layer(WorldGenLayers.getByName("all_layer"));
            vein.dimensions(dimensions);
            vein.heightRangeUniform(min, max);
            vein.layeredVeinGenerator(generator -> generator.buildLayerPattern(pattern -> apply(pattern, layers)));
        });
    }

    private static void apply(GTLayerPattern.Builder pattern, Layer[] layers) {
        for (Layer layer : layers) {
            pattern.layer(builder -> builder.weight(layer.weight).mat(layer.material).size(layer.min, layer.max));
        }
    }

    private record Layer(int weight, Material material, int min, int max) {}
}
