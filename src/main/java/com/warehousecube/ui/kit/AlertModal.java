package com.warehousecube.ui.kit;

import javafx.scene.layout.VBox;

/**
 * A question that must be answered: a title, words, and two buttons. There is no close
 * button and a click beside it does nothing; Escape is Cancel. The keyboard starts on
 * Cancel, so Enter never confirms by accident.
 *
 * <pre>{@code
 * new AlertModal("Delete the truck?", "Its plan is deleted with it.")
 *         .action("Delete", true, () -> store.removeTruck(id))
 *         .open();
 * }</pre>
 */
public class AlertModal extends Modal {
    private final Btn cancel = new Btn("Cancel").variant(Btn.Variant.OUTLINE);
    private final Btn action = new Btn("Confirm");
    private Runnable onAction;
    private Runnable onCancel;

    public AlertModal(String title, String description) {
        closeButton(false);
        closeOnOutside(false);
        VBox header = header(title, description);
        header.setSpacing(6);
        footer(cancel, action);
        cancel.onClick(this::dismiss);
        action.onClick(() -> {
            if (onAction != null) {
                onAction.run();
            }
            close();
        });
        onDismiss(() -> {
            if (onCancel != null) {
                onCancel.run();
            }
            close();
        });
        initialFocus(cancel);
    }

    /** The words of the confirming button and what it does. A destructive one is red. */
    public AlertModal action(String text, boolean destructive, Runnable run) {
        action.text(text);
        action.variant(destructive ? Btn.Variant.DANGER : Btn.Variant.DEFAULT);
        onAction = run;
        return this;
    }

    public AlertModal action(String text, Runnable run) {
        return action(text, false, run);
    }

    /** Other words for Cancel. */
    public AlertModal cancelText(String text) {
        cancel.text(text);
        return this;
    }

    /** What happens when the question is called off (Cancel, Escape). */
    public AlertModal onCancel(Runnable run) {
        onCancel = run;
        return this;
    }

    /** The Cancel button, to give it a test identifier. */
    public Btn cancelButton() {
        return cancel;
    }

    /** The confirming button. */
    public Btn actionButton() {
        return action;
    }

    @Override
    public AlertModal tid(String id) {
        super.tid(id);
        return this;
    }
}
