package com.warehousecube.ui.wh;

import com.warehousecube.ui.kit.Tone;
import com.warehousecube.ui.lib.Docs;
import com.warehousecube.ui.lib.Format;
import com.warehousecube.ui.lib.Units;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The rules and the words of Loading Mode, apart from its controls. */
public final class LoadingModel {
    private LoadingModel() {
    }

    /** What the pallet records say: the loaded pallets, the label each code stands for, the pallets that are packed. */
    public record State(Map<String, Map<String, Object>> loaded, Map<String, String> byCode, Set<String> packed) {
    }

    public static State state(List<Map<String, Object>> pallets, Map<String, Object> plan) {
        Map<String, Map<String, Object>> loaded = new LinkedHashMap<>();
        Map<String, String> byCode = new LinkedHashMap<>();
        Set<String> packed = new HashSet<>();
        for (Map<String, Object> p : pallets) {
            String label = Vals.str(p, "label");
            if (Vals.truthy(p, "loaded")) {
                loaded.put(Vals.key(label), p);
            }
            byCode.put(Vals.key(label), label);
            if (Vals.truthy(p, "barcode")) {
                byCode.put(Vals.key(Vals.str(p, "barcode")), label);
            }
            if ("packed".equals(p.get("packing_status")) && !Vals.truthy(p, "exception")) {
                packed.add(Vals.key(label));
            }
        }
        // a pallet the plan shows as it will be after a consolidation is not that pallet yet
        for (Map<String, Object> u : Docs.maps(plan, "units")) {
            if (Vals.truthy(u, "consolidation") || Vals.truthy(u, "loose")) {
                packed.remove(Vals.key(Vals.str(u, "label")));
            }
        }
        return new State(loaded, byCode, packed);
    }

    /** The label a scanned or typed code stands for; null when no pallet has it. */
    public static String labelOf(State state, String scanned) {
        return state.byCode().get(Vals.key(scanned));
    }

    /**
     * The loading of one approved plan as it stands: one entry per move. A stack built and
     * banded before loading goes in as one, so its upper pallet is not a step of its own.
     */
    public static final class Sequence {
        private final Map<String, Object> record;
        private final State state;
        private final List<Map<String, Object>> placed;
        private final List<Map<String, Object>> steps;
        private final Map<String, Object> next;

        Sequence(Map<String, Object> record, State state) {
            this.record = record;
            this.state = state;
            placed = new ArrayList<>(Docs.filter(Docs.maps(record, "units"), u -> Vals.truthy(u, "placed")));
            placed.sort(Comparator.comparingDouble(u -> Docs.num(u, "step", 0)));
            steps = Docs.filter(placed, u -> !(Vals.truthy(u, "built") && "upper".equals(u.get("tier"))));
            Map<String, Object> first = null;
            for (Map<String, Object> u : steps) {
                if (!isLoaded(u)) {
                    first = u;
                    break;
                }
            }
            next = first;
        }

        public State state() {
            return state;
        }

        public List<Map<String, Object>> placed() {
            return placed;
        }

        public List<Map<String, Object>> steps() {
            return steps;
        }

        public int total() {
            return steps.size();
        }

        /** The first move that is not confirmed; null when all are. */
        public Map<String, Object> next() {
            return next;
        }

        /** The pallet banded on top of this one, loaded with it in one move; null when it goes in alone. */
        public Map<String, Object> topOf(Map<String, Object> u) {
            if (u == null || !Vals.truthy(u, "built") || !Vals.truthy(u, "under")) {
                return null;
            }
            for (Map<String, Object> x : placed) {
                if (Vals.str(x, "label").equals(Vals.str(u, "under")) && Vals.truthy(x, "built")) {
                    return x;
                }
            }
            return null;
        }

        public int numberOf(Map<String, Object> u) {
            for (int i = 0; i < steps.size(); i++) {
                if (steps.get(i) == u) {
                    return i + 1;
                }
            }
            return 0;
        }

        public boolean isLoaded(Map<String, Object> u) {
            return state.loaded().containsKey(Vals.key(Vals.str(u, "label")));
        }

        public boolean isPacked(Map<String, Object> u) {
            return state.packed().contains(Vals.key(Vals.str(u, "label")));
        }

        /** The move looked at: null follows the loading. */
        public Map<String, Object> viewed(Integer at) {
            if (at == null || at <= 0) {
                return null;
            }
            int i = Math.min(at, total()) - 1;
            return i >= 0 && i < steps.size() ? steps.get(i) : null;
        }

        /** The move the panel is about: the one looked at, else the next to load. */
        public Map<String, Object> current(Integer at) {
            Map<String, Object> viewed = viewed(at);
            return viewed != null ? viewed : next;
        }

