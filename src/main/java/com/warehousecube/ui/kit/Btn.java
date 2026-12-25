package com.warehousecube.ui.kit;

import javafx.geometry.Side;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.Region;

/**
 * A button in one of the looks of the application.
 *
 * <pre>{@code
 * new Btn("Save", Lucide.SAVE).variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("save-button").onClick(store::saveProject);
 * new Btn(Lucide.TRASH_2).size(Btn.Size.ICON_SM).variant(Btn.Variant.GHOST).label("Delete the pallet");
 * }</pre>
 *
 * The default is the filled primary button at the default size (32 pixels high). Enter and
 * Space press the button that has the keyboard focus.
 */
public class Btn extends Button {

    public enum Variant {
        /** Filled with the primary colour: the main action. */
        DEFAULT("btn-default"),
        /** A hairline border on the page colour. */
        OUTLINE("btn-outline"),
        /** Filled with the quiet secondary colour. */
        SECONDARY("btn-secondary"),
        /** Nothing until it is pointed at. */
        GHOST("btn-ghost"),
        /** Red on a red tint: something is deleted. */
        DESTRUCTIVE("btn-destructive"),
        /** Looks like a link. */
        LINK("btn-link"),
        /** Filled red: the confirming button of a dangerous question. */
        DANGER("btn-danger");

        final String cls;

        Variant(String cls) {
            this.cls = cls;
        }
    }

    public enum Size {
        /** 32 high. */
        DEFAULT("btn-md", 16),
        /** 24 high, small text. */
        XS("btn-xs", 12),
        /** 28 high. */
        SM("btn-sm", 14),
        /** 36 high. */
        LG("btn-lg", 16),
        /** A square of 32 for an icon alone. */
        ICON("btn-icon", 16),
        /** A square of 24. */
        ICON_XS("btn-icon-xs", 12),
        /** A square of 28. */
        ICON_SM("btn-icon-sm", 16),
        /** A square of 36. */
        ICON_LG("btn-icon-lg", 16);

        final String cls;
        final double icon;

        Size(String cls, double icon) {
            this.cls = cls;
            this.icon = icon;
        }
    }

    private Variant variant = Variant.DEFAULT;
    private Size size = Size.DEFAULT;
    private Lucide icon;
    private boolean iconAtEnd;
    private double iconSize = -1;

    public Btn() {
        this(null, null);
    }

    public Btn(String text) {
        this(text, null);
    }

    /** A button that is an icon alone. Give it a {@link #label} for screen readers and a size such as {@link Size#ICON}. */
    public Btn(Lucide icon) {
        this(null, icon);
    }

    public Btn(String text, Lucide icon) {
        super(text);
        getStyleClass().setAll("btn", variant.cls, size.cls);
        setMnemonicParsing(false);
        setMinWidth(Region.USE_PREF_SIZE);
        addEventHandler(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.ENTER && !isDisabled()) {
                fire();
                e.consume();
            }
        });
        if (icon != null) {
            icon(icon);
        }
    }

    public Btn variant(Variant v) {
        getStyleClass().remove(variant.cls);
        variant = v;
        getStyleClass().add(v.cls);
        return this;
    }

    public Variant variant() {
        return variant;
    }

    public Btn size(Size s) {
        getStyleClass().remove(size.cls);
        size = s;
        getStyleClass().add(s.cls);
        refreshIcon();
        return this;
    }

    /** The icon before the text. */
    public Btn icon(Lucide drawing) {
        icon = drawing;
        iconAtEnd = false;
        refreshIcon();
        return this;
    }

    /** The icon after the text. */
    public Btn iconEnd(Lucide drawing) {
        icon = drawing;
        iconAtEnd = true;
        refreshIcon();
        return this;
    }

    /** Another icon size than the one that goes with the button's size. */
    public Btn iconSize(double px) {
        iconSize = px;
        refreshIcon();
        return this;
    }

    private void refreshIcon() {
        if (icon == null) {
            setGraphic(null);
            return;
        }
        setGraphic(Icons.of(icon, iconSize > 0 ? iconSize : size.icon));
        setContentDisplay(getText() == null || getText().isEmpty() ? ContentDisplay.GRAPHIC_ONLY : iconAtEnd ? ContentDisplay.RIGHT : ContentDisplay.LEFT);
    }

    /** The text of the button. */
    public Btn text(String text) {
        setText(text);
        refreshIcon();
        return this;
    }

    public Btn onClick(Runnable action) {
        setOnAction(e -> action.run());
        return this;
    }

    /** The identifier tests find the button by. */
    public Btn tid(String id) {
        Tid.set(this, id);
        return this;
    }

    /** What the button does, in words, for screen readers (an icon alone says nothing). */
    public Btn label(String text) {
        setAccessibleText(text);
        return this;
    }

    /** Words that appear when the button is pointed at, above it. */
    public Btn tip(String text) {
        Tip.install(this, text);
        return this;
    }

    public Btn tip(String text, Side side) {
        Tip.install(this, text, side);
        return this;
    }

    /** Add style classes ("rounded-r-none"). */
    public Btn cls(String classes) {
        Ui.cls(this, classes);
        return this;
    }

    public Btn disabled(boolean disabled) {
        setDisable(disabled);
        return this;
    }

    /** Show the button as the opener of something that is open now (a menu, a popover). */
    public Btn expanded(boolean open) {
        Ui.pseudo(this, "expanded", open);
        return this;
    }

    /** A fixed height other than the size's, in pixels. */
    public Btn height(double px) {
        setMinHeight(px);
        setPrefHeight(px);
        setMaxHeight(px);
        return this;
    }

    /** A fixed width, in pixels. */
    public Btn width(double px) {
        setMinWidth(px);
        setPrefWidth(px);
        setMaxWidth(px);
        return this;
    }
}
