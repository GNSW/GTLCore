package org.gtlcore.gtlcore.client.bloom;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.config.BloomOptions.Mode;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.*;

/**
 * Universal shader-on LabPBR generation. Shader identity and options never gate emission.
 * AUTO disables local bloom for every active shader. FORCE_LOCAL explicitly opts out of the bridge.
 */
public final class ShaderEmissionBridge {

    private static MethodHandle inUse;
    private static volatile boolean initialized;
    private static volatile boolean active;
    private static volatile boolean supportedOculus;
    private static volatile Set<ResourceLocation> uploaded = Set.of();

    private static final class Session {

        private final Set<ResourceLocation> generated, decoded;
        private final Set<ResourceLocation> generatedNormals = new HashSet<>(), decodedNormals = new HashSet<>();
        private final SurfaceMaterialResources surfaces = new SurfaceMaterialResources();

        private Session(Set<ResourceLocation> generated, Set<ResourceLocation> decoded) {
            this.generated = generated;
            this.decoded = decoded;
        }

        private Set<ResourceLocation> generated() {
            return generated;
        }

        private Set<ResourceLocation> decoded() {
            return decoded;
        }
    }

    private static volatile Set<ResourceLocation> uploadedNormals = Set.of();
    private static final ThreadLocal<Session> pending = new ThreadLocal<>();
    private static volatile long pbrCacheEpoch;
    private static BloomPolicy appliedPolicy;
    private static boolean blockRulesChanged, textureRulesChanged;
    private static BloomConfig.Materials appliedMaterials;
    private static volatile String materialFailure;
    private static boolean samplerResetFailed;
    private static volatile String reason = "Shaders off";

    private static void initialize() {
        if (initialized) return;
        synchronized (ShaderEmissionBridge.class) {
            if (initialized) return;
            supportedOculus = org.gtlcore.gtlcore.client.bloom.BridgeMixinPlugin.supportedOculus();
            for (String name : new String[] { "net.irisshaders.iris.api.v0.IrisApi", "net.coderbot.iris.api.v0.IrisApi" }) {
                try {
                    Class<?> type = Class.forName(name);
                    Object api = type.getMethod("getInstance").invoke(null);
                    inUse = MethodHandles.publicLookup().unreflect(type.getMethod("isShaderPackInUse")).bindTo(api);
                    break;
                } catch (ReflectiveOperationException | LinkageError absent) {
                    inUse = null;
                }
            }
            initialized = true;
        }
    }

    /** Actual public pipeline-active API, independent of pack name, hash, options or atlas state. */
    static boolean shaderInUse() {
        initialize();
        if (inUse == null) return false;
        try {
            return (boolean) inUse.invokeExact();
        } catch (Throwable failure) {
            if (failure instanceof VirtualMachineError fatal) throw fatal;
            // A present but failing shader API must never re-enable local bloom over an unknown pipeline.
            reason = "Shader API failed; local bloom disabled for safety";
            return true;
        }
    }

