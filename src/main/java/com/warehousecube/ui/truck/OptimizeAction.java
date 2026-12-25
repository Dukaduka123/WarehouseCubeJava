package com.warehousecube.ui.truck;

import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Meter;
import com.warehousecube.ui.kit.Spinner;
import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Job;
import com.warehousecube.ui.state.Store;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextAlignment;
import javafx.scene.text.TextFlow;

/** The action of step 3, always in view at the foot of the left panel: the button, or the progress of the running optimization. */
final class OptimizeAction extends VBox {
    private final Store store;

    OptimizeAction(Store store) {
        this.store = store;
        Tid.set(this, "optimize-action");
        Ui.cls(this, "border-t bg-card");
        Ui.pad(this, 0, 3, 3, 3);
        setFillWidth(true);
        // never squeezed by the steps above it: they scroll
        setMinHeight(USE_PREF_SIZE);
        VBox main = Bits.live(new VBox(), store,
                s -> new Object[] {s.job() != null, TruckModel.loadedPallets(s), !Docs.list(s.project(), "trucks").isEmpty(), Store.optimizeBlocker(s)},
                s -> s.job() != null ? List.of(progress()) : buttons(s));
        main.setFillWidth(true);
        VBox error = Bits.live(new VBox(), store, s -> new Object[] {s.jobError(), s.job() != null}, s -> {
            if (s.jobError() == null || s.jobError().isEmpty() || s.job() != null) {
                return List.of();
            }
            return List.of(Bits.top(new Callout(Tone.DANGER, "The optimization did not finish", s.jobError()).tid("job-error"), 8));
        });
        getChildren().addAll(main, error);
    }

    private static Label centred(String text, String testId) {
        Label l = Ui.wrapped(text, "text-xs text-muted-foreground");
        l.setTextAlignment(TextAlignment.CENTER);
        l.setAlignment(Pos.CENTER);
        l.setMaxWidth(Double.MAX_VALUE);
        return Tid.set(l, testId);
    }

    private List<Node> buttons(AppState s) {
        String blocker = Store.optimizeBlocker(s);
        long pallets = TruckModel.loadedPallets(s);
        List<Node> out = new ArrayList<>();
        if (pallets > 0) {
            // freight that stands on pallets is loaded as pallets: the plan is made from them
            out.add(Bits.top(Bits.wide(new Btn("Plan the Load by Pallet", Lucide.SPARKLES).cls("h-11 text-15").tid("plan-by-pallet")
                    .disabled(Docs.list(s.project(), "trucks").isEmpty()).onClick(() -> {
                        store.setSection("planner");
                        store.startWhJob("load_plan");
                    })), 12));
            out.add(Bits.top(centred(TruckModel.palletHint(pallets), "pallet-plan-hint"), 6));
            out.add(Bits.top(Bits.wide(new Btn("Plan box by box instead (ignores the pallets)").variant(Btn.Variant.GHOST).size(Btn.Size.SM).cls("text-xs")
                    .tid("optimize-button").disabled(blocker != null).onClick(store::optimize)), 4));
            if (blocker != null) {
                out.add(Bits.top(centred(blocker, "optimize-blocker"), 4));
            }
        } else {
            out.add(Bits.top(Bits.wide(new Btn("Optimize Load", Lucide.SPARKLES).cls("h-11 text-15").tid("optimize-button").disabled(blocker != null)
                    .onClick(store::optimize)), 12));
            if (blocker != null) {
                out.add(Bits.top(centred(blocker, "optimize-blocker"), 6));
            }
        }
        return out;
    }

    /** The running optimization: how far it is, what it is doing, the best plan so far, and the way out. */
    private Node progress() {
        Label title = Ui.text("", "text-sm font-medium");
        HBox working = Ui.row(1.5, new Spinner(), title);
        Label percent = Tid.set(Ui.text("", "text-sm font-medium tnum"), "job-percent");
        HBox head = new HBox(8, working, Ui.spacer(), percent);
        head.setAlignment(Pos.CENTER_LEFT);
        Meter meter = new Meter(0.0, Meter.MeterTone.PRIMARY).label("Optimization progress");
        Label stage = Tid.set(Ui.wrapped("", "text-xs text-muted-foreground"), "job-stage");
        Text before = Ui.run("", "text-xs tnum");
        Text figure = Ui.run("", "text-xs tnum font-medium");
        Text after = Ui.run("", "text-xs tnum");
        TextFlow best = Tid.set(Ui.flow(before, figure, after), "job-best");
        Btn cancel = Bits.wide(new Btn("Cancel", Lucide.X).variant(Btn.Variant.OUTLINE).tid("cancel-button").onClick(store::cancelJob));
        VBox box = new VBox(head, Bits.top(meter, 8), Bits.top(stage, 8), Bits.top(best, 4), Bits.top(cancel, 10));
        box.getStyleClass().add("job-box");
        box.setFillWidth(true);
        box.setAccessibleText("Optimization progress");
        VBox.setMargin(box, new Insets(12, 0, 0, 0));
        Ui.watch(box, store.select(AppState::job), job -> {
            if (job == null) {
                return;
            }
            show(job, title, percent, meter, stage, best, before, figure, after, cancel);
        });
        return Tid.set(box, "job-progress");
    }

    private static void show(Job job, Label title, Label percent, Meter meter, Label stage, TextFlow best, Text before, Text figure, Text after, Btn cancel) {
        Map<String, Object> status = job.status();
        title.setText(TruckModel.jobTitle(job.cancelling()));
        percent.setText(TruckModel.jobPercent(status));
        Double progress = Docs.num(status, "progress");
        meter.value(progress == null ? 0.0 : progress);
        stage.setText(TruckModel.jobStage(status));
        String[] parts = TruckModel.jobBest(status);
        Bits.shown(best, parts != null);
        if (parts != null) {
            before.setText(parts[0]);
            figure.setText(parts[1]);
            after.setText(parts[2]);
        }
        cancel.setDisable(job.cancelling() || job.id().isEmpty());
    }
}
