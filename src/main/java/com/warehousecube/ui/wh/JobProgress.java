package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Spinner;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.state.WhJob;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;

/**
 * The running pallet calculation: a spinner, the stage it is in with the percentage done, and
 * a button that cancels it. It takes no room while no calculation runs.
 */
public class JobProgress extends HBox {
    private final Label words = Ui.text("", "text-sm");
    private final Btn cancel = new Btn("Cancel").variant(Btn.Variant.OUTLINE).size(Btn.Size.SM).tid("wh-job-cancel");

    public JobProgress(Store store) {
        Wh.styled(this);
        getStyleClass().add("wh-job");
        setAlignment(Pos.CENTER_LEFT);
        setAccessibleRole(AccessibleRole.TEXT);
        Tid.set(this, "wh-job");
        words.setMinWidth(0);
        words.setMaxWidth(Double.MAX_VALUE);
        words.setTextOverrun(OverrunStyle.ELLIPSIS);
        HBox.setHgrow(words, Priority.ALWAYS);
        cancel.onClick(store::cancelWhJob);
        getChildren().addAll(new Spinner(), words, cancel);
        show(null);
        Ui.watch(this, store.select(AppState::whJob), this::show);
    }

    /** The words for a calculation: its stage, or what it is when the backend names none, and the percentage once there is one. */
    public static String text(WhJob job) {
        Double progress = Docs.num(job.status(), "progress");
        long pct = (long) Js.round((progress == null ? 0 : progress) * 100);
        String stage = Docs.str(job.status(), "stage");
        if (stage == null || stage.isEmpty()) {
            stage = "consolidate".equals(job.kind()) ? "Consolidating…" : "Planning the load…";
        }
        return stage + (pct > 0 ? " (" + pct + "%)" : "");
    }

    private void show(WhJob job) {
        setVisible(job != null);
        setManaged(job != null);
        if (job != null) {
            words.setText(text(job));
            cancel.disabled(job.cancelling());
        }
    }
}
