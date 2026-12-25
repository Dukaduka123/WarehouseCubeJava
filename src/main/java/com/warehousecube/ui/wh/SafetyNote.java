package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tid;
import javafx.scene.control.Label;
import javafx.scene.layout.Region;

/** The operational note every pallet screen carries. */
public class SafetyNote extends Label {
    /** The words of the note. */
    public static final String TEXT = "Planning aid. It does not replace approved cargo securement procedures, equipment operating requirements"
            + " or warehouse safety policies. A plan that fits is not thereby safe.";

    public SafetyNote() {
        super(TEXT);
        Wh.styled(this);
        getStyleClass().add("wh-note");
        setMnemonicParsing(false);
        setWrapText(true);
        setMinHeight(Region.USE_PREF_SIZE);
        Tid.set(this, "safety-note");
    }
}
