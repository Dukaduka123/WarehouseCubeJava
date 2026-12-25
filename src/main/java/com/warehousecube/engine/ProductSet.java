package com.warehousecube.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Items that only make sense together, in fixed proportion: item id and units per set.
 * Only complete sets are loaded (one table for every four chairs).
 */
public record ProductSet(String name, List<Part> parts) {

    /** One item of a set and how many units of it a set takes. */
    public record Part(String itemId, int units) {
    }

    public ProductSet {
        parts = parts == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(parts));
    }

    /** A set from alternating item ids and units per set: {@code ProductSet.of("Dining", "TABLE", 1, "CHAIR", 4)}. */
    public static ProductSet of(String name, Object... idsAndUnits) {
        List<Part> parts = new ArrayList<>();
        for (int k = 0; k < idsAndUnits.length; k += 2) {
            parts.add(new Part((String) idsAndUnits[k], ((Number) idsAndUnits[k + 1]).intValue()));
        }
        return new ProductSet(name, parts);
    }

    public ProductSet withName(String v) {
        return new ProductSet(v, parts);
    }

    public ProductSet withParts(List<Part> v) {
        return new ProductSet(name, v);
    }
}
