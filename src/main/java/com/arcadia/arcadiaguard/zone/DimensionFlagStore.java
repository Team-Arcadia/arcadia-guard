package com.arcadia.arcadiaguard.zone;

import com.arcadia.arcadiaguard.helper.FlagMixinHelper;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stores per-dimension flag overrides (global fallback after zone parent chain).
 * Maps concurrentes : lues hors thread serveur (mixins, worldgen).
 */
public final class DimensionFlagStore {

    private final Map<String, Map<String, Object>> store = new ConcurrentHashMap<>();

    public Map<String, Object> flags(String dimKey) {
        return store.getOrDefault(dimKey, Map.of());
    }

    public void setFlag(String dimKey, String flagId, Object value) {
        store.computeIfAbsent(dimKey, k -> new ConcurrentHashMap<>()).put(flagId, value);
        FlagMixinHelper.invalidateFlagCache(dimKey);
    }

    public void resetFlag(String dimKey, String flagId) {
        Map<String, Object> flags = store.get(dimKey);
        if (flags != null) flags.remove(flagId);
        FlagMixinHelper.invalidateFlagCache(dimKey);
    }

    public Map<String, Map<String, Object>> all() {
        return Collections.unmodifiableMap(store);
    }

    /**
     * Returns a deep, immutable snapshot of the store, safe to consume from a writer thread
     * while the main thread continues to mutate the live store.
     */
    public Map<String, Map<String, Object>> snapshot() {
        Map<String, Map<String, Object>> copy = new LinkedHashMap<>();
        for (var e : store.entrySet()) copy.put(e.getKey(), new LinkedHashMap<>(e.getValue()));
        return copy;
    }

    public void clear() {
        store.clear();
        FlagMixinHelper.invalidateAll();
    }

    /** Remplace tout le contenu sans passer par un état vide (chaque dim est remplacée d'un coup). */
    public void replaceAll(Map<String, Map<String, Object>> data) {
        for (var e : data.entrySet()) store.put(e.getKey(), new ConcurrentHashMap<>(e.getValue()));
        store.keySet().removeIf(k -> !data.containsKey(k));
    }
}
