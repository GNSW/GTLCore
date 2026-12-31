package org.gtlcore.gtlcore.client.bloom;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.atlas.SpriteSource;
import net.minecraft.client.renderer.texture.atlas.sources.SingleFile;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.client.model.data.ModelData;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Gives emissive model faces a private atlas identity without changing the shared source texture.
 * Only the current delegate's tint &lt; -100 quads or a currently matched full-block rule select an
 * alias. Inactive instances sharing the source retain their sprites; shader-on aliases cover every layer.
 */
public final class EmissiveAliases {

    private static final String PREFIX = "block/gtlbloom_pbr_alias/";
    private static final ResourceLocation BLOCK_ATLAS = new ResourceLocation("minecraft", "blocks");
    // Unknown procedural faces cannot be predicted from model JSON. Remember only sprite IDs,
    // never sprites or baked models from a previous atlas. Worker threads only publish demand.
    private static final Set<ResourceLocation> observed = ConcurrentHashMap.newKeySet();
    private static final AtomicBoolean restitch = new AtomicBoolean();
    private static volatile Set<ResourceLocation> discovered = Set.of();
    private static volatile Set<ResourceLocation> fullBlockTargets = Set.of();
    private static final ConcurrentLinkedQueue<ResourceLocation> requests = new ConcurrentLinkedQueue<>();
    private static volatile Binding binding = new Binding();
    private static final Direction[] SIDES = Direction.values();

    // The model bake and the atlas upload happen at different times. Keep one shared publication
    // slot per generation, so a later third-party wrapper cannot hide a model from atlas binding.
    public static final class Binding {

        private volatile Map<ResourceLocation, TextureAtlasSprite> sprites;
        private int wrappers;
        private int direct;

        private Binding() {}

        public List<BakedQuad> replace(List<BakedQuad> input, @Nullable BlockState state) {
            Map<ResourceLocation, TextureAtlasSprite> available = sprites;
            if (available == null || input.isEmpty() || !ShaderEmissionBridge.nativeActive() || !BloomConfig.generatedMaterialsEnabled() || !ShaderEmissionBridge.aliasesSupported()) return input;
            boolean fullBlock = state != null && BloomRules.fullBlock(state);
            List<BakedQuad> result = null;
            int i = -1;
            for (BakedQuad quad : input) {
                i++;
                if (!BloomMetadata.conditional(quad, fullBlock)) continue;
                ResourceLocation sprite = quad.getSprite().contents().name();
                TextureAtlasSprite replacement = available.get(sprite);
                if (replacement == null) {
                    if (this == binding) request(sprite);
                    continue;
                }
                if (replacement == quad.getSprite()) continue;
                if (result == null) result = new ArrayList<>(input);
                result.set(i, PoweredCraftingLights.retexture(quad, replacement));
            }
            return result == null ? input : result;
        }
    }

    /** Only models with the optional Forge return hook get this marker. */
    public interface Direct {

        boolean gtlcore$bloom$bind(Binding target);
    }

    private static boolean hasHook(Class<?> type) {
        // A version with another descriptor still gets its interface when require=0. Also reject
        // subclasses inheriting the marker but supplying their own getQuads implementation.
        try {
            type.getDeclaredMethod("gtlcore$bloom$bind", Binding.class);
            return type.getDeclaredMethod("getQuads", BlockState.class, Direction.class, RandomSource.class,
                    ModelData.class, RenderType.class).getReturnType() == List.class;
        } catch (ReflectiveOperationException | LinkageError unsupported) {
            return false;
        }
    }

    static boolean aliasMap(String texturePath) {
        return texturePath.startsWith("textures/" + PREFIX);
    }

    static ResourceLocation alias(ResourceLocation source) {
        return new ResourceLocation(source.getNamespace(), PREFIX + source.getPath());
    }

    /** Original sprite ID; null unless this reload actually registered that generated alias. */
    @Nullable
    public static ResourceLocation original(ResourceLocation alias) {
        ResourceLocation source = decode(alias);
        return source != null && discovered.contains(source) ? source : null;
    }

