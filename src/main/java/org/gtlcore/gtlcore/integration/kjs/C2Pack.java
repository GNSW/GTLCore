package org.gtlcore.gtlcore.integration.kjs;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.kjs.content.C2Content;
import org.gtlcore.gtlcore.integration.kjs.events.C2Events;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes;
import org.gtlcore.gtlcore.integration.kjs.world.C2World;

import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.LoadingModList;

import dev.latvian.mods.kubejs.script.ScriptType;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

public final class C2Pack {

    // KubeJS is optional for Core. Its startup callbacks precede the runtime ModList.
    public static final boolean ENABLED = LoadingModList.get().getModFileById("kubejs") != null;

    private C2Pack() {}

    // KubeJS reads translations separately from other resources. Both passes
    // merge namespaces in encounter order, with local files taking precedence.
    public static Stream<Path> namespaces(Path directory, Stream<Path> local) throws IOException {
        try (local) {
            Path root = ModList.get().getModFileById(GTLCore.MOD_ID).getFile()
                    .findResource("gtlcore", "c2", directory.getFileName().toString());
            try (var bundled = Files.list(root)) {
                return Stream.concat(bundled, local).toList().stream();
            }
        }
    }

    public static void register(ScriptType type) {
        if (type == ScriptType.STARTUP) C2Content.register();
        if (type == ScriptType.SERVER) C2Recipes.register();
        C2World.register(type);
        C2Events.register(type);
    }
}
