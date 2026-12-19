package org.gtlcore.gtlcore.client.preview;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.FastColor.ABGR32;
import net.minecraft.util.FastColor.ARGB32;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.extensions.common.IClientFluidTypeExtensions;
import net.minecraftforge.client.model.data.ModelData;

import java.util.IdentityHashMap;
import java.util.Map;

/** Samples the current atlas once per sprite per map build. Model data and tints remain position dependent. */
final class PreviewMapColors {

    private final BlockAndTintGetter world;
    private final Minecraft client = Minecraft.getInstance();
    private final RandomSource random = RandomSource.create();
    private final Map<TextureAtlasSprite, Integer> colors = new IdentityHashMap<>();

    PreviewMapColors(BlockAndTintGetter world) {
        this.world = world;
    }

    int sample(BlockState state, BlockPos pos) {
        var fluid = state.getFluidState();
        if (state.getRenderShape() == RenderShape.INVISIBLE) {
            if (fluid.isEmpty()) return 0;
            var still = ForgeHooksClient.getFluidSprites(world, pos, fluid)[0];
            int tint = IClientFluidTypeExtensions.of(fluid).getTintColor(fluid, world, pos);
            return ARGB32.multiply(spriteColor(still), tint);
        }

        var model = client.getBlockRenderer().getBlockModel(state);
        var entity = state.hasBlockEntity() && world.getBlockState(pos).is(state.getBlock()) ? world.getBlockEntity(pos) : null;
        var data = model.getModelData(world, pos, state, entity == null ? ModelData.EMPTY : entity.getModelData());
        long seed = state.getSeed(pos);
        random.setSeed(seed);
        int color = 0;
        boolean hasTop = false;
        for (var layer : model.getRenderTypes(state, random, data)) {
            // Models can put upward faces in either the cullface group or the unculled group.
            for (int pass = 0; pass < 2; pass++) {
                random.setSeed(seed);
                for (var quad : model.getQuads(state, pass == 0 ? Direction.UP : null, random, data, layer)) {
                    if (quad.getDirection() != Direction.UP || missing(quad.getSprite())) continue;
                    hasTop = true;
                    int face = ARGB32.multiply(spriteColor(quad.getSprite()), vertexColor(quad));
                    if (quad.isTinted()) {
                        int tint = client.getBlockColors().getColor(state, world, pos, quad.getTintIndex());
                        face = ARGB32.multiply(face, 0xFF000000 | tint);
                    }
                    color = over(face, color);
                }
            }
        }
        if (hasTop) return color;
        // Some block entity renderers expose only a particle sprite, or no baked texture at all.
        var particle = model.getParticleIcon(data);
        return missing(particle) ? 0xFF000000 | state.getMapColor(world, pos).col : spriteColor(particle);
    }

    private static boolean missing(TextureAtlasSprite sprite) {
        return sprite == null || sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation());
    }

    private int spriteColor(TextureAtlasSprite sprite) {
        return colors.computeIfAbsent(sprite, PreviewMapColors::average);
    }

    private static int average(TextureAtlasSprite sprite) {
        int width = sprite.contents().width();
        int height = sprite.contents().height();
        long alpha = 0, red = 0, green = 0, blue = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                // Forge resolves the first animation frame in the stitched resource pack.
                int pixel = sprite.getPixelRGBA(0, x, y);
                int a = ABGR32.alpha(pixel);
                alpha += a;
                red += ABGR32.red(pixel) * a;
                green += ABGR32.green(pixel) * a;
                blue += ABGR32.blue(pixel) * a;
            }
        }
        if (alpha == 0) return 0;
        return ARGB32.color((int) (alpha / (width * height)), (int) (red / alpha), (int) (green / alpha), (int) (blue / alpha));
    }

    private static int vertexColor(BakedQuad quad) {
        // The BLOCK vertex format stores ABGR after the three position components.
        int[] vertices = quad.getVertices();
        int stride = vertices.length / 4;
        int red = 0, green = 0, blue = 0;
        for (int i = 3; i < vertices.length; i += stride) {
            red += ABGR32.red(vertices[i]);
            green += ABGR32.green(vertices[i]);
            blue += ABGR32.blue(vertices[i]);
        }
        return ARGB32.color(255, red / 4, green / 4, blue / 4);
    }

    /** Straight-alpha source-over, in ARGB until the final NativeImage upload. */
    static int over(int front, int back) {
        int a = ARGB32.alpha(front);
        if (a == 0) return back;
        if (a == 255 || ARGB32.alpha(back) == 0) return front;
        int b = ARGB32.alpha(back) * (255 - a);
        int weight = a * 255 + b;
        return ARGB32.color(Math.round(weight / 255f),
                (ARGB32.red(front) * a * 255 + ARGB32.red(back) * b) / weight,
                (ARGB32.green(front) * a * 255 + ARGB32.green(back) * b) / weight,
                (ARGB32.blue(front) * a * 255 + ARGB32.blue(back) * b) / weight);
    }
}
