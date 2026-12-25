package com.warehousecube.ui.state;

import java.util.Map;

/**
 * The running pallet calculation: a loading plan ({@code load_plan}) or a consolidation
 * ({@code consolidate}). The id is empty until the backend has answered the start.
 */
public record WhJob(String id, String kind, Map<String, Object> status, boolean cancelling) {
    public WhJob withStatus(Map<String, Object> s) {
        return new WhJob(id, kind, s, cancelling);
    }

    public WhJob withCancelling(boolean c) {
        return new WhJob(id, kind, status, c);
    }
}
