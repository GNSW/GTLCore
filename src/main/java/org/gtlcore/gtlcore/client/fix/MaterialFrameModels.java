package org.gtlcore.gtlcore.client.fix;

import com.gregtechceu.gtceu.GTCEu;
import com.gregtechceu.gtceu.api.block.MaterialBlock;
import com.gregtechceu.gtceu.api.data.chemical.material.Material;
import com.gregtechceu.gtceu.api.data.tag.TagPrefix;
import com.gregtechceu.gtceu.data.pack.GTDynamicResourcePack;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;

/**
 * 把存在渲染隐患的 GTCEu 材质框架模型改写成镂空模型。
 * <p>
 * 框架的方块模型要么直接引用裁切贴图（单层），要么由底图和细节图两层叠加（双层）。两层模型在部分光影和 mipmap 下会在框架表面闪烁，而且孔洞会被
 * 细节层填住。这里把两层图按材质的层色合并成一张带透明像素的贴图，再套用镂空外壳模型，既消除闪烁也保留孔洞和材质颜色。
 */
public final class MaterialFrameModels {

    private static final ResourceLocation SHELL = new ResourceLocation("gtlcore", "block/material_frame_cutout");
    private static final ResourceLocation DULL = GTCEu.id("block/material_sets/dull/frame_gt");
    private static final String DOUBLE_LAYER = "gtceu:block/cube_2_layer/tinted_both/all_translucent";
    private static final String SINGLE_LAYER = "gtceu:block/cube/tinted/all_0";

    private MaterialFrameModels() {}

    public static JsonElement rewrite(ResourceLocation modelId, JsonElement original) {
        if (!modelId.getPath().startsWith("block/") || !(original instanceof JsonObject model)) {
            return original;
        }
        if (!(BuiltInRegistries.BLOCK.get(modelId.withPath(modelId.getPath().substring(6))) instanceof MaterialBlock block) || block.tagPrefix != TagPrefix.frameGt) {
            return original;
        }
        ResourceLocation parent = id(model, "parent");
        if (parent == null || !parent.getPath().startsWith("block/material_sets/") || !parent.getPath().endsWith("/frame_gt")) {
            return original;
        }

        ResourceManager resources = Minecraft.getInstance().getResourceManager();
        try {
            JsonObject style = readModel(resources, parent);
            if (style.has("elements") || style.has("loader") || style.has("render_type") || !(style.get("textures") instanceof JsonObject textures)) {
                return original;
            }

            String styleParent = string(style, "parent");
            if (SINGLE_LAYER.equals(styleParent)) {
                ResourceLocation sprite = id(textures, "all");
                if (sprite != null && isCutoutTexture(resources, sprite)) {
                    return singleLayer(resources, sprite);
                }
                return original;
            }

            ResourceLocation base = id(textures, "bot_all");
            ResourceLocation detail = id(textures, "top_all");
            if (DULL.toString().equals(styleParent) && base == null) {
                JsonObject dull = readModel(resources, DULL);
                if (!DOUBLE_LAYER.equals(string(dull, "parent")) || !(dull.get("textures") instanceof JsonObject dullTextures)) {
                    return original;
                }
                base = id(dullTextures, "bot_all");
                if (detail == null) {
                    detail = id(dullTextures, "top_all");
                }
            } else if (!DOUBLE_LAYER.equals(styleParent)) {
                return original;
            }

            if (base != null && detail != null) {
                ResourceLocation merged = mergeLayers(resources, modelId, base, detail, block.material);
                if (merged != null) {
                    return withSprite(model, merged, true);
                }
            }
        } catch (JsonParseException | IOException e) {
            GTCEu.LOGGER.warn("无法处理框架模型 {}，保留原模型：{}", modelId, e.getMessage());
        }
        return original;
    }

    private static JsonObject singleLayer(ResourceManager resources, ResourceLocation sprite) throws IOException {
        JsonObject shell = readModel(resources, SHELL);
        shell.getAsJsonArray("elements").forEach(element -> element.getAsJsonObject().getAsJsonObject("faces").entrySet()
                .forEach(face -> ((JsonElement) face.getValue()).getAsJsonObject().addProperty("tintindex", 0)));
        return withSprite(shell, sprite, false);
    }

    private static JsonObject withSprite(JsonObject source, ResourceLocation sprite, boolean useShellParent) {
        JsonObject model = source.deepCopy();
        if (useShellParent) {
            model.addProperty("parent", SHELL.toString());
        }
        JsonObject textures = new JsonObject();
        textures.addProperty("all", sprite.toString());
        textures.addProperty("particle", "#all");
        model.add("textures", textures);
        return model;
    }

