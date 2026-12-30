package com.warehousecube.ui.wh;

import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Js;
import com.warehousecube.ui.lib.Units;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The approved loading plan as the loader's phone shows it: one document, made from the project
 * in the window with the rules and the words of Loading Mode ({@link LoadingModel.Sequence},
 * {@link Labels}), so that the phone says what the desktop says. Nothing is in it that the
 * project does not hold: a value that is not there is left out.
 *
 * <p>No controls and no network in here.
 */
public final class PhoneState {
    private PhoneState() {
    }

    /** Said when the project has no approved plan. */
    public static final String NO_PLAN = "No approved loading plan. Loading follows an approved pallet plan: make one in the Load Planner "
            + "of the desktop program and approve it.";

    /** Said while the plan has failed its checks (the words of Loading Mode). */
    public static final String INVALID_TITLE = "This plan failed validation";
    public static final String INVALID_BODY = "Do not load from it. Replan in the Load Planner.";
    public static final String REVIEW_TITLE = "The plan needs review before loading goes on";
    public static final String NOT_READY = "The next position is for freight that is still in packing or not built yet. Do not "
            + "load anything into it. Wait for it, or switch to Plan by Packed Status and replan with what is ready.";
    public static final String COMPLETE_TITLE = "Every planned pallet is confirmed loaded";
    public static final String COMPLETE_BODY = "Check the securement of the load before the doors are closed.";
    public static final String CONFIRM_NOTE = "Confirm only when the pallet physically stands at the position shown. "
            + "Nothing is marked as loaded automatically.";
    /** When an airbag is due, in the words the phone shows under the list. */
    public static final String AIRBAG_RULE = "An airbag is listed as due once every pallet next to its gap is confirmed loaded.";

    /**
     * The document for the phone.
     *
     * @param project the project in the window
     * @param review  what the backend said about the approved plan ({@code needs_review}, {@code reasons}); may be null
     * @param airbags the airbags of the approved plan as {@code wh_airbags} gave them; null when they are not known (yet)
     */
    public static Map<String, Object> of(Map<String, Object> project, Map<String, Object> review, Map<String, Object> airbags) {
        return of(project, review, airbags, null);
    }