        /** The step the slider goes to for a picked pallet: an upper pallet of a banded stack leads to the stack's move; null for none. */
        public Integer pick(String label) {
            if (label == null) {
                return null;
            }
            String of = label;
            for (Map<String, Object> u : placed) {
                if (label.equals(Vals.str(u, "label")) && Vals.truthy(u, "built") && "upper".equals(u.get("tier"))) {
                    if (u.get("on") != null) {
                        of = Vals.text(u.get("on"));
                    }
                    break;
                }
            }
            for (int i = 0; i < steps.size(); i++) {
                if (of.equals(Vals.str(steps.get(i), "label"))) {
                    return i + 1;
                }
            }
            return null;
        }

        /** How each unit is drawn while loading goes on. */
        public Map<String, String> kinds() {
            Map<String, String> out = new LinkedHashMap<>();
            for (Map<String, Object> u : Docs.maps(record, "units")) {
                String kind = Vals.str(u, "kind");
                out.put(Vals.str(u, "label"), isLoaded(u) ? "loaded" : "loaded".equals(kind) ? "ready" : "ready".equals(kind) && !isPacked(u) ? "in_packing" : kind);
            }
            return out;
        }

        /** How many moves are confirmed. */
        public int done() {
            int n = 0;
            for (Map<String, Object> u : steps) {
                if (isLoaded(u)) {
                    n++;
                }
            }
            return n;
        }

        /** The number of moves the trailer view shows: 0 is the empty truck. */
        public int shown(Integer at) {
            return Math.max(0, Math.min(at != null ? at : done(), total()));
        }

        /** The step of the plan up to which the trailer is drawn. */
        public double shownStep(Integer at) {
            int shown = shown(at);
            if (shown <= 0) {
                return 0;
            }
            Map<String, Object> u = steps.get(shown - 1);
            Map<String, Object> top = topOf(u);
            return Math.max(Docs.num(u, "step", 0), top == null ? 0 : Docs.num(top, "step", 0));
        }

        /** The moves that are real: not positions reserved for freight that is not ready. */
        public int realSteps() {
            int n = 0;
            for (Map<String, Object> u : steps) {
                if (!Vals.truthy(u, "forecast") || isLoaded(u)) {
                    n++;
                }
            }
            return n;
        }

        public boolean nextReady() {
            return next != null && !Vals.truthy(next, "forecast") && isPacked(next);
        }

        /** Is a move not loaded and not loadable yet. */
        public boolean waiting(Map<String, Object> u) {
            return !isLoaded(u) && (Vals.truthy(u, "forecast") || !isPacked(u));
        }

        /** "loaded", "next", "waiting" or "todo". */
        public String stepState(Map<String, Object> u) {
            return isLoaded(u) ? "loaded" : u == next ? "next" : waiting(u) ? "waiting" : "todo";
        }

        public String stepTitle(Map<String, Object> u) {
            Map<String, Object> top = topOf(u);
            return Vals.str(u, "label") + (top != null ? " + " + Vals.str(top, "label") : "");
        }

        public String stepLine(Map<String, Object> u) {
            String destination = Vals.str(u, "destination");
            return (topOf(u) != null ? "banded stack of two, one move" : Vals.truthy(u, "on") ? "on top of " + Vals.text(u.get("on")) : "floor") + " · "
                    + (destination.isEmpty() ? "no destination" : destination);
        }

        public String progressTail() {
            int reserved = steps.size() - realSteps();
            return " of " + realSteps() + " moves confirmed loaded" + (reserved > 0 ? " · " + reserved + " positions reserved for freight that is not ready" : "");
        }

        public String shownText(Integer at) {
            int shown = shown(at);
            return shown == 0 ? "Empty truck" : "Step " + shown + " of " + total();
        }

        /** The small line above the label of the panel. */
        public String panelHead(Map<String, Object> current) {
            return (isLoaded(current) ? "Loaded" : current == next ? "Load now" : "Selected") + " · step " + numberOf(current) + " of " + steps.size();
        }

        public String dimsLine(Map<String, Object> current, String lengthUnit) {
            Map<String, Object> riding = topOf(current);
            double h = Docs.num(current, "h", 0) + (riding == null ? 0 : Docs.num(riding, "h", 0));
            return (Vals.truthy(current, "rotated") ? "Turn it a quarter: " : "Straight in: ")
                    + Units.formatDims(Docs.num(current, "l"), Docs.num(current, "w"), h, lengthUnit) + " (length along the trailer × width × height"
                    + (riding != null ? " of the stack" : "") + ")";
        }