    private static JsonObject readModel(ResourceManager resources, ResourceLocation id) throws IOException {
        try (BufferedReader reader = resources.openAsReader(id.withPath("models/" + id.getPath() + ".json"))) {
            if (!(JsonParser.parseReader(reader) instanceof JsonObject model)) {
                throw new IOException("模型不是 JSON 对象：" + id);
            }
            return model;
        }
    }

    private static String string(JsonObject json, String key) {
        JsonElement element = json.get(key);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString() ? element.getAsString() : "";
    }

    private static ResourceLocation id(JsonObject json, String key) {
        String value = string(json, key);
        return value.isEmpty() ? null : ResourceLocation.tryParse(value);
    }

    /**
     * 只有整张图都是全透明或全不透明像素时才算裁切贴图，半透明像素说明它需要混合渲染。
     */
    private static boolean isCutoutTexture(ResourceManager resources, ResourceLocation sprite) throws IOException {
        try (InputStream stream = resources.open(GTDynamicResourcePack.getTextureLocation(null, sprite));
                NativeImage image = NativeImage.read(stream)) {
            boolean hole = false;
            boolean surface = false;
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    int alpha = image.getPixelRGBA(x, y) >>> 24;
                    if (alpha != 0 && alpha != 255) {
                        return false;
                    }
                    hole |= alpha == 0;
                    surface |= alpha == 255;
                }
            }
            return hole && surface;
        }
    }

    private static ResourceLocation mergeLayers(ResourceManager resources, ResourceLocation modelId, ResourceLocation baseSprite,
                                                ResourceLocation detailSprite, Material material) throws IOException {
        ResourceLocation baseFile = GTDynamicResourcePack.getTextureLocation(null, baseSprite);
        ResourceLocation detailFile = GTDynamicResourcePack.getTextureLocation(null, detailSprite);
        String path = modelId.getNamespace().equals("gtceu") && modelId.getPath().equals("block/stainless_steel_frame") ?
                "gtl_pack_fixes/stainless_steel_frame_cutout" :
                "gtl_pack_fixes/frames/" + modelId.getNamespace() + "/" + modelId.getPath().substring(6);
        ResourceLocation output = GTCEu.id(path);
        ResourceLocation outputFile = GTDynamicResourcePack.getTextureLocation("block", output);
        ResourceLocation outputMetadata = outputFile.withSuffix(".mcmeta");

        try (InputStream baseStream = resources.open(baseFile);
                InputStream detailStream = resources.open(detailFile);
                NativeImage base = NativeImage.read(baseStream);
                NativeImage detail = NativeImage.read(detailStream)) {
            if (base.getWidth() != detail.getWidth() || detail.getHeight() % base.getHeight() != 0 ||
                    resources.getResource(baseFile.withSuffix(".mcmeta")).isPresent()) {
                return null;
            }

            byte[] metadata = null;
            if (detail.getHeight() != base.getHeight()) {
                if (base.getWidth() != base.getHeight()) {
                    return null;
                }
                try (InputStream stream = resources.open(detailFile.withSuffix(".mcmeta"))) {
                    metadata = stream.readAllBytes();
                }
            }

            int baseTint = material.getLayerARGB(0);
            int detailTint = material.getLayerARGB(1);
            for (int y = 0; y < detail.getHeight(); y++) {
                for (int x = 0; x < detail.getWidth(); x++) {
                    detail.setPixelRGBA(x, y, mergePixel(base.getPixelRGBA(x, y % base.getHeight()), detail.getPixelRGBA(x, y),
                            baseTint, detailTint));
                }
            }

            GTDynamicResourcePack.addBlockTexture(output, detail.asByteArray());
            if (metadata == null) {
                GTDynamicResourcePack.DATA.remove(outputMetadata);
            } else {
                GTDynamicResourcePack.DATA.put(outputMetadata, metadata);
            }
            return output.withPrefix("block/");
        }
    }

    private static int mergePixel(int base, int detail, int baseTint, int detailTint) {
        if (base >>> 24 < 128) {
            return 0;
        }
        int alpha = detail >>> 24;
        int red = mergeChannel(base, detail, baseTint >>> 16, detailTint >>> 16, alpha);
        int green = mergeChannel(base >>> 8, detail >>> 8, baseTint >>> 8, detailTint >>> 8, alpha);
        int blue = mergeChannel(base >>> 16, detail >>> 16, baseTint, detailTint, alpha);
        return 0xFF000000 | blue << 16 | green << 8 | red;
    }

    private static int mergeChannel(int base, int detail, int baseTint, int detailTint, int alpha) {
        int baseColor = ((base & 0xFF) * (baseTint & 0xFF) + 127) / 255;
        int detailColor = ((detail & 0xFF) * (detailTint & 0xFF) + 127) / 255;
        return (baseColor * (255 - alpha) + detailColor * alpha + 127) / 255;
    }
}
