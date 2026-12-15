package org.gtlcore.gtlcore.client.preview;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.api.gui.PatternPreviewWidget;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import com.gregtechceu.gtceu.api.machine.MultiblockMachineDefinition;
import com.gregtechceu.gtceu.api.registry.GTRegistries;
import com.gregtechceu.gtceu.utils.SupplierMemoizer;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID, value = Dist.CLIENT)
public final class PreviewLifecycle {

    private static int reloads;

    private PreviewLifecycle() {}

    // Build only memoized pattern definitions after the world's tags are installed.
    // Scene construction, pick-block calls and JEI registration still need the client level.
    public static void preparePatterns() {
        if (!C2Pack.ENABLED || !PreviewSettings.enabled() || reloading()) return;
        for (var machine : GTRegistries.MACHINES) {
            if (!(machine instanceof MultiblockMachineDefinition definition) || !definition.isRenderXEIPreview()) continue;
            var namespace = definition.getId().getNamespace();
            if (!GTLCore.MOD_ID.equals(namespace) && !"gtceu".equals(namespace)) continue;
            var factory = definition.getPatternFactory();
            if (!(factory instanceof SupplierMemoizer.MemoizedSupplier<?>)) continue;
            try {
                factory.get();
            } catch (RuntimeException e) {
                GTLCore.LOGGER.debug("Deferring pattern {} until client login", definition.getId(), e);
            }
        }
    }

    @SubscribeEvent
    public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            PreviewFrameBudget.beginFrame();
            PreviewSceneState.releaseInvisible();
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
        PreviewShapeCache.clear();
        PatternPreviewWidget.clearSharedPreviewState();
    }

    public static void clear() {
        PreviewScenes.clear();
        WorldPreview.clear();
        PreviewSceneState.clearAll();
        PreviewMesh.clearAll();
    }

    public static void beginReload() {
        reloads++;
        clear();
    }

    public static void endReload() {
        clear();
        reloads = Math.max(0, reloads - 1);
    }

    public static boolean reloading() {
        return reloads != 0;
    }
}