    // The renderer checks again after terrain because Oculus can replace a pipeline during
    // dimension entry. Stable frames do not allocate snapshots or query the shader API in OFF.
    public static void update() {
        Mode mode = BloomConfig.mode();
        boolean shaders = mode != Mode.OFF && shaderInUse();
        if (active != shaders) active = shaders;
        BloomPolicy previous = appliedPolicy;
        boolean changed = previous == null || previous.mode() != mode || previous.shaders() != shaders ||
                previous.materialBridge() != supportedOculus;
        BloomPolicy policy = changed ? new BloomPolicy(mode, shaders, supportedOculus) : previous;
        boolean tuningChanged = policy.pbr() && !current(appliedMaterials);
        if (!changed && !tuningChanged && !blockRulesChanged && !textureRulesChanged) return;
        boolean blocks = policy.pbr() && blockRulesChanged;
        boolean textures = policy.pbr() && textureRulesChanged;
        blockRulesChanged = textureRulesChanged = false;
        appliedPolicy = policy;
        if (tuningChanged) appliedMaterials = BloomConfig.materials();
        if (previous != null) {
            if (policy.resetLocalPipeline(previous)) BloomClient.pauseLocalPipeline();
            if (policy.refreshMaterials(previous, tuningChanged || textures)) clearPbrTextures();
            // Material pixels do not affect baked UVs. Only switching the alias path
            // or changing which block states use it requires new terrain geometry.
            if (policy.pbr() != previous.pbr() || blocks) {
                var minecraft = net.minecraft.client.Minecraft.getInstance();
                if (minecraft.level != null) minecraft.levelRenderer.allChanged();
            }
        }
        reason = switch (mode) {
            case OFF -> "Integrated bloom disabled";
            case FORCE_LOCAL -> "Local bloom selected; generated PBR disabled";
            case FORCE_PBR -> active ? "PBR selected; no local fallback" : "PBR selected; waiting for an active shader";
            case AUTO -> active ? "Shaders active; PBR selected" : "Shaders inactive; local bloom selected";
        };
        if (changed) GTLCore.LOGGER.info("Bloom mode {}: {} (material bridge={})", mode, reason, supportedOculus);
    }

    private static boolean current(BloomConfig.Materials value) {
        return value != null && value.indicator() == BloomConfig.indicator() && value.screen() == BloomConfig.screen() &&
                value.core() == BloomConfig.core() && value.defaultEmission() == BloomConfig.defaultEmission() &&
                value.emissiveOnly() == BloomConfig.emissiveOnly() && value.surfaces() == BloomConfig.surfaces() &&
                value.normals() == BloomConfig.normals() &&
                value.variation() == BloomConfig.surfaceStrength() && value.normalStrength() == BloomConfig.normalStrength() &&
                value.style() == BloomConfig.style() && value.contrast() == BloomConfig.contrast();
    }

    public static void beginAtlas(TextureAtlas atlas) {
        if (BloomConfig.generatedMaterialsEnabled() && atlas.location().equals(TextureAtlas.LOCATION_BLOCKS)) {
            if (!uploaded.isEmpty() || !uploadedNormals.isEmpty()) BloomClient.requestRebuild();
            uploaded = Set.of();
            uploadedNormals = Set.of();
            pending.set(new Session(new HashSet<>(), new HashSet<>()));
        } else pending.remove();
    }

    /** Called only after Oculus successfully uploads its specular atlas. */
    public static void uploadedAtlas() {
        Session session = pending.get();
        if (session != null && BloomConfig.generatedMaterialsEnabled()) {
            uploaded = Set.copyOf(session.decoded());
            BloomClient.requestRebuild();
            GTLCore.LOGGER.info("Shader emission bridge uploaded {} generated LabPBR sprites", uploaded.size());
        }
    }

    public static void uploadedNormalAtlas() {
        Session session = pending.get();
        if (session != null && BloomConfig.generatedMaterialsEnabled()) uploadedNormals = Set.copyOf(session.decodedNormals);
    }

    public static void decodedNormalSprite(ResourceLocation id, boolean successful) {
        Session session = pending.get();
        if (successful && session != null && session.generatedNormals.contains(id)) session.decodedNormals.add(id);
    }

    public static void endAtlas() {
        pending.remove();
    }

    public static void decodedSprite(ResourceLocation id, boolean successful) {
        Session session = pending.get();
        if (successful && session != null && session.generated().contains(id)) session.decoded().add(id);
    }

    public static void resourceReload() {
        uploaded = Set.of();
        uploadedNormals = Set.of();
        // Keep the master gate current throughout reload, never briefly enable old bloom.
        active = BloomConfig.mode() != Mode.OFF && shaderInUse();
        pending.remove();
        BloomClient.requestRebuild();
    }

    public static void shaderReload() {
        if (!BloomConfig.generatedMaterialsEnabled() && uploaded.isEmpty() && uploadedNormals.isEmpty()) return;
        resourceReload();
        clearPbrTextures();
    }