        public String grossLine(Map<String, Object> current, String weightUnit) {
            Map<String, Object> riding = topOf(current);
            Double gross = Docs.num(current, "gross_kg");
            if (riding != null) {
                Double other = Docs.num(riding, "gross_kg");
                gross = gross == null || other == null ? null : Double.valueOf(gross + other);
            }
            String destination = Vals.str(current, "destination");
            return "Gross weight: " + Labels.grossText(gross, weightUnit) + " · "
                    + Format.plural(Vals.num(current, "boxes") + (riding == null ? 0 : Vals.num(riding, "boxes")), "box", "boxes")
                    + (destination.isEmpty() ? "" : " · " + destination);
        }

        public String kindLine(Map<String, Object> current) {
            if (Vals.truthy(current, "loose")) {
                List<Map<String, Object>> contents = Docs.maps(current, "contents");
                Map<String, Object> first = contents.isEmpty() ? null : contents.get(0);
                return "Loose freight, not on a pallet: " + (first == null || first.get("sku") == null ? "" : Vals.text(first.get("sku"))) + " "
                        + (first == null || first.get("name") == null ? "" : Vals.text(first.get("name")));
            }
            if (Vals.truthy(current, "consolidation")) {
                return "After consolidation: this pallet is not built yet";
            }
            String kind = kinds().get(Vals.str(current, "label"));
            return Labels.KIND_LABEL.get(kind != null ? kind : Vals.str(current, "kind"));
        }

        public String confirmText() {
            Map<String, Object> top = topOf(next);
            return Vals.str(next, "label") + (top != null ? " + " + Vals.str(top, "label") : "") + " " + (top != null ? "are" : "is") + " loaded as shown";
        }

        /** May another position be recorded for this move: it is not loaded, packed and no forecast. */
        public boolean mayGoElsewhere(Map<String, Object> current) {
            return current != null && !isLoaded(current) && isPacked(current) && !Vals.truthy(current, "forecast");
        }

        /** The loaded pallets that stand on the floor: another pallet can be recorded on top of them. */
        public List<String> floorLoaded() {
            List<String> out = new ArrayList<>();
            for (Map<String, Object> p : state.loaded().values()) {
                Map<String, Object> loaded = Docs.map(p, "loaded");
                if (loaded != null && Docs.num(loaded, "z", 0) < 0.01) {
                    out.add(Vals.str(p, "label"));
                }
            }
            return out;
        }
    }

    public static Sequence sequence(Map<String, Object> record, List<Map<String, Object>> pallets) {
        return new Sequence(record, state(pallets, record));
    }

    /** The pallet that was loaded last; null when none is loaded. */
    public static Map<String, Object> lastLoaded(List<Map<String, Object>> pallets) {
        Map<String, Object> last = null;
        double seq = 0;
        for (Map<String, Object> p : pallets) {
            if (!Vals.truthy(p, "loaded")) {
                continue;
            }
            double s = Docs.num(Docs.map(p, "loaded"), "seq", 0);
            if (last == null || s > seq) {
                last = p;
                seq = s;
            }
        }
        return last;
    }

    public static Tone warningTone(String warning) {
        return warning.startsWith("UNVERIFIED") ? Tone.DANGER : Tone.WARNING;
    }

    /** What a scan leads to. */
    public enum ScanKind {
        /** No pallet has this code: the backend is asked and says why. */
        UNKNOWN,
        /** A pallet of the sequence that is not the next: it is shown, and the backend refuses it. */
        OUT_OF_ORDER,
        /** The pallet is confirmed. */
        CONFIRM
    }

    public record Scan(ScanKind kind, String label) {
    }

    public static Scan scan(Sequence seq, String typed) {
        String label = labelOf(seq.state(), typed);
        if (label == null) {
            return new Scan(ScanKind.UNKNOWN, typed);
        }
        Map<String, Object> unit = null;
        for (Map<String, Object> u : seq.steps()) {
            if (label.equals(Vals.str(u, "label"))) {
                unit = u;
                break;
            }
        }
        if (unit != null && seq.next() != null && !Vals.str(unit, "label").equals(Vals.str(seq.next(), "label"))) {
            return new Scan(ScanKind.OUT_OF_ORDER, label);
        }
        return new Scan(ScanKind.CONFIRM, label);
    }

    /** The action that records a pallet at another place than planned. */
    public static Map<String, Object> actualAction(String label, Double x, Double y, boolean rotated, String on) {
        return Docs.of("type", "confirm_load", "label", label, "actual", Docs.of("x_cm", x, "y_cm", y, "rotated", rotated, "on", on));
    }

    public static String reviewText(Map<String, Object> review) {
        List<String> reasons = Vals.texts(review, "reasons");
        return String.join(" ", reasons.subList(0, Math.min(3, reasons.size())));
    }
}
