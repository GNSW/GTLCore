package org.gtlcore.gtlcore.integration.kjs;

import org.gtlcore.gtlcore.integration.kjs.content.C2Content;
import org.gtlcore.gtlcore.integration.kjs.events.C2Events;
import org.gtlcore.gtlcore.integration.kjs.recipes.C2Recipes;
import org.gtlcore.gtlcore.integration.kjs.world.C2World;

import net.minecraftforge.fml.loading.FMLPaths;

import dev.latvian.mods.kubejs.script.ScriptType;

import java.nio.file.Files;

public final class C2Pack {

    // Startup registrations run before the normal world config is available.
    public static final boolean ENABLED = Files.isRegularFile(FMLPaths.CONFIGDIR.get().resolve("gtlcore-c2.enabled"));

    private C2Pack() {}

    public static void register(ScriptType type) {
        if (type == ScriptType.STARTUP) C2Content.register();
        if (type == ScriptType.SERVER) C2Recipes.register();
        C2World.register(type);
        C2Events.register(type);
    }
}