    public static void rulesChanged() {
        rulesChanged(true, true);
    }

    // Coalesce script registrations until the next render update. The two kinds
    // of changes invalidate different caches and neither requires a resource reload.
    static void rulesChanged(boolean blocks, boolean textures) {
        if (!BloomConfig.generatedMaterialsEnabled() || !active || !aliasesSupported()) return;
        net.minecraft.client.Minecraft.getInstance().execute(() -> {
            blockRulesChanged |= blocks;
            textureRulesChanged |= textures;
        });
    }

    private static void clearPbrTextures() {
        com.mojang.blaze3d.systems.RenderSystem.assertOnRenderThreadOrInit();
        try {
            Class<?> manager = Class.forName("net.irisshaders.iris.texture.pbr.PBRTextureManager");
            materialFailure = null;
            manager.getMethod("clear").invoke(manager.getField("INSTANCE").get(null));
        } catch (ReflectiveOperationException | LinkageError failure) {
            materialFailure = "PBR cache invalidation failed; reload resources with F3+T";
            GTLCore.LOGGER.error(materialFailure, failure);
        }
    }

    /**
     * Called before every real Oculus cache clear, including its native resource reload path.
     * Move the current pipeline to surviving defaults BEFORE Oculus releases old texture IDs.
     * The following world entry then restores the selected albedo's authored/generated materials.
     */
    public static void pbrCacheClearing() {
        samplerResetFailed = false;
        ++pbrCacheEpoch;
        uploaded = Set.of();
        uploadedNormals = Set.of();
        pending.remove();
        try {
            Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
            Object pipelines = iris.getMethod("getPipelineManager").invoke(null);
            Object pipeline = pipelines.getClass().getMethod("getPipelineNullable").invoke(pipelines);
            if (!(pipeline instanceof PbrSamplerState state)) return;
            Class<?> manager = Class.forName("net.irisshaders.iris.texture.pbr.PBRTextureManager");
            Object holder = manager.getMethod("getHolder", int.class).invoke(manager.getField("INSTANCE").get(null), -1);
            Class<?> holderType = Class.forName("net.irisshaders.iris.texture.pbr.PBRTextureHolder");
            var normal = (net.minecraft.client.renderer.texture.AbstractTexture) holderType.getMethod("normalTexture").invoke(holder);
            var specular = (net.minecraft.client.renderer.texture.AbstractTexture) holderType.getMethod("specularTexture").invoke(holder);
            if (normal == null || specular == null) return; // manager has not been initialized yet
            state.gtlcore$bloom$resetPbrSamplers(normal.getId(), specular.getId());
            manager.getMethod("notifyPBRTexturesChanged").invoke(null);
        } catch (ReflectiveOperationException | LinkageError failure) {
            samplerResetFailed = true;
            materialFailure = "Unable to reset PBR samplers before cache release; next world entry will rebind";
            GTLCore.LOGGER.error(materialFailure, failure);
        }
    }

    public static void pbrCacheCleared() {
        if (!samplerResetFailed) materialFailure = null;
    }

    public static long pbrCacheEpoch() {
        return pbrCacheEpoch;
    }

