package com.warehousecube.ui.lib;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsTest {
    @Test
    void writesNumbersTheShortestWay() {
        assertEquals("48", Js.str(48));
        assertEquals("47.5", Js.str(47.5));
        assertEquals("0", Js.str(-0.0));
        assertEquals("-1.5", Js.str(-1.5));
        assertEquals("0.1", Js.str(0.1));
        assertEquals("0.30000000000000004", Js.str(0.1 + 0.2));
        assertEquals("0.000001", Js.str(1e-6));
        assertEquals("1e-7", Js.str(1e-7));
        assertEquals("1.5e-7", Js.str(1.5e-7));
        assertEquals("100000000000000000000", Js.str(1e20));
        assertEquals("1e+21", Js.str(1e21));
        assertEquals("1.2345e+25", Js.str(1.2345e25));
        assertEquals("123456789.125", Js.str(123456789.125));
        assertEquals("NaN", Js.str(Double.NaN));
        assertEquals("-Infinity", Js.str(Double.NEGATIVE_INFINITY));
    }

    @Test
    void writesFixedDecimals() {
        assertEquals("23.622", Js.toFixed(23.62204724409449, 3));
        assertEquals("1.00", Js.toFixed(1, 2));
        assertEquals("0", Js.toFixed(0.4, 0));
        assertEquals("1", Js.toFixed(0.5, 0));
        assertEquals("3", Js.toFixed(2.5, 0));
        assertEquals("1.0", Js.toFixed(1.005, 1));
        assertEquals("1.00", Js.toFixed(1.005, 2));
        assertEquals("-1.4", Js.toFixed(-1.45, 1));
        assertEquals("-0.00", Js.toFixed(-0.0001, 2));
        assertEquals("0.00", Js.toFixed(-0.0, 2));
        assertEquals("1e+21", Js.toFixed(1e21, 2));
        assertEquals(47.5, Js.number("47.50"));
    }

    @Test
    void groupsThousands() {
        assertEquals("45,000", Js.grouped(45000.00001, 0));
        assertEquals("1,234,567.9", Js.grouped(1234567.89, 1));
        assertEquals("999", Js.grouped(999, 2));
        assertEquals("1,000", Js.grouped(999.5, 0));
        assertEquals("52.5", Js.grouped(52.5, 2));
        assertEquals("-1,234.5", Js.grouped(-1234.5, 1));
        assertEquals("0.1", Js.grouped(0.05, 1));
        assertEquals("-0", Js.grouped(-0.04, 1));
        assertEquals("0", Js.grouped(0, 3));
    }

    @Test
    void roundsHalvesUp() {
        assertEquals(3, Js.round(2.5));
        assertEquals(-2, Js.round(-2.5));
        assertEquals(-3, Js.round(-2.6));
        assertEquals(2, Js.round(2.4999));
        assertEquals(0, Js.round(0.49999999999999994));
        assertTrue(Js.isInteger(4));
        assertFalse(Js.isInteger(4.5));
        assertFalse(Js.isInteger(Double.NaN));
    }

    @Test
    void trimsEveryKindOfSpace() {
        assertEquals("a b", Js.trim(" \u00a0\ta b\ufeff\n"));
        assertEquals("", Js.trim(null));
    }

    @Test
    void writesAndReadsJson() {
        Map<String, Object> doc = Docs.of("a", 60L, "b", 60.0, "c", 0.75, "d", null, "e", true, "f", "é\"\\\n\u0001", "g", Docs.listOf(1L, 2.5, "x"),
                "h", Docs.of(), "i", Double.NaN);
        assertEquals("{\"a\":60,\"b\":60,\"c\":0.75,\"d\":null,\"e\":true,\"f\":\"é\\\"\\\\\\n\\u0001\",\"g\":[1,2.5,\"x\"],\"h\":{},\"i\":null}", Js.stringify(doc));
        Object back = Js.parse("{\"b\":1,\"10\":2,\"a\":[1.0,2,{\"z\":null}],\"2\":\"x\",\"01\":3}");
        assertEquals("{\"2\":\"x\",\"10\":2,\"b\":1,\"a\":[1,2,{\"z\":null}],\"01\":3}", Js.stringify(back));
        assertEquals(1L, Docs.map(back).get("b"));
        assertEquals(1.0, Docs.list(Docs.map(back), "a").get(0));
        assertEquals(Js.stringify(Docs.of("x", 12L)), Js.stringify(Docs.of("x", 12.0)));
    }

    @Test
    void readsAndChangesDocumentsWithoutTouchingThem() {
        List<Object> lines = new ArrayList<>();
        Map<String, Object> doc = Docs.of("name", "X", "n", 3L, "x", 1.5, "on", true, "lines", lines, "inner", Docs.of("k", "v"));
        assertEquals("X", Docs.str(doc, "name"));
        assertEquals("-", Docs.str(doc, "missing", "-"));
        assertEquals(3.0, Docs.num(doc, "n"));
        assertNull(Docs.num(doc, "name"));
        assertEquals(7, Docs.num(doc, "missing", 7));
        assertEquals(3, Docs.integer(doc, "n", 0));
        assertTrue(Docs.bool(doc, "on"));
        assertFalse(Docs.bool(doc, "n"));
        assertTrue(Docs.bool(doc, "missing", true));
        assertEquals("v", Docs.map(doc, "inner").get("k"));
        assertEquals(List.of(), Docs.list(doc, "missing"));
        assertNull(Docs.str(null, "x"));

        Map<String, Object> changed = Docs.with(doc, "name", "Y", "new", 1L);
        assertEquals("X", doc.get("name"));
        assertEquals("Y", changed.get("name"));
        assertSame(lines, changed.get("lines"));
        assertEquals(List.of("name", "n", "x", "on", "lines", "inner", "new"), new ArrayList<>(changed.keySet()));
        assertFalse(Docs.without(doc, "n").containsKey("n"));
        assertTrue(doc.containsKey("n"));
        assertEquals(Docs.of("a", 1L, "b", 3L, "c", 4L), Docs.merge(Docs.of("a", 1L, "b", 2L), null, Docs.of("b", 3L, "c", 4L)));

        List<Map<String, Object>> list = List.of(Docs.of("id", "a", "v", 1L), Docs.of("id", "b", "v", 2L));
        assertSame(list.get(1), Docs.byKey(list, "id", "b"));
        assertNull(Docs.byKey(list, "id", "c"));
        assertSame(list.get(0), Docs.find(list, m -> Docs.integer(m, "v", 0) == 1));
        Map<String, Object> other = Docs.of("id", "b", "v", 9L);
        List<Map<String, Object>> replaced = Docs.replaceByKey(list, "id", "b", other);
        assertSame(list.get(0), replaced.get(0));
        assertSame(other, replaced.get(1));
        assertNotSame(list, replaced);
        assertEquals(3, Docs.append(list, other).size());
        assertEquals(2, list.size());
        assertEquals(1, Docs.filter(list, m -> "a".equals(m.get("id"))).size());

        assertTrue(Docs.same(1L, 1.0));
        assertTrue(Docs.same("a", "a"));
        assertFalse(Docs.same(Docs.of(), Docs.of()));
        assertFalse(Docs.same(null, 0L));
        assertTrue(Docs.same(null, null));
    }
}
