package com.warehousecube.ui.shell;

import com.warehousecube.ui.kit.Tid;
import com.warehousecube.ui.kit.Tip;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.state.AppState;
import com.warehousecube.ui.state.Store;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.geometry.Pos;
import javafx.geometry.Side;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;

/** The sections of the window. "Truck" is the workspace the application always had. */
public final class SectionNav extends HBox {
    private final Store store;
    private final Map<String, Button> tabs = new LinkedHashMap<>();

    public SectionNav(Store store) {
        this.store = store;
        getStyleClass().add("section-nav");
        setAlignment(Pos.CENTER_LEFT);
        setFillHeight(true);
        setAccessibleText("Sections");
        Tid.set(this, "section-nav");
        for (Store.Section s : Store.SECTIONS) {
            Button b = new Button(s.label());
            b.getStyleClass().setAll("section-tab");
            b.setMnemonicParsing(false);
            b.setMinWidth(USE_PREF_SIZE);
            b.setMinHeight(40);
            b.setPrefHeight(40);
            b.setMaxHeight(40);
            b.setContentDisplay(ContentDisplay.RIGHT);
            b.setOnAction(e -> store.setSection(s.key()));
            Tid.set(b, "section-" + s.key());
            Tip.install(b, s.hint(), Side.BOTTOM);
            tabs.put(s.key(), b);
            getChildren().add(b);
        }
        Ui.watch(this, store.select(AppState::section), section -> tabs.forEach((k, b) -> Ui.pseudo(b, "current", k.equals(section))));
        Ui.watch(this, store.select(SectionNav::badges), this::showBadges);
    }

    /** The badges of all sections as one text, so that the row is redrawn only when one of them changes. */
    private static String badges(AppState s) {
        Map<String, Object> project = s.project();
        int pallets = project.get("pallets") instanceof List<?> l ? l.size() : 0;
        Map<String, Object> load = project.get("load") instanceof Map<?, ?> ? Docs.map(project, "load") : null;
        boolean pending = load != null && truthy(load.get("pending"));
        Map<String, Object> review = s.wh() != null && s.wh().get("review") instanceof Map<?, ?> ? Docs.map(s.wh(), "review") : null;
        boolean needsReview = review != null && truthy(review.get("needs_review")) && load != null && truthy(load.get("plan"));
        int open = 0;
        if (project.get("consolidations") instanceof List<?>) {
            for (Map<String, Object> c : Docs.maps(project, "consolidations")) {
                String status = Docs.str(c, "status");
                if ("proposed".equals(status) || "approved".equals(status)) {
                    open++;
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        for (Store.Section section : Store.SECTIONS) {
            String key = section.key();
            String b = key.equals("pallets") && pallets > 0 ? String.valueOf(pallets)
                    : key.equals("consolidation") && open > 0 ? String.valueOf(open)
                    : key.equals("planner") && pending ? "new plan"
                    : key.equals("planner") && needsReview ? "review"
                    : "";
            sb.append(b).append('\n');
        }
        return sb.toString();
    }

    private static boolean truthy(Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        if (v instanceof Number n) {
            return n.doubleValue() != 0 && !Double.isNaN(n.doubleValue());
        }
        if (v instanceof CharSequence c) {
            return c.length() > 0;
        }
        return true;
    }

    private void showBadges(String all) {
        String[] each = all.split("\n", -1);
        int i = 0;
        for (Button b : tabs.values()) {
            String text = i < each.length ? each[i] : "";
            i++;
            if (text.isEmpty()) {
                b.setGraphic(null);
                continue;
            }
            Label badge = new Label(text);
            badge.getStyleClass().setAll("section-badge");
            if (text.equals("review") || text.equals("new plan")) {
                badge.getStyleClass().add("section-badge-warning");
            }
            b.setGraphic(badge);
        }
    }
}