    public static Optional<Resource> resource(ResourceManager resources, ResourceLocation id) {
        Optional<Resource> existing = resources.getResource(id);
        Session session = pending.get();
        String path = id.getPath();
        if (session == null && !EmissiveAliases.aliasMap(path)) return existing;
        if (!path.startsWith("textures/") || (!path.endsWith("_s.png") && !path.endsWith("_n.png"))) return existing;
        ResourceLocation sprite = new ResourceLocation(id.getNamespace(), path.substring(9, path.length() - 6));
        ResourceLocation original = EmissiveAliases.original(sprite);
        if (original != null && existing.isEmpty()) {
            // Aliases preserve pre-existing normal/specular assets under every shader, including unknown packs.
            String suffix = path.endsWith("_s.png") ? "_s.png" : "_n.png";
            existing = resources.getResource(new ResourceLocation(original.getNamespace(), "textures/" + original.getPath() + suffix));
        }
        if (session == null || !BloomConfig.generatedMaterialsEnabled()) return existing;
        boolean normal = path.endsWith("_n.png");
        if (normal && existing.isPresent()) return existing;
        // Only the private alias is emissive. Its source, including a connected sprite,
        // must qualify independently. Never consult the previous pack's marker snapshot.
        boolean installed = BloomMetadata.installed();
        boolean emissive = original != null || (installed ? BloomMetadata.matchesTexture(sprite) : BloomRules.texture(sprite));
        boolean inspect = !installed && !emissive;
        boolean only = BloomConfig.emissiveOnly();
        if (!emissive && !inspect && (only || existing.isPresent())) return existing;
        ResourceLocation sourceSprite = original == null ? sprite : original;
        // Before the snapshot is ready, avoid querying albedo metadata on the entire normal
        // atlas. Only a profiled surface can synthesize a normal in the first place.
        boolean surface = existing.isEmpty() && session.surfaces.supports(resources, sourceSprite, normal);
        if (!surface && (normal || !inspect && !emissive)) return existing;
        Optional<Resource> base = session.surfaces.source(resources, sourceSprite);
        if (base.isEmpty()) return existing;
        Resource source = base.get();
        if (inspect && (!normal || only)) emissive = BloomMetadata.marked(sprite, source);
        if (only && !emissive) return existing;
        if (surface) {
            existing = session.surfaces.resource(resources, sourceSprite, source, normal);
            if (existing.isPresent()) {
                if (normal) session.generatedNormals.add(sprite);
                else session.generated().add(sprite);
            }
        }
        if (normal || !emissive) return existing;
        return emission(session, sprite, source, existing);
    }

    private static BufferedImage pixels(Session session, Resource source) throws IOException {
        BufferedImage generated = session.surfaces.decoded(source);
        if (generated != null) return generated;
        try (var input = source.open()) {
            return LabPbrPixels.decodePng(input.readAllBytes());
        }
    }

    private static Optional<Resource> emission(Session session, ResourceLocation sprite, Resource source, Optional<Resource> existing) {
        try {
            BufferedImage albedo = pixels(session, source);
            BufferedImage material = existing.isPresent() ? LabPbrPixels.alignMaterial(albedo, pixels(session, existing.get())) : null;
            double strength = EmissionTuning.strength(source);
            byte[] png = LabPbrPixels.encodePng(LabPbrPixels.generate(albedo, material, true, strength,
                    BloomConfig.style(), BloomConfig.contrast()));
            session.generated().add(sprite);
            return Optional.of(new Resource(source.source(), () -> new ByteArrayInputStream(png), source::metadata));
        } catch (Exception failure) {
            GTLCore.LOGGER.warn("Unable to generate LabPBR for {}; local bloom remains disabled with shaders: {}", sprite, failure.toString());
            return existing;
        }
    }

    public static boolean handedOff(BakedQuad quad, RenderType layer) {
        return suppressesLocalBloom();
    }

    public static boolean suppressesLocalBloom() {
        // An explicit fallback may start only after old injected textures have been released.
        // If cleanup failed, otherwise local bloom could add to still-bound generated emission.
        return !BloomConfig.mode().local(active) || active && materialFailure != null;
    }

    public static String status() {
        return "mode=" + BloomConfig.mode() + ", shaders=" + active + ", material bridge=" + supportedOculus + ", generated specular=" + uploaded.size() + ", generated normal=" + uploadedNormals.size() + (materialFailure == null ? "; " + reason : "; " + materialFailure);
    }

    public static boolean nativeActive() {
        return active;
    }

    public static boolean aliasesSupported() {
        initialize();
        return supportedOculus;
    }

    private ShaderEmissionBridge() {}
}
