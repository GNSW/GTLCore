package org.gtlcore.gtlcore.integration.kjs.recipes;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.mixin.mc.RecipeGsonAccessor;

import net.minecraft.Util;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;

import com.google.gson.Gson;
import com.google.gson.JsonElement;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** One hand-off from GT pack publication to vanilla's recipe scan. */
public final class PreparedPackRecipes {

    private static final AtomicReference<PreparedPackRecipes> NEXT = new AtomicReference<>();
    private static final int BATCH_SIZE = 512;

    private final Map<ResourceLocation, Entry> entries = new HashMap<>();
    private final Map<ResourceLocation, byte[]> files;
    private int hits;

    private PreparedPackRecipes(Map<ResourceLocation, byte[]> files) {
        this.files = files;
    }

    // Preserve the readable source for other scan hooks, without allocating a
    // full stream decoder and 8K character buffer for every in-memory recipe.
    public static final class DecodedReader extends BufferedReader {

        private final JsonElement json;

        private DecodedReader(Entry entry) {
            super(new StringReader(entry.text), 64);
            json = entry.result;
        }

        public JsonElement json() {
            return json;
        }
    }

    private static final class Entry {

        private final byte[] source;
        private String text;
        private volatile JsonElement result;

        private Entry(byte[] source) {
            this.source = source;
        }
    }

    /** Build GT's directory listing and start decoding complete batches in a single pass. */
    public static Map<String, Map<String, List<ResourceLocation>>> indexAndPublish(Map<ResourceLocation, byte[]> files) {
        var index = new HashMap<String, Map<String, List<ResourceLocation>>>();
        PreparedPackRecipes prepared = new PreparedPackRecipes(files);
        var batch = new ArrayList<Entry>(BATCH_SIZE);
        for (var file : files.entrySet()) {
            var key = file.getKey();
            if (key == null) continue;
            String path = key.getPath();
            int slash = path.indexOf('/');
            if (slash < 0) continue;
            boolean recipe = path.startsWith("recipes/");
            String directory = recipe ? "recipes" : path.substring(0, slash);
            index.computeIfAbsent(key.getNamespace(), ignored -> new HashMap<>())
                    .computeIfAbsent(directory, ignored -> new ArrayList<>()).add(key);

            if (!recipe || file.getValue() == null) continue;
            Entry entry = new Entry(file.getValue());
            prepared.entries.put(key, entry);
            batch.add(entry);
            if (batch.size() == BATCH_SIZE) {
                submit(batch);
                // Hand over ownership. The worker never sees a growing list or
                // retains all the other batches via a shared subList backing array.
                batch = new ArrayList<>(BATCH_SIZE);
            }
        }
        if (!batch.isEmpty()) submit(batch);
        if (!prepared.entries.isEmpty()) NEXT.set(prepared);
        return index;
    }

    private static void submit(List<Entry> batch) {
        Gson gson = RecipeGsonAccessor.gtlcore$recipeGson();
        Util.backgroundExecutor().execute(() -> decode(gson, batch));
    }

    private static void decode(Gson gson, Iterable<Entry> batch) {
        // No live registry, recipe objects or mutable pack maps on worker threads.
        for (Entry entry : batch) {
            try {
                entry.text = new String(entry.source, StandardCharsets.UTF_8);
                entry.result = GsonHelper.fromJson(gson, new StringReader(entry.text), JsonElement.class);
            } catch (RuntimeException ignored) {
                // Let vanilla report errors for active files, ignoring shadowed ones.
            }
        }
    }

    public static void invalidate() {
        NEXT.set(null);
    }

    public static PreparedPackRecipes claim(Gson gson) {
        return gson == RecipeGsonAccessor.gtlcore$recipeGson() ? NEXT.getAndSet(null) : null;
    }

    public DecodedReader take(ResourceLocation file) {
        Entry entry = entries.remove(file);
        if (entry == null || entry.result == null || entry.source != files.get(file)) return null;
        hits++;
        return new DecodedReader(entry);
    }

    public void finish() {
        GTLCore.LOGGER.debug("Used {} predecoded GT recipes", hits);
    }
}
