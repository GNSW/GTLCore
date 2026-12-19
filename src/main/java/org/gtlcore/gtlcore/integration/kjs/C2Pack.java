package org.gtlcore.gtlcore.integration.kjs;

import org.gtlcore.gtlcore.GTLCore;

import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraftforge.event.AddPackFindersEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.LoadingModList;

public final class C2Pack {

    // Keep the existing installation boundary for other packs using Core without KubeJS.
    public static final boolean ENABLED = LoadingModList.get().getModFileById("kubejs") != null;

    private C2Pack() {}

    public static void addPack(AddPackFindersEvent event) {
        var type = event.getPackType();
        var root = ModList.get().getModFileById(GTLCore.MOD_ID).getFile().findResource("gtlcore", "c2");
        var title = Component.literal("GregTech Leisure");
        var info = new Pack.Info(title, 15, 15, FeatureFlagSet.of(), true);
        event.addRepositorySource(output -> output.accept(Pack.create("gtlcore:c2", title, true,
                name -> new PathPackResources(name, root, true), info, type, Pack.Position.BOTTOM, false, PackSource.BUILT_IN)));
    }
}
