package com.arcadia.arcadiaguard.flag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arcadia.arcadiaguard.api.flag.BooleanFlag;
import com.arcadia.arcadiaguard.api.flag.IntFlag;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Conversion des valeurs brutes vers le type du flag (remplace les casts non verifies). */
class FlagValuesTest {

    private static final BooleanFlag BOOL = new BooleanFlag("t-bool", true);
    private static final IntFlag INT = new IntFlag("t-int", 0);

    @Test
    void boolean_fromBooleanNumberString() {
        assertEquals(Optional.of(Boolean.FALSE), FlagValues.convert(BOOL, false));
        assertEquals(Optional.of(Boolean.FALSE), FlagValues.convert(BOOL, 0));
        assertEquals(Optional.of(Boolean.TRUE), FlagValues.convert(BOOL, 1L));
        assertEquals(Optional.of(Boolean.TRUE), FlagValues.convert(BOOL, "true"));
        assertTrue(FlagValues.convert(BOOL, 2).isEmpty());
        assertTrue(FlagValues.convert(BOOL, "yes").isEmpty());
        assertTrue(FlagValues.convert(BOOL, List.of("a")).isEmpty());
    }

    @Test
    void int_fromNumberAndString() {
        assertEquals(Optional.of(5), FlagValues.convert(INT, 5));
        assertEquals(Optional.of(5), FlagValues.convert(INT, 5.0d));
        assertEquals(Optional.of(7), FlagValues.convert(INT, "7"));
        assertTrue(FlagValues.convert(INT, 5.5d).isEmpty());
        assertTrue(FlagValues.convert(INT, true).isEmpty());
    }

    @Test
    void coerce_typedResult() {
        Optional<Boolean> v = FlagValues.coerce(BOOL, 0, "test");
        assertEquals(Optional.of(Boolean.FALSE), v);
    }
}
