package org.gtlcore.gtlcore;

import org.gtlcore.gtlcore.client.ClientProxy;
import org.gtlcore.gtlcore.common.CommonProxy;
import org.gtlcore.gtlcore.integration.voxelregion.GtlRegionExplosions;
import org.gtlcore.gtlcore.utils.StorageManager;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.ChunkDataEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cgse.core.EngineInfo;

@Mod(GTLCore.MOD_ID)
public class GTLCore {

    public static final String MOD_ID = "gtlcore";
    public static final Logger LOGGER = LogManager.getLogger();
    public static final String VERSION = "1.0.2";
    public static volatile StorageManager STORAGE_INSTANCE = new StorageManager();

    public static ResourceLocation id(String name) {
        return new ResourceLocation(MOD_ID, name);
    }

    public GTLCore() {
        GtlRegionExplosions.install(FMLJavaModLoadingContext.get().getModEventBus());
        EngineInfo.requireCompatibility(CgseIntegrationApi.REQUIRED);
        LOGGER.info("CGSE engine {} (API {}, revision {})", EngineInfo.version(),
                EngineInfo.compatibility(), EngineInfo.revision());
        DistExecutor.unsafeRunForDist(() -> ClientProxy::new, () -> CommonProxy::new);
        MinecraftForge.EVENT_BUS.register(this);
        MinecraftForge.EVENT_BUS.addListener(GTLCore::levelLoaded);
        MinecraftForge.EVENT_BUS.addListener(GTLCore::serverTick);
        MinecraftForge.EVENT_BUS.addListener(GTLCore::chunkSaving);
        MinecraftForge.EVENT_BUS.addListener(GTLCore::levelSaved);
        MinecraftForge.EVENT_BUS.addListener(GTLCore::serverStopped);
    }

    private static void levelLoaded(LevelEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) {
            STORAGE_INSTANCE = StorageManager.getInstance(level.getServer());
        }
    }

    private static void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && STORAGE_INSTANCE.fastCells() != null) {
            STORAGE_INSTANCE.fastCells().tick(event.getServer().getTickCount());
        }
    }

    private static void chunkSaving(ChunkDataEvent.Save event) {
        var store = STORAGE_INSTANCE.fastCells();
        if (store != null && event.getLevel() instanceof ServerLevel) store.chunkSaving(event.getData());
    }

    private static void levelSaved(LevelEvent.Save event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD && STORAGE_INSTANCE.fastCells() != null) {
            STORAGE_INSTANCE.fastCells().flush();
        }
    }

    private static void serverStopped(ServerStoppedEvent event) {
        if (STORAGE_INSTANCE.fastCells() != null) STORAGE_INSTANCE.fastCells().close();
        STORAGE_INSTANCE = new StorageManager();
    }
}
