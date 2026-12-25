package com.warehousecube.ui.wh;

import com.warehousecube.ui.state.Store;
import com.warehousecube.ui.viewer.TrailerViewer;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import javafx.scene.layout.StackPane;

/**
 * One pallet with its boxes in 3D. A click on a box frames it; {@code upTo} shows the first
 * boxes of the build order only.
 */
public class PalletViewer extends StackPane {
    private final TrailerViewer viewer;
    private List<Map<String, Object>> boxes = List.of();
    private Map<String, Object> space;
    private List<Map<String, Object>> lines = List.of();
    private Integer upTo;
    private Long selected;
    private PalletScene.Pallet scene = new PalletScene.Pallet(List.of(), null);
    private Consumer<Map<String, Object>> onPick = box -> { };

    public PalletViewer(Store store) {
        viewer = new TrailerViewer(store).variant(TrailerViewer.Variant.PALLET).label("3D view of the pallet").inspector(false);
        viewer.onSelect(step -> {
            selected = step;
            viewer.selected(step);
            onPick.accept(step == null || step < 1 || step > boxes.size() ? null : boxes.get((int) (step - 1)));
        });
        setMinSize(0, 0);
        getChildren().add(viewer);
    }

    /** The boxes of an arrangement, the space they stand in (length, width, height, deck) and the freight lines of the project. */
    public PalletViewer show(List<Map<String, Object>> boxes, Map<String, Object> space, List<Map<String, Object>> lines) {
        if (this.boxes != boxes || this.space != space || this.lines != lines) {
            boolean other = this.boxes != boxes;
            this.boxes = boxes;
            this.space = space;
            this.lines = lines;
            scene = PalletScene.pallet(boxes, space, lines);
            if (other && selected != null) {
                selected = null;
                viewer.selected(null);
            }
            viewer.truck(scene.truck()).lines(lines).placements(scene.placements());
        }
        apply();
        return this;
    }

    /** Show the first {@code n} boxes of the build order; null shows them all. */
    public PalletViewer upTo(Integer n) {
        upTo = n;
        apply();
        return this;
    }

    private void apply() {
        viewer.upTo(upTo != null ? upTo : scene.placements().size());
    }

    /** Be told the box the user clicked, or null when the click met none. */
    public PalletViewer onPick(Consumer<Map<String, Object>> listener) {
        onPick = listener == null ? box -> { } : listener;
        return this;
    }

    /** The view itself. */
    public TrailerViewer viewer() {
        return viewer;
    }
}
