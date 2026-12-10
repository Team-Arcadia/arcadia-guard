package com.arcadia.arcadiaguard.persist;

import static org.junit.jupiter.api.Assertions.*;

import com.arcadia.arcadiaguard.api.flag.BooleanFlag;
import com.arcadia.arcadiaguard.api.flag.IntFlag;
import com.google.gson.JsonParser;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ZoneSerializerFlagValueTest {

    private static Object parse(com.arcadia.arcadiaguard.api.flag.Flag<?> flag, String json) {
        Map<String, Object> out = new HashMap<>();
        ZoneSerializer.parseFlagValue(flag, JsonParser.parseString(json), out);
        return out.get(flag.id());
    }

    @Test
    void booleanFlag_readsNumbersAndStringsZeroOne() {
        var f = new BooleanFlag("pvp", true);
        assertEquals(Boolean.TRUE, parse(f, "1"));
        assertEquals(Boolean.FALSE, parse(f, "0"));
        assertEquals(Boolean.TRUE, parse(f, "\"1\""));
        assertEquals(Boolean.FALSE, parse(f, "\"0\""));
        assertEquals(Boolean.FALSE, parse(f, "false"));
        assertNull(parse(f, "2"));
    }

    @Test
    void intFlag_readsInteger() {
        var f = new IntFlag("heal-amount", 0);
        assertEquals(5, parse(f, "5"));
        assertNull(parse(f, "1.5"));
    }
}
