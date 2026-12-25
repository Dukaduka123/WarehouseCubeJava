package com.warehousecube.ui.kit;

import javafx.geometry.Pos;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.ListCell;
import javafx.scene.layout.Region;

/**
 * A select whose list marks the chosen row with a tick. It is as wide as its longest
 * choice; a placeholder shows while nothing is chosen.
 */
public class Select extends NativeSelect {

    public enum Size { DEFAULT, SM }

    public Select() {
        getStyleClass().remove("native-select");
        getStyleClass().add("select");
        setMaxWidth(Region.USE_PREF_SIZE);
        setMinWidth(Region.USE_PREF_SIZE);
        setCellFactory(list -> new ListCell<>() {
            @Override
            protected void updateItem(Option item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setGraphic(null);
                    return;
                }
                setText(item.label());
                Icon tick = Icons.of(Lucide.CHECK, 16);
                tick.setVisible(item.value().equals(Select.this.value()));
                setGraphic(tick);
                setContentDisplay(ContentDisplay.RIGHT);
                setGraphicTextGap(12);
                setAlignment(Pos.CENTER_LEFT);
                setDisable(item.disabled());
                setOpacity(item.disabled() ? 0.5 : 1);
            }
        });
    }

    /** Words shown while nothing is chosen. */
    public Select placeholder(String text) {
        setPromptText(text);
        return this;
    }

    public Select size(Size s) {
        Ui.toggleCls(this, "select-sm", s == Size.SM);
        return this;
    }

    @Override
    public Select option(String value, String label) {
        super.option(value, label);
        return this;
    }

    @Override
    public Select tid(String id) {
        super.tid(id);
        return this;
    }
}
