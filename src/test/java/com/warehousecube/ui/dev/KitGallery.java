package com.warehousecube.ui.dev;

import com.warehousecube.ui.kit.Badge;
import com.warehousecube.ui.kit.Btn;
import com.warehousecube.ui.kit.Callout;
import com.warehousecube.ui.kit.Check;
import com.warehousecube.ui.kit.Field;
import com.warehousecube.ui.kit.Icons;
import com.warehousecube.ui.kit.Input;
import com.warehousecube.ui.kit.Lucide;
import com.warehousecube.ui.kit.Meter;
import com.warehousecube.ui.kit.Modal;
import com.warehousecube.ui.kit.NativeSelect;
import com.warehousecube.ui.kit.Pill;
import com.warehousecube.ui.kit.Progress;
import com.warehousecube.ui.kit.RangeSlider;
import com.warehousecube.ui.kit.Select;
import com.warehousecube.ui.kit.Sep;
import com.warehousecube.ui.kit.Spinner;
import com.warehousecube.ui.kit.Switch;
import com.warehousecube.ui.kit.Tabs;
import com.warehousecube.ui.kit.Textarea;
import com.warehousecube.ui.kit.Toggle;
import com.warehousecube.ui.kit.ToggleSet;
import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.kit.Ui;
import com.warehousecube.ui.kit.UnitField;
import com.warehousecube.ui.state.Store;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/** Every control of the kit on one page, to look at the theme. */
public final class KitGallery {
    private KitGallery() {
    }

    public static Node build(Store store) {
        VBox left = new VBox(16);
        left.getChildren().addAll(
                group("Buttons", wrap(new Btn("Default"), new Btn("Outline").variant(Btn.Variant.OUTLINE), new Btn("Secondary").variant(Btn.Variant.SECONDARY),
                        new Btn("Ghost").variant(Btn.Variant.GHOST), new Btn("Destructive").variant(Btn.Variant.DESTRUCTIVE),
                        new Btn("Link").variant(Btn.Variant.LINK), new Btn("Danger").variant(Btn.Variant.DANGER), new Btn("Disabled").disabled(true))),
                group("Sizes", wrap(new Btn("xs", Lucide.PLUS).size(Btn.Size.XS), new Btn("sm", Lucide.PLUS).size(Btn.Size.SM), new Btn("default", Lucide.PLUS),
                        new Btn("lg", Lucide.PLUS).size(Btn.Size.LG), new Btn(Lucide.TRASH_2).size(Btn.Size.ICON_XS).variant(Btn.Variant.OUTLINE),
                        new Btn(Lucide.TRASH_2).size(Btn.Size.ICON_SM).variant(Btn.Variant.OUTLINE), new Btn(Lucide.TRASH_2).size(Btn.Size.ICON).variant(Btn.Variant.OUTLINE),
                        new Btn(Lucide.TRASH_2).size(Btn.Size.ICON_LG).variant(Btn.Variant.OUTLINE))),
                group("Toggles", wrap(new Toggle("Bold"), new Toggle("Pressed").pressed(true), new Toggle(Lucide.EYE).variant(Toggle.Variant.OUTLINE), toggles(false), toggles(true))),
                group("Pills and badges", wrap(new Pill("Neutral"), new Pill(Tone.INFO, "Info"), new Pill(Tone.SUCCESS, "Fits"), new Pill(Tone.WARNING, "Check"),
                        new Pill(Tone.DANGER, "Overweight"), new Badge("Badge"), new Badge("Secondary", Badge.Variant.SECONDARY),
                        new Badge("Destructive", Badge.Variant.DESTRUCTIVE), new Badge("Outline", Badge.Variant.OUTLINE))),
                group("Callouts", new VBox(8, new Callout(Tone.INFO, "Nothing planned yet", "Add freight and press Optimize."),
                        new Callout(Tone.SUCCESS, "Everything fits"), new Callout(Tone.WARNING, "Two lines have no weight", "They are planned as weightless."),
                        new Callout(Tone.DANGER, "The truck is overloaded", "Take freight off or choose a larger truck."))),
                group("Icons", icons()));
        left.setPrefWidth(660);

        Input invalid = new Input("wrong").invalid(true);
        NativeSelect nativeSelect = new NativeSelect().option("in", "Inches (in)").option("cm", "Centimeters (cm)").value("in");
        Select select = new Select().option("a", "First choice").option("b", "Second choice");
        select.value("a");
        Tabs tabs = new Tabs();
        tabs.add("one", "Plan", Ui.text("The content of the first tab", "text-sm text-muted-foreground"));
        tabs.add("two", "List", Ui.text("The content of the second tab", "text-sm"));
        Tabs line = new Tabs().variant(Tabs.Variant.LINE);
        line.add("one", "Plan", Ui.text("Underlined tabs", "text-sm text-muted-foreground"));
        line.add("two", "List", Ui.text("", "text-sm"));
        UnitField length = new UnitField(store, "Length", UnitField.Quantity.LENGTH).required(true);
        length.value(1360.0);
        UnitField weight = new UnitField(store, "Max. weight", UnitField.Quantity.WEIGHT).hint("Leave empty for no limit");
        UnitField wrong = new UnitField(store, "Width", UnitField.Quantity.LENGTH).error("Must be greater than 0");
        HBox units = new HBox(8, length, weight, wrong);
        VBox right = new VBox(16);
        right.getChildren().addAll(
                group("Inputs", new VBox(8, new Field("Name", new Input().placeholder("Untitled load")).hint("Shown on every printout"),
                        new Field("Wrong value", invalid).error("Not a number"), new Input("Disabled").disabled(true), new Textarea().placeholder("Notes"))),
                group("Unit fields", units),
                group("Choices", wrap(new Check("Stackable").checked(true), new Check("Fragile"), new Check("Disabled").disabled(true), new Switch().checked(true), new Switch(),
                        new Switch().size(Switch.Size.SM).checked(true))),
                group("Selects", new HBox(8, nativeSelect, select)),
                group("Slider, progress, meters", new VBox(10, new RangeSlider(0, 100, 40), new Progress(60), new Meter(0.35), new Meter(0.7, Meter.MeterTone.PRIMARY),
                        new Meter(0.8, Meter.MeterTone.SUCCESS), new Meter(0.9, Meter.MeterTone.WARNING), new Meter(1.0, Meter.MeterTone.DANGER, 6))),
                group("Tabs", new VBox(12, tabs, line)),
                group("Type", new VBox(2, Ui.text("text-xs muted", "text-xs text-muted-foreground"), Ui.text("text-sm", "text-sm"),
                        Ui.text("text-sm medium", "text-sm font-medium"), Ui.text("text-base semibold", "text-base font-semibold"),
                        Ui.text("0123456789 tnum 1,111.11", "text-sm tnum"), Ui.text("0123456789 proportional 1,111.11", "text-sm"),
                        Ui.text("A small heading", "label-caps"), new HBox(8, new Spinner(), Ui.text("Working…", "text-sm text-muted-foreground")))));
        right.setPrefWidth(660);

        HBox page = new HBox(24, left, new Sep(true), right);
        page.setPadding(new Insets(24));
        page.getStyleClass().add("bg-background");
        ScrollPane scroll = new ScrollPane(page);
        scroll.setFitToWidth(true);
        return scroll;
    }