    @Nullable
    private static ResourceLocation decode(ResourceLocation alias) {
        String path = alias.getPath();
        if (!path.startsWith(PREFIX) || path.length() == PREFIX.length()) return null;
        String sourcePath = path.substring(PREFIX.length());
        if (sourcePath.startsWith(PREFIX)) return null;
        return new ResourceLocation(alias.getNamespace(), sourcePath);
    }

    /** Called at atlas-definition load, before sprite decoding and stitching, on the reload worker. */
    public static void appendSources(ResourceManager resources, ResourceLocation atlas,
                                     List<SpriteSource> sources) {
        if (!BLOCK_ATLAS.equals(atlas)) return;
        BloomMetadata.beforeStitch();
        // Never retain candidates from a previous resource reload if discovery fails.
        discovered = Set.of();
        fullBlockTargets = Set.of();
        binding = new Binding();
        if (!ShaderEmissionBridge.aliasesSupported()) return;
        // A client loaded in OFF / FORCE_LOCAL does not pay for discovery, wrappers or UV space.
        // Entering PBR for the first time will request the normal resource load on the client.
        boolean enabled = BloomConfig.generatedMaterialsEnabled();
        restitch.set(!enabled);
        if (!enabled) return;
        Set<ResourceLocation> candidates;
        try {
            candidates = discover(resources);
        } catch (RuntimeException failure) {
            GTLCore.LOGGER.warn("Emissive alias discovery failed; keeping original sprites", failure);
            return;
        }
        Set<ResourceLocation> added = new HashSet<>();
        for (ResourceLocation source : candidates) {
            ResourceLocation replacement = alias(source);
            // Do not replace a user-authored asset occupying the reserved alias location.
            if (resources.getResource(texture(replacement)).isPresent()) continue;
            var base = resources.getResource(texture(source));
            // Globally emissive albedo already has its own LabPBR emission, including animated
            // sprites. Script rules are mutable so only immutable pack metadata allows elision.
            if (base.isEmpty() || BloomMetadata.marked(source, base.get())) continue;
            // SingleFile's resourceId selects the original PNG AND its animation metadata; spriteId
            // gives the separately allocated sprite its own atlas coordinates and material identity.
            sources.add(new SingleFile(source, Optional.of(replacement)));
            added.add(source);
        }
        discovered = Set.copyOf(added);
        GTLCore.LOGGER.info("Emissive aliases: {} independent atlas sprites prepared", added.size());
    }

    static ResourceLocation texture(ResourceLocation sprite) {
        return new ResourceLocation(sprite.getNamespace(), "textures/" + sprite.getPath() + ".png");
    }

    /** Resource JSON is only a discovery hint. It never globally marks a source texture emissive. */
    static Set<ResourceLocation> discover(ResourceManager resources) {
        var targets = ConditionalSprites.read(resources, observed);
        fullBlockTargets = targets.blocks();
        return targets.sprites();
    }

    static void addedBlock(ResourceLocation block) {
        if (!fullBlockTargets.contains(block)) restitch.set(true);
    }