    /**
     * The document for the phone, with what the window waits for from WarehouseCube Scan.
     *
     * @param scan the open scan request as {@link #scan} makes it; null while the window waits for nothing
     */
    public static Map<String, Object> of(Map<String, Object> project, Map<String, Object> review, Map<String, Object> airbags, Map<String, Object> scan) {
        Map<String, Object> units = Docs.map(project, "units");
        String lengthUnit = Docs.str(units, "length", "in");
        String weightUnit = Docs.str(units, "weight", "lb");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("project", Docs.str(project, "name", ""));
        out.put("units", Docs.of("length", lengthUnit, "weight", weightUnit));
        out.put("notice", SafetyNote.TEXT);
        out.put("scan", scan);
        Map<String, Object> record = Docs.map(Docs.map(project, "load"), "plan");
        if (record == null) {
            out.put("plan", null);
            out.put("message", NO_PLAN);
            return versioned(out);
        }
        List<Map<String, Object>> pallets = Docs.maps(project, "pallets");
        LoadingModel.Sequence seq = LoadingModel.sequence(record, pallets);
        Map<String, Object> truck = Docs.map(Docs.map(record, "plan"), "truck");
        if (truck != null && !Vals.str(truck, "name").isEmpty()) {
            out.put("truck", Vals.str(truck, "name"));
        }

        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("id", Vals.str(record, "id"));
        plan.put("version", Vals.text(record.get("version")));
        plan.put("title", "Loading sequence · version " + Vals.text(record.get("version")));
        plan.put("valid", Vals.truthy(Docs.map(record, "plan"), "valid"));
        if (!Vals.truthy(Docs.map(record, "plan"), "valid")) {
            plan.put("invalid", Docs.of("title", INVALID_TITLE, "body", INVALID_BODY));
        }
        if (Vals.truthy(review, "needs_review")) {
            plan.put("review", Docs.of("title", REVIEW_TITLE, "body", LoadingModel.reviewText(review)));
        }
        if (truck != null && Docs.num(truck, "length_cm") != null && Docs.num(truck, "width_cm") != null) {
            Map<String, Object> trailer = Docs.of("length", Docs.num(truck, "length_cm"), "width", Docs.num(truck, "width_cm"));
            if (Docs.num(truck, "height_cm") != null) {
                trailer.put("height", Docs.num(truck, "height_cm"));
            }
            plan.put("trailer", trailer);
        }

        // ---- the moves
        Map<String, Object> next = seq.next();
        Double trailerWidth = truck == null ? null : Docs.num(truck, "width_cm");
        List<Object> steps = new ArrayList<>();
        Double weight = 0.0;
        double volume = 0;
        boolean anyVolume = false;
        for (Map<String, Object> u : seq.steps()) {
            Map<String, Object> top = seq.topOf(u);
            steps.add(step(seq, u, top, pallets, trailerWidth, lengthUnit, weightUnit));
            if (seq.isLoaded(u)) {
                for (Map<String, Object> part : top == null ? List.of(u) : List.of(u, top)) {
                    Double gross = Docs.num(part, "gross_kg");
                    weight = weight == null || gross == null ? null : Double.valueOf(weight + gross);
                    Double v = Docs.num(part, "product_volume_m3");
                    if (v != null) {
                        volume += v;
                        anyVolume = true;
                    }
                }
            }
        }
        plan.put("steps", steps);
        plan.put("done", (long) seq.done());
        plan.put("total", (long) seq.total());
        plan.put("progress", seq.done() + seq.progressTail());
        if (seq.done() > 0) {
            Map<String, Object> loaded = new LinkedHashMap<>();
            if (weight != null) {
                loaded.put("weight", Units.formatWeight(weight, weightUnit));
            }
            if (anyVolume) {
                loaded.put("volume", Units.formatVolume(volume, lengthUnit));
            }
            plan.put("loaded", loaded);
        }
        if (next != null) {
            plan.put("next", (long) seq.numberOf(next));
            plan.put("next_ready", seq.nextReady());
            plan.put("confirm", seq.confirmText());
            plan.put("confirm_note", CONFIRM_NOTE);
            if (!seq.nextReady()) {
                plan.put("not_ready", Docs.of("title", Vals.str(next, "label") + " is not ready", "body", NOT_READY));
            }
        } else {
            plan.put("complete", Docs.of("title", COMPLETE_TITLE, "body", COMPLETE_BODY));
        }
        Map<String, Object> last = LoadingModel.lastLoaded(pallets);
        if (last != null) {
            String label = Vals.str(last, "label");
            plan.put("undo", Docs.of("label", label, "text", "Record that " + label + " was unloaded",
                    "ask", "Was " + label + " taken off the trailer?",
                    "explain", "Its loaded record is removed. Confirm only when it was physically unloaded."));
        }
        if (PlannerModel.hasAirbags(airbags)) {
            plan.put("airbags", airbags(seq, airbags, lengthUnit));
        }
        plan.put("scene", scene(project));
        out.put("plan", plan);
        return versioned(out);
    }

    /** The three things the window can wait for from WarehouseCube Scan. */
    public static final String SCAN_LINE = "line";
    public static final String SCAN_NEW = "new";
    public static final String SCAN_PALLET = "pallet";

    /**
     * What the window waits for from WarehouseCube Scan, as the member {@code scan} of the document.
     *
     * @param id    the request, another text for every request
     * @param kind  {@link #SCAN_LINE} (the size of a freight line), {@link #SCAN_NEW} (a new freight line for every scan)
     *              or {@link #SCAN_PALLET} (the measured size of a pallet)
     * @param title what is to be measured, in a few words
     */
    public static Map<String, Object> scan(String id, String kind, String title) {
        return Docs.of("id", id, "kind", kind, "title", title, "text", scanText(kind, title));
    }

    /** The sentence the phone shows while the window waits. */
    static String scanText(String kind, String title) {
        if (SCAN_NEW.equals(kind)) {
            return "The computer is waiting for boxes for the freight list: every scan adds a freight line.";
        }
        if (SCAN_PALLET.equals(kind)) {
            return "The computer is waiting for the measured size of pallet " + title + ".";
        }
        return "The computer is waiting for the size of " + title + ".";
    }

