package com.warehousecube.ui.state;

/**
 * A question the one confirmation dialog shows. See {@link Store#ask}.
 *
 * @param description more words under the title, or null
 * @param confirm     the text of the confirming button, or null for "Confirm"
 * @param destructive the confirming button is shown as dangerous
 * @param resolve     settled with the answer
 */
public record ConfirmRequest(String title, String description, String confirm, boolean destructive, Promise<Boolean> resolve) {
}
