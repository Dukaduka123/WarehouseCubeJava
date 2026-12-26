package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.viewer.SceneData.SceneTag;
import com.warehousecube.ui.viewer.TrailerViewer;
import com.warehousecube.ui.viewer.ViewerPaint;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;
import javafx.scene.layout.StackPane;

/**
 * The trailer with the pallets of a plan in 3D: every pallet as its deck and the boxes on it,
 * coloured by what the pallet is right now, with a legend that names the colours. A click on
 * a pallet gives its label.
 */
public class PalletTrailer extends StackPane {
    private final TrailerViewer viewer;
    private Map<String, Object> record;
    private Map<String, String> kinds;
    private Double upTo;
    private Number current;
    private String selected;
    private Consumer<String> onSelect = label -> { };

    private List<Map<String, Object>> pallets = List.of();
    private double deckHeight;
    private Object[] sceneKey = {};
    private PalletScene.Trailer scene = new PalletScene.Trailer(Map.of(), Map.of(), List.of());
    private Object[] paintKey = {};
    private ViewerPaint paint;
    private List<Map<String, Object>> airbags = List.of();
    private Object[] partsKey = {};
    private List<Map<String, Object>> parts = List.of();
    private List<SceneTag> marks = List.of();
    private static final Predicate<Map<String, Object>> AIRBAG = PalletScene::isAirbag;

    public PalletTrailer(Store store) {
        viewer = new TrailerViewer(store).label("3D view of the trailer with pallets").inspector(false);
        viewer.frameOf(step -> scene.outline().get(step));
        viewer.onSelect(step -> {
            Map<String, Object> unit = step == null ? null : scene.byStep().get(step);
            onSelect.accept(unit == null ? null : Docs.str(unit, "label"));
        });
        setMinSize(0, 0);
        getChildren().add(viewer);
        Ui.watch(this, store.select(s -> Docs.maps(s.project(), "pallets")), v -> {
            pallets = v;
            apply();
        });
        Ui.watch(this, store.select(s -> Docs.num(Docs.map(s.project(), "pallet_settings"), "deck_height_cm", 0)), v -> {
            deckHeight = v;
            apply();
        });
    }

    /** The plan record that is drawn: its plan (truck, lines, placements) and its units. */
    public PalletTrailer record(Map<String, Object> value) {
        if (record != value) {
            record = value;
            apply();
        }
        return this;
    }

    /**
     * The airbags drawn with the plan (the {@code bags} of the backend's answer for this record): solid boxes of their own in
     * the airbag colour, named in the legend, counted apart from the units and numbered while the labels are on. Null or empty: none.
     */
    public PalletTrailer airbags(List<Map<String, Object>> value) {
        List<Map<String, Object>> next = value == null || value.isEmpty() ? List.of() : value;
        if (airbags != next) {
            airbags = next;
            apply();
        }
        return this;
    }

    /** By label, the kind a pallet has at this moment where that differs from the plan's; null: the plan's kinds. */
    public PalletTrailer kinds(Map<String, String> value) {
        if (!Objects.equals(kinds, value)) {
            kinds = value;
            apply();
        }
        return this;
    }

    /** The loading sequence is shown up to this step; null shows the whole plan. */
    public PalletTrailer upTo(Double step) {
        upTo = step;
        apply();
        return this;
    }

    /** The step being loaded now; null for none. */
    public PalletTrailer current(Number step) {
        current = step;
        viewer.current(step);
        return this;
    }

    /** The label of the selected pallet; null for none. */
    public PalletTrailer selected(String label) {
        selected = label;
        apply();
        return this;
    }

    /** Be told the label of the pallet the user clicked, or null when the click met none. */
    public PalletTrailer onSelect(Consumer<String> listener) {
        onSelect = listener == null ? label -> { } : listener;
        return this;
    }

    private void apply() {
        if (record == null) {
            return;
        }
        Map<String, Object> plan = Docs.map(record, "plan");
        if (sceneKey.length != 3 || sceneKey[0] != record || sceneKey[1] != pallets || !Objects.equals(sceneKey[2], deckHeight)) {
            sceneKey = new Object[] {record, pallets, deckHeight};
            scene = PalletScene.trailer(record, pallets, deckHeight);
            paintKey = new Object[] {};
        }
        boolean bags = !airbags.isEmpty();
        if (paintKey.length != 3 || paintKey[0] != scene || !Objects.equals(paintKey[1], kinds) || !Objects.equals(paintKey[2], bags)) {
            paintKey = new Object[] {scene, kinds == null ? null : Map.copyOf(kinds), bags};
            paint = PalletScene.paint(record, kinds, scene, bags);
        }
        if (partsKey.length != 2 || partsKey[0] != scene || partsKey[1] != airbags) {
            partsKey = new Object[] {scene, airbags};
            parts = scene.parts();
            marks = List.of();
            if (bags) {
                parts = new ArrayList<>(scene.parts());
                parts.addAll(PalletScene.airbagParts(airbags));
                marks = PalletScene.airbagMarks(airbags);
            }
        }
        viewer.truck(Docs.map(plan, "truck")).lines(Docs.maps(plan, "lines")).placements(parts);
        // airbags are no units of the load: counted apart under the view, and numbered while the labels are on
        viewer.extras(bags ? AIRBAG : null, "airbag").marks(marks);
        // without airbags the count is the plan's own; with them it also covers their boxes, so that the whole picture counts as shown
        viewer.upTo(upTo != null ? upTo : Docs.maps(plan, "placements").size() + (bags ? airbags.size() : 0));
        viewer.current(current);
        viewer.paint(paint);
        viewer.selected(PalletScene.stepOf(record, selected));
        viewer.loadLength(Docs.num(Docs.map(plan, "summary"), "load_length_cm"));
    }

    /** The view itself. */
    public TrailerViewer viewer() {
        return viewer;
    }
}