    /**
     * What the 3D view of the window draws with, for the drawing on the phone: the colour and the
     * legend text of every kind of pallet ({@link Labels}), which kinds are drawn see-through,
     * and the height of a pallet's deck.
     */
    private static Map<String, Object> scene(Map<String, Object> project) {
        Map<String, Object> colors = new LinkedHashMap<>(Labels.KIND_COLOR);
        colors.put("deck", Labels.DECK_COLOR);
        colors.put("unverified", Labels.UNVERIFIED);
        colors.put("airbag", Labels.AIRBAG_COLOR);
        Map<String, Object> labels = new LinkedHashMap<>(Labels.KIND_LABEL);
        labels.put("deck", "Pallet (deck)");
        labels.put("unverified", "UNVERIFIED stack (upper pallet)");
        labels.put("airbag", Labels.AIRBAG_LABEL);
        List<Object> glass = new ArrayList<>();
        for (Map.Entry<String, Boolean> e : Labels.KIND_GLASS.entrySet()) {
            if (e.getValue()) {
                glass.add(e.getKey());
            }
        }
        return Docs.of("title", "Pallet status", "deck", Docs.num(Docs.map(project, "pallet_settings"), "deck_height_cm", 0), "colors", colors,
                "labels", labels, "glass", glass);
    }

    /**
     * Why a size measured on the phone cannot be recorded for this move; null when it can. A
     * measurement belongs to one finished pallet that stands there to be measured: {@code kind}
     * is what the pallet is now ({@link Labels#showKind}), {@code top} the pallet banded on it.
     */
    public static String measureRefusal(String label, String kind, String top) {
        if ("loaded".equals(kind)) {
            return label + " is recorded as loaded. A pallet is measured before it is loaded.";
        }
        if ("loose".equals(kind)) {
            return label + " is loose freight: its size is the size in the freight list, for every piece of that line. Change it in Freight on the desktop.";
        }
        if ("consolidated".equals(kind)) {
            return label + " does not exist yet: it is the result of a consolidation that is not carried out. There is nothing to measure.";
        }
        if ("forecast".equals(kind)) {
            return label + " is not built yet: there is nothing to measure.";
        }
        if ("in_packing".equals(kind)) {
            return label + " is still in packing. Measure it when it is finished and marked as packed.";
        }
        if (top != null) {
            return label + " goes in with " + top + " banded on top, as one stack. A measurement belongs to one pallet: "
                    + "measure the two before they are banded, in Pallets on the desktop.";
        }
        return "ready".equals(kind) ? null : label + " cannot be measured from the phone.";
    }

    /** What the three kinds of stack are called (the words of the Load Planner's list); null for none. */
    public static String stackText(Map<String, Object> u) {
        Object stack = u.get("stack");
        if ("unverified".equals(stack)) {
            return "UNVERIFIED stack";
        }
        if ("forecast".equals(stack)) {
            return "Forecast stack";
        }
        if ("verified".equals(stack) && "upper".equals(u.get("tier"))) {
            return "Verified stack";
        }
        return null;
    }

    /** What goes in with this move, in two or three words. */
    static String typeText(Map<String, Object> u, Map<String, Object> top) {
        if (Vals.truthy(u, "loose")) {
            return "Loose freight";
        }
        if (top != null) {
            return "Banded stack of two pallets";
        }
        return Vals.truthy(u, "on") ? "Pallet, stacked" : "Pallet";
    }

