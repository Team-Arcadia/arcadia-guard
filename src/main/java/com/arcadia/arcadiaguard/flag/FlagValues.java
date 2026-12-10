package com.arcadia.arcadiaguard.flag;

import com.arcadia.arcadiaguard.ArcadiaGuard;
import com.arcadia.arcadiaguard.api.flag.BooleanFlag;
import com.arcadia.arcadiaguard.api.flag.Flag;
import com.arcadia.arcadiaguard.api.flag.IntFlag;
import com.arcadia.arcadiaguard.api.flag.ListFlag;
import com.arcadia.arcadiaguard.api.flag.StringFlag;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Conversion des valeurs brutes de flag (JSON, store) vers le type attendu par le flag.
 * Remplace les casts non vérifiés : une valeur inconvertible donne Optional.empty() + un WARN unique.
 */
public final class FlagValues {

    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    private FlagValues() {}

    /** Convertit {@code raw} vers le type de {@code flag}; empty si impossible (sans log). */
    public static Optional<Object> convert(Flag<?> flag, Object raw) {
        if (raw == null || flag == null) return Optional.empty();
        if (flag instanceof BooleanFlag) {
            if (raw instanceof Boolean b) return Optional.of(b);
            if (raw instanceof Number n) {
                double d = n.doubleValue();
                if (d == 0) return Optional.of(Boolean.FALSE);
                if (d == 1) return Optional.of(Boolean.TRUE);
                return Optional.empty();
            }
            if (raw instanceof String s) {
                if ("true".equalsIgnoreCase(s.trim())) return Optional.of(Boolean.TRUE);
                if ("false".equalsIgnoreCase(s.trim())) return Optional.of(Boolean.FALSE);
            }
            return Optional.empty();
        }
        if (flag instanceof IntFlag) {
            if (raw instanceof Integer i) return Optional.of(i);
            if (raw instanceof Number n) {
                double d = n.doubleValue();
                if (d == Math.rint(d) && d >= Integer.MIN_VALUE && d <= Integer.MAX_VALUE) return Optional.of((int) d);
                return Optional.empty();
            }
            if (raw instanceof String s) {
                try { return Optional.of(Integer.parseInt(s.trim())); } catch (NumberFormatException e) { return Optional.empty(); }
            }
            return Optional.empty();
        }
        if (flag instanceof StringFlag sf) {
            if (!(raw instanceof String) && !(raw instanceof Number) && !(raw instanceof Boolean)) return Optional.empty();
            String value = String.valueOf(raw);
            if (value.length() > sf.maxLength()) value = value.substring(0, sf.maxLength());
            if (!sf.allowedValues().isEmpty() && !sf.allowedValues().contains(value)) return Optional.empty();
            return Optional.of(value);
        }
        if (flag instanceof ListFlag) {
            if (!(raw instanceof List<?> l)) return Optional.empty();
            List<String> out = new ArrayList<>(l.size());
            for (Object o : l) {
                if (!(o instanceof String s)) return Optional.empty();
                out.add(s);
            }
            return Optional.of(out);
        }
        // Type de flag inconnu (API tierce) : on garde la valeur telle quelle.
        return Optional.of(raw);
    }

    /** Version typée avec WARN unique par (flag, source) en cas d'échec. */
    @SuppressWarnings("unchecked")
    public static <T> Optional<T> coerce(Flag<T> flag, Object raw, String source) {
        if (raw == null) return Optional.empty();
        Optional<Object> v = convert(flag, raw);
        if (v.isEmpty() && WARNED.add(flag.id() + "|" + source)) {
            ArcadiaGuard.LOGGER.warn("[ArcadiaGuard] Value '{}' ({}) for flag '{}' in {} is incompatible with the flag type — ignored.",
                raw, raw.getClass().getSimpleName(), flag.id(), source);
        }
        return (Optional<T>) v;
    }
}
