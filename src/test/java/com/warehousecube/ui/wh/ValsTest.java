package com.warehousecube.ui.wh;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.warehousecube.ui.lib.Docs;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ValsTest {
    @Test
    void whatCountsAsSet() {
        assertFalse(Vals.truthy((Object) null));
        assertFalse(Vals.truthy(""));
        assertFalse(Vals.truthy(0L));
        assertFalse(Vals.truthy(0.0));
        assertFalse(Vals.truthy(Double.NaN));
        assertFalse(Vals.truthy(Boolean.FALSE));
        assertTrue(Vals.truthy("0"));
        assertTrue(Vals.truthy(3L));
        assertTrue(Vals.truthy(List.of()));
        assertTrue(Vals.truthy(Map.of()));
        assertFalse(Vals.truthy(null, "anything"));
        assertTrue(Vals.truthy(Docs.of("a", 1L), "a"));
    }

    @Test
    void textOfValues() {
        assertEquals("12", Vals.text(12L));
        assertEquals("12", Vals.text(12.0));
        assertEquals("12.5", Vals.text(12.5));
        assertEquals("null", Vals.text(null));
        assertEquals("", Vals.str(Docs.of("a", null), "a"));
        assertEquals("", Vals.str(null, "a"));
        assertEquals("x", Vals.str(Docs.of("a", "x"), "a"));
        assertEquals(0, Vals.num(Docs.of(), "missing"));
        assertEquals(List.of("a", "b"), Vals.texts(Docs.of("n", List.of("a", "b")), "n"));
        assertEquals(List.of(), Vals.texts(Docs.of(), "n"));
    }

    @Test
    void labelsAreComparedWithoutCaseAndBlanks() {
        assertEquals("plt-002", Vals.key("  PLT-002 "));
        assertEquals("abc", Vals.lower("ABC"));
    }

    @Test
    void numbersAsTyped() {
        assertEquals(12, Vals.toNumber("12"));
        assertEquals(12.5, Vals.toNumber(" 12.5 "));
        assertEquals(0, Vals.toNumber(""));
        assertEquals(0, Vals.toNumber("   "));
        assertEquals(1000, Vals.toNumber("1e3"));
        assertEquals(255, Vals.toNumber("0xff"));
        assertTrue(Double.isNaN(Vals.toNumber("12 boxes")));
        assertTrue(Double.isNaN(Vals.toNumber("1,5")));
        assertEquals(Double.POSITIVE_INFINITY, Vals.toNumber("Infinity"));
        assertEquals(7L, Vals.number(7.0));
        assertEquals(7.5, Vals.number(7.5));
    }

    @Test
    void aNumberOfBoxesIsWholeAndAtLeastOne() {
        assertEquals(20L, Vals.boxCount("20"));
        assertEquals(1L, Vals.boxCount(" 1 "));
        assertNull(Vals.boxCount("0"));
        assertNull(Vals.boxCount("-3"));
        assertNull(Vals.boxCount("2.5"));
        assertNull(Vals.boxCount(""));
        assertNull(Vals.boxCount("many"));
    }
}