    private static Map<String, Object> step(LoadingModel.Sequence seq, Map<String, Object> u, Map<String, Object> top, List<Map<String, Object>> pallets,
            Double trailerWidth, String lengthUnit, String weightUnit) {
        Map<String, Object> s = new LinkedHashMap<>();
        String label = Vals.str(u, "label");
        s.put("n", (long) seq.numberOf(u));
        s.put("label", label);
        s.put("title", seq.stepTitle(u));
        s.put("state", seq.stepState(u));
        s.put("ready", !seq.waiting(u));
        s.put("head", seq.panelHead(u));
        s.put("type", typeText(u, top));
        s.put("kind", seq.kindLine(u));
        String shown = Labels.showKind(u, seq.kinds().get(label));
        s.put("kind_key", shown);
        if (top != null) {
            s.put("top", Vals.str(top, "label"));
            s.put("with", "with " + Vals.str(top, "label") + " banded on top: one stack, one move");
        }
        s.put("position", Labels.positionText(u, lengthUnit));
        Double y = Docs.num(u, "y");
        Double w = Docs.num(u, "w");
        if (trailerWidth != null && y != null && w != null) {
            s.put("right", Units.formatLength(Math.max(0, trailerWidth - y - w), lengthUnit) + " from the right wall");
        }
        if (Vals.truthy(u, "on")) {
            s.put("on", Vals.text(u.get("on")));
        }
        s.put("dims", seq.dimsLine(u, lengthUnit));
        s.put("gross", seq.grossLine(u, weightUnit));
        s.put("line", seq.stepLine(u));
        if (Vals.truthy(u, "under") && top == null) {
            s.put("carries", "Carries " + Vals.text(u.get("under")) + " on top later.");
        }
        String stack = stackText(u);
        if (stack == null && top != null) {
            stack = stackText(top);
        }
        if (stack != null) {
            Object raw = u.get("stack") != null ? u.get("stack") : top == null ? null : top.get("stack");
            s.put("stack", raw);
            s.put("stack_text", stack);
        }
        List<Object> warnings = new ArrayList<>();
        for (String text : Vals.texts(u, "warnings")) {
            warnings.add(Docs.of("text", text, "tone", LoadingModel.warningTone(text).name().toLowerCase(java.util.Locale.ROOT)));
        }
        s.put("warnings", warnings);
        s.put("box", box(u, seq.isLoaded(u) ? loadedAt(pallets, label) : null));
        if (top != null) {
            s.put("top_box", box(top, seq.isLoaded(top) ? loadedAt(pallets, Vals.str(top, "label")) : null));
        }
        if (Vals.truthy(u, "loose")) {
            s.put("loose", true);
        }
        // measuring with the camera: what the plan has for it now, and whether a measurement can be recorded for it
        Double pl = Docs.num(u, "l");
        Double pw = Docs.num(u, "w");
        Double ph = Docs.num(u, "h");
        if (pl != null && pw != null && ph != null) {
            s.put("size_cm", Docs.of("l", pl, "w", pw, "h", ph));
        }
        if (Docs.num(u, "gross_kg") != null) {
            s.put("gross_kg", Docs.num(u, "gross_kg"));
        }
        String no = measureRefusal(label, shown, top == null ? null : Vals.str(top, "label"));
        s.put("measure", no == null);
        if (no != null) {
            s.put("measure_no", no);
        }
        // the upper pallet of a stack nobody verified is drawn in a colour of its own, as in the window
        if ("unverified".equals(u.get("stack")) && "upper".equals(u.get("tier"))) {
            s.put("unverified", true);
        }
        if (top != null && "unverified".equals(top.get("stack")) && "upper".equals(top.get("tier"))) {
            s.put("top_unverified", true);
        }
        // may a problem with it be reported: the rule of "Cannot load it" in Loading Mode
        s.put("reportable", seq.mayGoElsewhere(u));
        return s;
    }

    /** Where a loaded pallet was recorded; null when the record holds no place. */
    private static Map<String, Object> loadedAt(List<Map<String, Object>> pallets, String label) {
        for (Map<String, Object> p : pallets) {
            if (label.equals(Vals.str(p, "label"))) {
                Map<String, Object> at = Docs.map(p, "loaded");
                return at != null && Docs.num(at, "x") != null && Docs.num(at, "l") != null ? at : null;
            }
        }
        return null;
    }

    /** The box of a unit in cm: where it was recorded when it is loaded, else where the plan puts it. */
    private static Map<String, Object> box(Map<String, Object> planned, Map<String, Object> recorded) {
        Map<String, Object> from = recorded != null ? recorded : planned;
        Map<String, Object> b = new LinkedHashMap<>();
        for (String k : List.of("x", "y", "z", "l", "w", "h")) {
            Double v = Docs.num(from, k);
            if (v == null) {
                return null;
            }
            b.put(k, v);
        }
        return b;
    }