    /** Called on the client thread. One reload covers all new rules and procedural sprites. */
    static void applyRequests() {
        if (!restitch.get() && requests.isEmpty()) return;
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.getOverlay() != null) return;
        // Wait for the current batch of terrain workers to finish before adding procedural UVs.
        if (!restitch.get() && minecraft.level != null && !minecraft.levelRenderer.hasRenderedAllChunks()) return;
        boolean changed = restitch.getAndSet(false);
        ResourceLocation sprite;
        while ((sprite = requests.poll()) != null) {
            if (changed || discovered.contains(sprite) || BloomMetadata.matchesTexture(sprite)) continue;
            var resources = minecraft.getResourceManager();
            changed = resources.getResource(texture(sprite)).isPresent() &&
                    resources.getResource(texture(alias(sprite))).isEmpty();
        }
        if (changed) {
            GTLCore.LOGGER.info("Refreshing atlas for new conditional emissive materials");
            minecraft.reloadResourcePacks();
        }
    }

    private static void request(ResourceLocation sprite) {
        // A missing file, unsupported custom sprite or occupied alias can never cause a loop.
        if (!reserved(sprite) && !sprite.getPath().equals("missingno") && !discovered.contains(sprite) && !observed.contains(sprite) &&
                !BloomMetadata.matchesTexture(sprite) && observed.add(sprite))
            requests.add(sprite);
    }

    static boolean reserved(ResourceLocation sprite) {
        return sprite.getPath().startsWith(PREFIX);
    }

    static boolean target(ResourceLocation id) {
        return id instanceof ModelResourceLocation model && !model.getVariant().equals("inventory");
    }

    private static boolean shouldWrap(BakedModel model, RandomSource random) {
        // The exact LDLib CTM wrapper preserves face tint while changing UVs and light. Inspect
        // its fixed parent solely for eligibility; always apply aliases to the final CTM quads.
        model = EmissionTemplates.retainedModel(model);
        if (model.getClass() != SimpleBakedModel.class && !(model instanceof FrameOcclusionModels.Model)) return true;
        for (Direction side : SIDES)
            if (hasEmissiveFace(model.getQuads(null, side, random))) return true;
        return hasEmissiveFace(model.getQuads(null, null, random));
    }

    private static boolean hasEmissiveFace(List<BakedQuad> quads) {
        for (BakedQuad quad : quads)
            if (BloomMetadata.conditional(quad, false)) return true;
        return false;
    }

    public static void modifyModels(ModelEvent.ModifyBakingResult event) {
        if (!BloomConfig.generatedMaterialsEnabled() || !ShaderEmissionBridge.aliasesSupported()) return;
        Binding target = binding;
        Map<BakedModel, BakedModel> replacements = new IdentityHashMap<>();
        var full = fullBlockTargets;
        Map<Class<?>, Boolean> hooks = new IdentityHashMap<>();
        RandomSource random = RandomSource.create(0);
        event.getModels().replaceAll((id, original) -> {
            if (!target(id) || original instanceof Model) return original;
            if (original instanceof Direct direct && hooks.computeIfAbsent(original.getClass(), EmissiveAliases::hasHook)) {
                if (direct.gtlcore$bloom$bind(target)) target.direct++;
                return original;
            }
            BakedModel cached = replacements.get(original);
            if (cached instanceof Model) return cached;
            boolean rule = !full.isEmpty() && full.contains(new ResourceLocation(id.getNamespace(), id.getPath()));
            if (rule || cached == null && shouldWrap(original, random)) {
                cached = new Model(original, target);
                target.wrappers++;
            } else if (cached == null) cached = original;
            replacements.put(original, cached);
            return cached;
        });
    }

    public static void bakingCompleted(ModelEvent.BakingCompleted event) {
        Binding target = binding;
        if (target.wrappers == 0 && target.direct == 0 && discovered.isEmpty()) return;
        var atlas = event.getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS);
        Map<ResourceLocation, TextureAtlasSprite> installed = new HashMap<>();
        for (ResourceLocation source : discovered) {
            ResourceLocation id = alias(source);
            TextureAtlasSprite sprite = atlas.getSprite(id);
            if (sprite.contents().name().equals(id)) installed.put(source, sprite);
        }
        target.sprites = Map.copyOf(installed);
        GTLCore.LOGGER.info("Emissive aliases: {} stitched sprites, {} direct models, {} wrappers",
                installed.size(), target.direct, target.wrappers);
        BloomClient.requestRebuild();
    }

    static final class Model extends BakedModelWrapper<BakedModel> {

        private final Binding target;

        Model(BakedModel original, Binding target) {
            super(original);
            this.target = target;
        }

        BakedModel localDelegate() {
            return originalModel;
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random) {
            // Shader-on aliases also apply to the legacy API with no layer information.
            return target.replace(originalModel.getQuads(state, side, random), state);
        }

        @Override
        public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random,
                                        ModelData data, @Nullable RenderType layer) {
            return target.replace(originalModel.getQuads(state, side, random, data, layer), state);
        }
    }

    private EmissiveAliases() {}
}
