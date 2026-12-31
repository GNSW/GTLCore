package org.gtlcore.gtlcore.client.bloom;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.*;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

import java.util.Set;

public final class BloomClient {

    public static final SectionMeshes MESHES = new SectionMeshes();
    public static final DynamicEmission DYNAMIC = new DynamicEmission();
    private static final BloomPipeline PIPELINE = new BloomPipeline();
    private static final Matrix4f view = new Matrix4f(), projection = new Matrix4f();
    private static ClientLevel world;
    private static boolean prepared, terrainVisible, depthCaptured;
    private static Frustum frustum;
    private static Vec3 camera;
    private static float fogStart = Float.MAX_VALUE / 2, fogEnd = Float.MAX_VALUE;
    private static int fogShape;
    private static volatile boolean rebuild;
    private static boolean initialized;
    private static String unavailable;

    public static void init() {
        if (ModList.get().isLoaded("gtlbloom")) {
            unavailable = "Standalone GTL Bloom Preview is installed; integrated bloom stays inactive.";
            GTLCore.LOGGER.info(unavailable);
            return;
        }
        initialized = true;
        var modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener(net.minecraftforge.eventbus.api.EventPriority.HIGH, FrameOcclusionModels::modifyModels);
        modBus.addListener(BloomClient::reload);
        modBus.addListener(PoweredCraftingLights::modifyModels);
        modBus.addListener(PoweredCraftingLights::bakingCompleted);
        modBus.addListener(EmissiveAliases::modifyModels);
        modBus.addListener(EmissiveAliases::bakingCompleted);
        MinecraftForge.EVENT_BUS.addListener(BloomClient::stage);
        MinecraftForge.EVENT_BUS.addListener(BloomClient::chunkLoad);
        MinecraftForge.EVENT_BUS.addListener(BloomClient::chunkUnload);
        MinecraftForge.EVENT_BUS.addListener(BloomClient::levelUnload);
        if (ModList.get().isLoaded("shimmer")) {
            unavailable = "Shimmer is installed; integrated local bloom stays inactive.";
            GTLCore.LOGGER.warn(unavailable);
        }
    }

    private record ReloadData(Set<ResourceLocation> textures, BloomRules.Data rules) {}

    private static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new SimplePreparableReloadListener<ReloadData>() {

            protected ReloadData prepare(ResourceManager resources, ProfilerFiller profiler) {
                return new ReloadData(BloomMetadata.read(resources), BloomRules.read(resources));
            }

            protected void apply(ReloadData data, ResourceManager resources, ProfilerFiller profiler) {
                ShaderEmissionBridge.resourceReload();
                BloomMetadata.install(data.textures());
                BloomRules.install(data.rules());
                releaseWorld();
                PIPELINE.close();
                if (!ModList.get().isLoaded("shimmer")) unavailable = null;
                requestRebuild();
            }
        });
    }

    public static boolean active() {
        return initialized && unavailable == null && !ShaderEmissionBridge.suppressesLocalBloom() && BloomConfig.strength() > 0;
    }

    public static void requestRebuild() {
        rebuild = true;
    }

    // Programs belong to the GL context and shader resources, never to a particular dimension.
    private static void releaseWorld() {
        world = null;
        camera = null;
        frustum = null;
        MESHES.clear();
        DYNAMIC.clear();
        PIPELINE.releaseTargets();
    }

    static void pauseLocalPipeline() {
        if (world != null) releaseWorld();
    }

    public static void shutdown() {
        if (!initialized) return;
        initialized = false;
        releaseWorld();
        PIPELINE.close();
    }

    public static void beginFrame() {
        if (!initialized) return;
        ShaderEmissionBridge.update();
        var level = Minecraft.getInstance().level;
        if (level == null || !active()) {
            pauseLocalPipeline();
            return;
        }
        if (level != world) {
            pauseLocalPipeline();
            rebuild = false;
            world = level;
            MESHES.setLevel(level);
        } else if (rebuild) {
            rebuild = false;
            MESHES.rebuildAll();
        }
        camera = null;
        frustum = null;
        prepared = terrainVisible = depthCaptured = false;
        fogStart = Float.MAX_VALUE / 2;
        fogEnd = Float.MAX_VALUE;
        PIPELINE.beginFrame();
        DYNAMIC.begin();
    }

    static Matrix4fc view() {
        return view;
    }

    public static void capture(Matrix4f modelView, Matrix4f projectionMatrix, Vec3 pos) {
        if (world == null || ShaderCompat.shadowPass()) return;
        view.set(modelView);
        projection.set(projectionMatrix);
        camera = pos;
    }

    private static void stage(RenderLevelStageEvent event) {
        if (camera == null || event.getStage() != RenderLevelStageEvent.Stage.AFTER_SOLID_BLOCKS ||
                ShaderCompat.shadowPass())
            return;
        frustum = event.getFrustum();
        fogStart = RenderSystem.getShaderFogStart();
        fogEnd = RenderSystem.getShaderFogEnd();
        fogShape = RenderSystem.getShaderFogShape().getIndex();
    }

    private static void prepareTerrain() {
        if (prepared && !rebuild) return;
        if (rebuild) {
            rebuild = false;
            MESHES.rebuildAll();
        }
        // Some render backends bypass Forge's solid stage. Only these need a second frustum.
        if (frustum == null) {
            frustum = new Frustum(view, projection);
            frustum.prepare(camera.x, camera.y, camera.z);
        }
        MESHES.buildSome(camera, frustum);
        terrainVisible = MESHES.hasVisibleMeshes(frustum);
        prepared = true;
    }

    public static void beforeTranslucent() {
        if (camera == null || depthCaptured || !active() || ShaderCompat.shadowPass()) return;
        try {
            prepareTerrain();
            if (terrainVisible || DYNAMIC.hasSubmissions()) {
                PIPELINE.captureOpaqueDepth();
                depthCaptured = true;
            }
        } catch (Exception e) {
            pauseAfterFailure(e);
        }
    }

    public static void afterLevel() {
        // Oculus may have prepared its first pipeline after the frame-head hook.
        if (world == null) return;
        ShaderEmissionBridge.update();
        if (camera == null || !active() || world != Minecraft.getInstance().level) {
            DYNAMIC.endFrame();
            return;
        }
        try {
            prepareTerrain();
            DYNAMIC.finish();
            if (terrainVisible || DYNAMIC.hasMesh()) {
                PIPELINE.render(MESHES, DYNAMIC, view, projection, frustum, camera, fogStart, fogEnd, fogShape);
            }
        } catch (Exception e) {
            pauseAfterFailure(e);
        } finally {
            DYNAMIC.endFrame();
            camera = null;
            frustum = null;
        }
    }

    private static void pauseAfterFailure(Exception e) {
        unavailable = "泛光初始化或渲染失败；详见 logs/latest.log，F3+T 可重新加载。";
        GTLCore.LOGGER.error("Bloom paused after rendering failure", e);
        releaseWorld();
        PIPELINE.close();
    }

    private static void chunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() == world && event.getChunk() instanceof LevelChunk chunk) {
            Minecraft.getInstance().execute(() -> MESHES.loadChunk(chunk));
        }
    }

    private static void chunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() == world) {
            var pos = event.getChunk().getPos();
            Minecraft.getInstance().execute(() -> {
                if (event.getLevel() == world) MESHES.unloadChunk(pos.x, pos.z);
            });
        }
    }

    private static void levelUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) Minecraft.getInstance().execute(() -> {
            if (event.getLevel() == world) releaseWorld();
        });
    }

    private BloomClient() {}
}
