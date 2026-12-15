package org.gtlcore.gtlcore.integration.kjs.recipes;

import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.recipe.content.IContentSerializer;
import com.gregtechceu.gtceu.api.registry.GTRegistries;
import com.gregtechceu.gtceu.data.pack.GTDynamicDataPack;
import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import net.minecraft.data.recipes.FinishedRecipe;
import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonObject;
import com.google.gson.internal.Streams;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;

/** Pipeline GT's pack encoding without running addon callbacks on worker threads. */
public final class GeneratedRecipeBatch implements AutoCloseable {

    private static final ThreadLocal<GeneratedRecipeBatch> ACTIVE = new ThreadLocal<>();
    private static final int BATCH = 256;

    private record File(ResourceLocation path, JsonObject json, boolean recipe) {}

    private record Pending(List<File> files, CompletableFuture<byte[][]> bytes) {}

    private final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private final GeneratedRecipeBatch previous = ACTIVE.get();
    private List<File> staging = new ArrayList<>(BATCH);
    private Map<ResourceLocation, byte[]> pack;
    private Map<byte[], JsonObject> generated;
    private JsonObject builderResult;
    private final Map<Class<?>, Boolean> defaultSlots = new IdentityHashMap<>();

    public GeneratedRecipeBatch() {
        ACTIVE.set(this);
    }

    public static GeneratedRecipeBatch current() {
        return ACTIVE.get();
    }

    public void add(FinishedRecipe recipe, Map<ResourceLocation, byte[]> pack, Map<byte[], JsonObject> generated) {
        this.pack = pack;
        this.generated = generated;
        builderResult = null;
        var json = recipe.serializeRecipe();
        if (json == builderResult && recipe.getClass().getEnclosingClass() == GTRecipeBuilder.class) {
            detachPayloads(json);
        } else {
            json = json.deepCopy();
        }
        builderResult = null;
        stage(new File(GTDynamicDataPack.getRecipeLocation(recipe.getId()), json, true));
        var advancement = recipe.serializeAdvancement();
        if (advancement != null) {
            stage(new File(GTDynamicDataPack.getAdvancementLocation(recipe.getAdvancementId()), advancement.deepCopy(), false));
        }
    }

    public void built(JsonObject json) {
        builderResult = json;
    }

    // GTRecipeBuilder owns its freshly allocated maps and arrays. Only their payloads
    // can come from a shared serializer or an addon. Detach those before publication.
    private void detachPayloads(JsonObject json) {
        for (var field : json.entrySet()) {
            switch (field.getKey()) {
                case "inputs", "outputs", "tickInputs", "tickOutputs" -> {
                    for (var entry : field.getValue().getAsJsonObject().entrySet()) {
                        var slots = entry.getValue().getAsJsonArray();
                        var capability = GTRegistries.RECIPE_CAPABILITIES.get(entry.getKey());
                        boolean owned = capability != null &&
                                defaultSlots.computeIfAbsent(capability.serializer.getClass(), GeneratedRecipeBatch::ownsSlot);
                        for (int i = 0; i < slots.size(); i++) {
                            // The default serializer allocates the slot and its numeric fields.
                            // Its content callback can still return a tree shared by many recipes.
                            if (owned && slots.get(i) instanceof JsonObject slot && slot.has("content")) {
                                var value = slot.get("content");
                                if (value.isJsonObject() || value.isJsonArray()) slot.add("content", value.deepCopy());
                            } else {
                                slots.set(i, slots.get(i).deepCopy());
                            }
                        }
                    }
                }
                case "inputChanceLogics", "outputChanceLogics", "tickInputChanceLogics", "tickOutputChanceLogics" -> {
                    // GT writes only registry names in these newly allocated maps.
                }
                default -> field.setValue(field.getValue().deepCopy());
            }
        }
    }

    private static boolean ownsSlot(Class<?> serializer) {
        try {
            return serializer.getMethod("toJsonContent", Content.class).getDeclaringClass() == IContentSerializer.class;
        } catch (NoSuchMethodException | SecurityException ignored) {
            return false;
        }
    }

    private void stage(File file) {
        staging.add(file);
        if (staging.size() == BATCH) submit();
    }

    private void submit() {
        var files = staging;
        staging = new ArrayList<>(BATCH);
        pending.addLast(new Pending(files, CompletableFuture.supplyAsync(() -> encode(files), ForkJoinPool.commonPool())));
        // Only the producer publishes, in encounter order including duplicate ids.
        while (!pending.isEmpty() && pending.getFirst().bytes.isDone()) publish(pending.removeFirst());
    }

    private static byte[][] encode(List<File> files) {
        var bytes = new byte[files.size()][];
        // Same writer settings as JsonElement.toString(), with a reusable character buffer.
        var buffer = new StringWriter(512);
        try {
            for (int i = 0; i < files.size(); i++) {
                buffer.getBuffer().setLength(0);
                var writer = new JsonWriter(buffer);
                writer.setLenient(true);
                Streams.write(files.get(i).json, writer);
                bytes[i] = buffer.toString().getBytes(StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes;
    }

    private void publish(Pending ready) {
        var bytes = ready.bytes.join();
        for (int i = 0; i < bytes.length; i++) {
            var file = ready.files.get(i);
            byte[] old = pack.put(file.path, bytes[i]);
            if (old != null) generated.remove(old);
            if (file.recipe) generated.put(bytes[i], file.json);
        }
    }

    @Override
    public void close() {
        if (previous == null) ACTIVE.remove();
        else ACTIVE.set(previous);
        if (!staging.isEmpty()) submit();
        while (!pending.isEmpty()) publish(pending.removeFirst());
    }
}