    private static ToggleSet toggles(boolean joined) {
        ToggleSet set = ToggleSet.single().variant(Toggle.Variant.OUTLINE);
        if (joined) {
            set.spacing(0);
        }
        set.add("front", "Front");
        set.add("side", "Side");
        set.add("top", "Top");
        set.value("side");
        return set;
    }

    private static Node icons() {
        FlowPane flow = new FlowPane(10, 10);
        for (Lucide l : Lucide.values()) {
            flow.getChildren().add(Icons.of(l, 18));
        }
        return flow;
    }

    private static FlowPane wrap(Node... nodes) {
        FlowPane flow = new FlowPane(8, 8, nodes);
        flow.setRowValignment(javafx.geometry.VPos.CENTER);
        return flow;
    }

    private static VBox group(String title, Node content) {
        VBox box = new VBox(8, Ui.text(title, "label-caps"), content);
        box.getStyleClass().add("panel");
        box.setPadding(new Insets(12));
        return box;
    }

    /** A dialog with a header, a body and a footer, as screens build them. */
    public static Modal sampleDialog() {
        Modal dialog = new Modal().maxWidth(512).tid("sample-dialog");
        dialog.header("Add a truck", "Choose a preset or describe your own.");
        dialog.add(new Field("Name", new Input("53 ft dry van")), new Callout(Tone.INFO, "Sizes are inside dimensions."));
        dialog.footer(new Btn("Cancel").variant(Btn.Variant.GHOST).onClick(dialog::close), new Btn("Add truck", Lucide.PLUS).onClick(dialog::close));
        return dialog;
    }
}