    // ------------------------------------------------------------------ airbags

    /**
     * Does a unit stand next to an airbag: its footprint lies directly at one of the four sides of the bag's,
     * closer than {@code reach} (the smallest gap that gets a bag: what is nearer than that counts as touching).
     */
    static boolean nextTo(Map<String, Object> bag, Map<String, Object> unit, double reach) {
        double bx = Vals.num(bag, "x");
        double by = Vals.num(bag, "y");
        double bl = Vals.num(bag, "length");
        double bw = Vals.num(bag, "width");
        double ux = Vals.num(unit, "x");
        double uy = Vals.num(unit, "y");
        double ul = Vals.num(unit, "l");
        double uw = Vals.num(unit, "w");
        double eps = 0.01;
        boolean alongX = ux < bx + bl - eps && ux + ul > bx + eps;
        boolean alongY = uy < by + bw - eps && uy + uw > by + eps;
        boolean nearX = ux < bx + bl + reach && ux + ul > bx - reach;
        boolean nearY = uy < by + bw + reach && uy + uw > by - reach;
        return (alongX && nearY) || (alongY && nearX);
    }

    /**
     * The airbags for the loader. Each bag names the moves next to its gap ({@code moves}); it is
     * {@code due} once all of them are confirmed loaded, and {@code after} is the last of them in
     * the order of the plan. A bag with nothing of the plan next to it waits for the whole load.
     */
    private static Map<String, Object> airbags(LoadingModel.Sequence seq, Map<String, Object> doc, String lengthUnit) {
        double reach = Docs.num(Docs.map(doc, "options"), "min_gap_cm", 10.0);
        List<Object> bags = new ArrayList<>();
        long due = 0;
        for (Map<String, Object> bag : Docs.maps(doc, "bags")) {
            long after = 0;
            boolean all = true;
            boolean any = false;
            List<Object> moves = new ArrayList<>();
            for (Map<String, Object> u : seq.placed()) {
                if (!nextTo(bag, u, reach)) {
                    continue;
                }
                any = true;
                Integer move = seq.pick(Vals.str(u, "label"));
                if (move != null && !moves.contains((long) move)) {
                    moves.add((long) move);
                }
                after = Math.max(after, move == null ? 0 : move);
                all &= seq.isLoaded(u);
            }
            if (!any) {
                // nothing of the plan stands at it: it waits for the whole load
                after = seq.total();
                all = seq.next() == null;
            }
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("id", Vals.str(bag, "id"));
            b.put("where", PlannerModel.airbagWhere(bag));
            b.put("line", PlannerModel.airbagLine(bag, lengthUnit));
            b.put("moves", moves);
            b.put("after", after);
            b.put("due", all);
            b.put("box", Docs.of("x", Docs.num(bag, "x"), "y", Docs.num(bag, "y"), "z", Docs.num(bag, "z"), "l", Docs.num(bag, "length"),
                    "w", Docs.num(bag, "width"), "h", Docs.num(bag, "height")));
            bags.add(b);
            due += all ? 1 : 0;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", (long) bags.size());
        out.put("due", due);
        out.put("total", Format.plural(bags.size(), "airbag") + " · " + PlannerModel.airbagVolume(Docs.num(doc, "volume_m3"), lengthUnit) + " in total");
        String large = PlannerModel.airbagLarge(doc);
        if (large != null) {
            out.put("large", large);
        }
        out.put("note", PlannerModel.AIRBAG_NOTE);
        out.put("rule", AIRBAG_RULE);
        out.put("color", Labels.AIRBAG_COLOR);
        out.put("bags", bags);
        return out;
    }

    // ------------------------------------------------------------------ version

    /** The document with its {@code version}: a short text that is another one whenever anything in the document is. */
    static Map<String, Object> versioned(Map<String, Object> doc) {
        doc.remove("version");
        String text = Js.stringify(doc);
        String version;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", hash[i] & 0xff));
            }
            version = sb.toString();
        } catch (NoSuchAlgorithmException e) {
            version = Integer.toHexString(text.hashCode());
        }
        doc.put("version", version);
        return doc;
    }
}
