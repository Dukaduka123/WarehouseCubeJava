package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Ui;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.layout.Region;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

/** Sentences with parts of their own: a name in bold, a figure in even digits, a link to press. */
public final class Txt {
    private Txt() {
    }

    /** A paragraph of runs that wraps to its width. {@code classes} give its size and colour ("text-sm text-muted-foreground"). */
    public static TextFlow flow(String classes, Node... runs) {
        TextFlow flow = new TextFlow(runs);
        flow.getStyleClass().add("wh-flow");
        flow.setMinWidth(0);
        flow.setMinHeight(Region.USE_PREF_SIZE);
        return Ui.cls(flow, classes);
    }

    /** Plain words. */
    public static Text t(String text) {
        return Ui.run(text == null ? "" : text);
    }

    /** Words with classes of their own. */
    public static Text t(String text, String classes) {
        return Ui.run(text == null ? "" : text, classes);
    }

    /** Words in bold. */
    public static Text b(String text) {
        return Ui.run(text == null ? "" : text, "font-bold");
    }

    /** Words in bold with even digits. */
    public static Text bnum(String text) {
        return Ui.run(text == null ? "" : text, "tnum font-bold");
    }

    /** Underlined words that are pressed like a button, standing in a sentence. */
    public static Button link(String text, Runnable action) {
        Button b = new Button(text);
        b.getStyleClass().setAll("wh-link");
        b.setMnemonicParsing(false);
        b.setOnAction(e -> action.run());
        return b;
    }
}
