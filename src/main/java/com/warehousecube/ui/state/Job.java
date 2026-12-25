package com.warehousecube.ui.state;

import java.util.Map;

/**
 * The running optimization. The id is empty until the backend has answered the start.
 *
 * @param status        the last {@code job_status} answer, or null before the first one
 * @param replacePlanId "Re-optimize the rest": the plan whose place the result takes, or null
 * @param cancelling    the user asked to stop and the backend has not finished yet
 */
public record Job(String id, Map<String, Object> status, String replacePlanId, boolean cancelling) {
    public Job withStatus(Map<String, Object> s) {
        return new Job(id, s, replacePlanId, cancelling);
    }

    public Job withCancelling(boolean c) {
        return new Job(id, status, replacePlanId, c);
    }
}
