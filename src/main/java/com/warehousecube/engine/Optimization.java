package com.warehousecube.engine;

import java.util.ArrayList;
import java.util.List;

/** Everything one planning run produced. */
public final class Optimization {
    public PackResult best;
    /** Ranked for the chosen mode, best first (includes {@code best}). */
    public List<PackResult> alternatives;
    public String mode;
    public PackOptions options;
    public int variantsTotal;
    public int variantsRun;
    public double elapsed;
    public List<String> notes = new ArrayList<>();

    public Optimization(PackResult best, List<PackResult> alternatives, String mode, PackOptions options) {
        this.best = best;
        this.alternatives = alternatives;
        this.mode = mode;
        this.options = options;
    }

    public Optimization(PackResult best, List<PackResult> alternatives, String mode, PackOptions options,
                        int variantsTotal, int variantsRun, double elapsed, List<String> notes) {
        this(best, alternatives, mode, options);
        this.variantsTotal = variantsTotal;
        this.variantsRun = variantsRun;
        this.elapsed = elapsed;
        this.notes = notes;
    }

    /** A copy that shares the lists and results of this one. */
    public Optimization copy() {
        return new Optimization(best, alternatives, mode, options, variantsTotal, variantsRun, elapsed, notes);
    }

    public Optimization withBest(PackResult v) {
        Optimization o = copy();
        o.best = v;
        return o;
    }

    public Optimization withAlternatives(List<PackResult> v) {
        Optimization o = copy();
        o.alternatives = v;
        return o;
    }

    public Optimization withMode(String v) {
        Optimization o = copy();
        o.mode = v;
        return o;
    }

    public Optimization withOptions(PackOptions v) {
        Optimization o = copy();
        o.options = v;
        return o;
    }

    public Optimization withVariantsTotal(int v) {
        Optimization o = copy();
        o.variantsTotal = v;
        return o;
    }

    public Optimization withVariantsRun(int v) {
        Optimization o = copy();
        o.variantsRun = v;
        return o;
    }

    public Optimization withElapsed(double v) {
        Optimization o = copy();
        o.elapsed = v;
        return o;
    }

    public Optimization withNotes(List<String> v) {
        Optimization o = copy();
        o.notes = v;
        return o;
    }
}
