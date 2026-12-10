package com.arcadia.arcadiaguard.persist;

import com.arcadia.arcadiaguard.zone.DimensionFlagStore;
import com.arcadia.arcadiaguard.ArcadiaGuard;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class DimFlagSerializer {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private DimFlagSerializer() {}

    /**
     * Point d'écriture unique en jeu : snapshot sur le thread appelant, écriture via
     * AsyncZoneWriter (clé "dim-flags", coalescée). Écrit en sync si le writer n'existe pas.
     */
    public static void saveAsync(DimensionFlagStore store, Path file) {
        var snapshot = store.snapshot();
        Runnable task = () -> {
            try { writeSnapshot(snapshot, file); }
            catch (IOException e) { ArcadiaGuard.LOGGER.error("[ArcadiaGuard] Failed to save dimension flags", e); }
        };
        var writer = ArcadiaGuard.services() == null ? null : ArcadiaGuard.asyncZoneWriter();
        if (writer == null) task.run(); else writer.schedule("dim-flags", task);
    }

    public static void write(DimensionFlagStore store, Path file) throws IOException {
        writeSnapshot(store.snapshot(), file);
    }

    /**
     * Écrit un snapshot pré-construit. Sûr à appeler depuis un thread async — l'appelant
     * doit avoir copié les maps avant pour éviter ConcurrentModificationException.
     */
    public static void writeSnapshot(Map<String, Map<String, Object>> snapshot, Path file) throws IOException {
        JsonObject root = new JsonObject();
        for (Map.Entry<String, Map<String, Object>> dimEntry : snapshot.entrySet()) {
            JsonObject dimObj = new JsonObject();
            for (Map.Entry<String, Object> flag : dimEntry.getValue().entrySet()) {
                Object val = flag.getValue();
                if (val instanceof Boolean b) dimObj.addProperty(flag.getKey(), b);
                else if (val instanceof Integer i) dimObj.addProperty(flag.getKey(), i);
                else if (val instanceof String s) dimObj.addProperty(flag.getKey(), s);
                else if (val instanceof List<?> list) {
                    JsonArray arr = new JsonArray();
                    for (Object item : list) {
                        if (item != null) arr.add(String.valueOf(item));
                    }
                    dimObj.add(flag.getKey(), arr);
                }
            }
            root.add(dimEntry.getKey(), dimObj);
        }
        Files.createDirectories(file.getParent());
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            GSON.toJson(root, writer);
        }
    }

    public static void read(DimensionFlagStore store, Path file) throws IOException {
        read(store, file, id -> ArcadiaGuard.services() == null
            ? java.util.Optional.empty() : ArcadiaGuard.flagRegistry().get(id));
    }

    /** {@code flagLookup} donne le flag enregistre pour typer la valeur lue (booleen 0/1 -> Boolean). */
    public static void read(DimensionFlagStore store, Path file,
                            java.util.function.Function<String, java.util.Optional<com.arcadia.arcadiaguard.api.flag.Flag<?>>> flagLookup) throws IOException {
        if (!Files.exists(file)) return;
        JsonObject root;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            try {
                JsonElement el = JsonParser.parseReader(reader);
                if (el == null || !el.isJsonObject()) {
                    ArcadiaGuard.LOGGER.warn("[ArcadiaGuard] Dim-flag file {} is not a JSON object — keeping store empty", file.getFileName());
                    return;
                }
                root = el.getAsJsonObject();
            } catch (JsonParseException | IllegalStateException e) {
                ArcadiaGuard.LOGGER.warn("[ArcadiaGuard] Corrupted dim-flag file {} — keeping store empty: {}", file.getFileName(), e.getMessage());
                return;
            }
        }
        // Construit la nouvelle map hors du store, puis remplace (pas de fenêtre vide).
        Map<String, Map<String, Object>> fresh = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> dimEntry : root.entrySet()) {
            if (!dimEntry.getValue().isJsonObject()) continue;
            for (Map.Entry<String, JsonElement> flag : dimEntry.getValue().getAsJsonObject().entrySet()) {
                JsonElement val = flag.getValue();
                if (val.isJsonPrimitive()) {
                    JsonPrimitive prim = val.getAsJsonPrimitive();
                    Object raw = prim.isBoolean() ? (Object) prim.getAsBoolean()
                        : prim.isNumber() ? (Object) prim.getAsNumber()
                        : prim.isString() ? prim.getAsString() : null;
                    if (raw == null) continue;
                    // Typage selon le flag enregistre (ex. booleen ecrit 0/1 -> Boolean).
                    var registered = flagLookup.apply(flag.getKey());
                    if (registered.isPresent()) {
                        var typed = com.arcadia.arcadiaguard.flag.FlagValues.coerce(registered.get(), raw, "dimension '" + dimEntry.getKey() + "'");
                        if (typed.isEmpty()) continue;
                        put(fresh, dimEntry.getKey(), flag.getKey(), typed.get());
                    } else {
                        put(fresh, dimEntry.getKey(), flag.getKey(), raw instanceof Number n ? (Object) n.intValue() : raw);
                    }
                } else if (val.isJsonArray()) {
                    ArrayList<String> list = new ArrayList<>();
                    for (JsonElement item : val.getAsJsonArray()) {
                        if (item != null && item.isJsonPrimitive()) {
                            JsonPrimitive prim = item.getAsJsonPrimitive();
                            if (prim.isString()) list.add(prim.getAsString());
                        }
                    }
                    put(fresh, dimEntry.getKey(), flag.getKey(), list);
                }
            }
        }
        store.replaceAll(fresh);
    }

    private static void put(Map<String, Map<String, Object>> m, String dim, String flagId, Object v) {
        m.computeIfAbsent(dim, k -> new java.util.LinkedHashMap<>()).put(flagId, v);
    }
}
