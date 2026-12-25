package com.warehousecube.engine;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Rules and objective for one planning run.
 *
 * <p>{@code new PackOptions()} gives the defaults. Options with other values are made with
 * {@link #builder()} or the {@code with...} methods; both check the values and refuse invalid
 * ones with an {@link IllegalArgumentException}. Fields changed directly are checked only when
 * {@link #validate()} is called.
 */
public final class PackOptions {

    /** Key of the stacking matrix: may freight of category {@code upper} rest on category {@code lower}? */
    public record StackKey(String lower, String upper) {
    }

    /** A stretch of the trailer: from and to, in cm from the front wall. */
    public record Span(double from, double to) {
    }

    public String mode = "balanced";
    /** Share of the base that must rest on freight below. */
    public double minSupport = 0.75;
    /** The middle of the base must be over what holds it up. */
    public boolean requireCenteredSupport = true;
    /** Every step needs a clear straight path from the doors. */
    public boolean enforceAccess = true;
    /** How far a loader may reach over product (cm). Null = not limited. */
    public Double reachLimit = 60.0;
    /** Clear floor a loader needs to stand in (cm). */
    public double walkWidth = 60.0;
    /** A unit may weigh at most this many times each unit it rests on. Null = no guard. */
    public Double weightGuardRatio = 1.5;
    /** Wanted centre of gravity along the trailer (share of its length). */
    public double cogTarget = 0.5;
    /** Null: only in "delivery_stop" mode. */
    public Boolean enforceStopOrder;
    /** Seconds available for trying variants. */
    public double timeLimit = 10.0;
    public int maxAlternatives = 5;
    /** Restrict the item orderings that are tried. */
    public List<String> strategies;
    /** Free-standing stack: height may be this many times its base (reported, not enforced). */
    public double tipFreeRatio = 2.0;
    /** Stack held on one side (reported, not enforced). */
    public double tipLeanRatio = 4.0;
    /** (lower category, upper category) -> may the upper rest directly on the lower? "*" = any. */
    public Map<StackKey, Boolean> stackMatrix = new LinkedHashMap<>();
    public List<Segregation> segregation = List.of();
    /** name -> (from, to) cm from the front wall */
    public Map<String, Span> zones = new LinkedHashMap<>();
    /** category -> zone (an item's own zone wins) */
    public Map<String, String> categoryZones = new LinkedHashMap<>();
    /** category -> equipment it may ride in */
    public Map<String, List<String>> equipmentRules = new LinkedHashMap<>();
    /** Every unit of a group goes on this trailer, or none of it does. */
    public boolean keepGroups = false;
    /** Groups that may be split all the same (someone allowed it). */
    public Set<String> splitGroups = Set.of();
    public List<ProductSet> sets = List.of();
    public HandlingRates handling = new HandlingRates();

    /** The default rules. */
    public PackOptions() {
    }

    public static Builder builder() {
        return new Builder(new PackOptions());
    }

    /** A builder that starts from these options. */
    public Builder toBuilder() {
        return new Builder(copy());
    }

    /** Collects values; {@link #build()} checks them all at once. */
    public static final class Builder {
        private PackOptions o;

        private Builder(PackOptions o) {
            this.o = o;
        }

        public Builder mode(String v) {
            o.mode = v;
            return this;
        }

        public Builder minSupport(double v) {
            o.minSupport = v;
            return this;
        }

        public Builder requireCenteredSupport(boolean v) {
            o.requireCenteredSupport = v;
            return this;
        }

        public Builder enforceAccess(boolean v) {
            o.enforceAccess = v;
            return this;
        }

        public Builder reachLimit(Double v) {
            o.reachLimit = v;
            return this;
        }

        public Builder walkWidth(double v) {
            o.walkWidth = v;
            return this;
        }

        public Builder weightGuardRatio(Double v) {
            o.weightGuardRatio = v;
            return this;
        }

        public Builder cogTarget(double v) {
            o.cogTarget = v;
            return this;
        }

        public Builder enforceStopOrder(Boolean v) {
            o.enforceStopOrder = v;
            return this;
        }

        public Builder timeLimit(double v) {
            o.timeLimit = v;
            return this;
        }

        public Builder maxAlternatives(int v) {
            o.maxAlternatives = v;
            return this;
        }

        public Builder strategies(List<String> v) {
            o.strategies = v;
            return this;
        }

        public Builder tipFreeRatio(double v) {
            o.tipFreeRatio = v;
            return this;
        }

        public Builder tipLeanRatio(double v) {
            o.tipLeanRatio = v;
            return this;
        }

        public Builder stackMatrix(Map<StackKey, Boolean> v) {
            o.stackMatrix = v;
            return this;
        }

        public Builder segregation(List<Segregation> v) {
            o.segregation = v;
            return this;
        }

        public Builder zones(Map<String, Span> v) {
            o.zones = v;
            return this;
        }

        public Builder categoryZones(Map<String, String> v) {
            o.categoryZones = v;
            return this;
        }

        public Builder equipmentRules(Map<String, List<String>> v) {
            o.equipmentRules = v;
            return this;
        }

        public Builder keepGroups(boolean v) {
            o.keepGroups = v;
            return this;
        }

        public Builder splitGroups(Set<String> v) {
            o.splitGroups = v;
            return this;
        }

        public Builder sets(List<ProductSet> v) {
            o.sets = v;
            return this;
        }

        public Builder handling(HandlingRates v) {
            o.handling = v;
            return this;
        }

        public PackOptions build() {
            PackOptions out = o.copy();
            out.validate();
            return out;
        }
    }

    /** Refuses values that make no sense, with the reason. */
    public void validate() {
        if (!Models.MODES.contains(mode)) {
            throw new IllegalArgumentException("Unknown optimization mode '" + mode + "'. Expected one of "
                    + Models.quotedTuple(Models.MODES) + ".");
        }
        if (!(0.0 < minSupport && minSupport <= 1.0)) {
            throw new IllegalArgumentException("min_support must be greater than 0 and at most 1.");
        }
        if (reachLimit != null && reachLimit < 0) {
            throw new IllegalArgumentException("reach_limit cannot be negative.");
        }
        if (weightGuardRatio != null && weightGuardRatio <= 0) {
            throw new IllegalArgumentException("weight_guard_ratio must be positive.");
        }
        if (!(0.0 <= cogTarget && cogTarget <= 1.0)) {
            throw new IllegalArgumentException("cog_target must be between 0 and 1.");
        }
        for (Segregation rule : segregation) {
            if (!"trailer".equals(rule.kind()) && !"distance".equals(rule.kind())) {
                throw new IllegalArgumentException("Unknown segregation kind " + Models.quoted(rule.kind()) + ".");
            }
            if (rule.distance() < 0) {
                throw new IllegalArgumentException("A separation distance cannot be negative.");
            }
        }
        for (Map.Entry<String, Span> e : zones.entrySet()) {
            double start = e.getValue().from();
            double end = e.getValue().to();
            if (!(0 <= start && start < end)) {
                throw new IllegalArgumentException("Loading zone " + Models.quoted(e.getKey())
                        + " must run from a smaller to a larger distance.");
            }
        }
        Set<String> inASet = new HashSet<>();
        for (ProductSet s : sets) {
            boolean short_ = s.parts().isEmpty();
            for (ProductSet.Part part : s.parts()) {
                if (part.units() < 1) {
                    short_ = true;
                }
            }
            if (short_) {
                throw new IllegalArgumentException("Product set " + Models.quoted(s.name())
                        + " needs at least one item, each with a quantity of 1 or more.");
            }
            Set<String> ids = new HashSet<>();
            boolean shared = false;
            for (ProductSet.Part part : s.parts()) {
                ids.add(part.itemId());
                if (inASet.contains(part.itemId())) {
                    shared = true;
                }
            }
            if (ids.size() != s.parts().size() || shared) {
                throw new IllegalArgumentException("Product set " + Models.quoted(s.name())
                        + ": an item can be part of one set only, and once.");
            }
            inASet.addAll(ids);
        }
    }

    /** Is any plan-wide stacking, segregation or zone rule in force? */
    public boolean hasRules() {
        return !stackMatrix.isEmpty() || !segregation.isEmpty() || !zones.isEmpty() || !equipmentRules.isEmpty();
    }

    /**
     * May freight of category {@code upper} rest directly on freight of category {@code lower}?
     * The most specific rule wins; with no rule it may.
     */
    public boolean mayStack(String lower, String upper) {
        Map<StackKey, Boolean> m = stackMatrix;
        if (m.isEmpty()) {
            return true;
        }
        Boolean v = m.get(new StackKey(lower, upper));
        if (v == null) {
            v = m.get(new StackKey(lower, Models.ANY));
        }
        if (v == null) {
            v = m.get(new StackKey(Models.ANY, upper));
        }
        if (v == null) {
            v = m.get(new StackKey(Models.ANY, Models.ANY));
        }
        return v == null || v;
    }

    /** The loading zone an item belongs in: its own, else the zone of its category, else "". */
    public String zoneOf(ItemType item) {
        if (item.zone != null && !item.zone.isEmpty()) {
            return item.zone;
        }
        return categoryZones.getOrDefault(item.category, "");
    }

    public boolean stopOrder() {
        if (enforceStopOrder == null) {
            return mode.equals("delivery_stop");
        }
        return enforceStopOrder;
    }

    /** The rules of the first engine version: geometry and 75% support only. */
    public static PackOptions legacy() {
        return builder().mode("max_volume").requireCenteredSupport(false).enforceAccess(false).reachLimit(null)
                .weightGuardRatio(null).build();
    }

    /** A copy with the same values (maps and lists are shared). */
    public PackOptions copy() {
        PackOptions o = new PackOptions();
        o.mode = mode;
        o.minSupport = minSupport;
        o.requireCenteredSupport = requireCenteredSupport;
        o.enforceAccess = enforceAccess;
        o.reachLimit = reachLimit;
        o.walkWidth = walkWidth;
        o.weightGuardRatio = weightGuardRatio;
        o.cogTarget = cogTarget;
        o.enforceStopOrder = enforceStopOrder;
        o.timeLimit = timeLimit;
        o.maxAlternatives = maxAlternatives;
        o.strategies = strategies;
        o.tipFreeRatio = tipFreeRatio;
        o.tipLeanRatio = tipLeanRatio;
        o.stackMatrix = stackMatrix;
        o.segregation = segregation;
        o.zones = zones;
        o.categoryZones = categoryZones;
        o.equipmentRules = equipmentRules;
        o.keepGroups = keepGroups;
        o.splitGroups = splitGroups;
        o.sets = sets;
        o.handling = handling;
        return o;
    }

    public PackOptions withMode(String v) {
        PackOptions o = copy();
        o.mode = v;
        o.validate();
        return o;
    }

    public PackOptions withMinSupport(double v) {
        PackOptions o = copy();
        o.minSupport = v;
        o.validate();
        return o;
    }

    public PackOptions withRequireCenteredSupport(boolean v) {
        PackOptions o = copy();
        o.requireCenteredSupport = v;
        o.validate();
        return o;
    }

    public PackOptions withEnforceAccess(boolean v) {
        PackOptions o = copy();
        o.enforceAccess = v;
        o.validate();
        return o;
    }

    public PackOptions withReachLimit(Double v) {
        PackOptions o = copy();
        o.reachLimit = v;
        o.validate();
        return o;
    }

    public PackOptions withWalkWidth(double v) {
        PackOptions o = copy();
        o.walkWidth = v;
        o.validate();
        return o;
    }

    public PackOptions withWeightGuardRatio(Double v) {
        PackOptions o = copy();
        o.weightGuardRatio = v;
        o.validate();
        return o;
    }

    public PackOptions withCogTarget(double v) {
        PackOptions o = copy();
        o.cogTarget = v;
        o.validate();
        return o;
    }

    public PackOptions withEnforceStopOrder(Boolean v) {
        PackOptions o = copy();
        o.enforceStopOrder = v;
        o.validate();
        return o;
    }

    public PackOptions withTimeLimit(double v) {
        PackOptions o = copy();
        o.timeLimit = v;
        o.validate();
        return o;
    }

    public PackOptions withMaxAlternatives(int v) {
        PackOptions o = copy();
        o.maxAlternatives = v;
        o.validate();
        return o;
    }

    public PackOptions withStrategies(List<String> v) {
        PackOptions o = copy();
        o.strategies = v;
        o.validate();
        return o;
    }

    public PackOptions withTipFreeRatio(double v) {
        PackOptions o = copy();
        o.tipFreeRatio = v;
        o.validate();
        return o;
    }

    public PackOptions withTipLeanRatio(double v) {
        PackOptions o = copy();
        o.tipLeanRatio = v;
        o.validate();
        return o;
    }

    public PackOptions withStackMatrix(Map<StackKey, Boolean> v) {
        PackOptions o = copy();
        o.stackMatrix = v;
        o.validate();
        return o;
    }

    public PackOptions withSegregation(List<Segregation> v) {
        PackOptions o = copy();
        o.segregation = v;
        o.validate();
        return o;
    }

    public PackOptions withZones(Map<String, Span> v) {
        PackOptions o = copy();
        o.zones = v;
        o.validate();
        return o;
    }

    public PackOptions withCategoryZones(Map<String, String> v) {
        PackOptions o = copy();
        o.categoryZones = v;
        o.validate();
        return o;
    }

    public PackOptions withEquipmentRules(Map<String, List<String>> v) {
        PackOptions o = copy();
        o.equipmentRules = v;
        o.validate();
        return o;
    }

    public PackOptions withKeepGroups(boolean v) {
        PackOptions o = copy();
        o.keepGroups = v;
        o.validate();
        return o;
    }

    public PackOptions withSplitGroups(Set<String> v) {
        PackOptions o = copy();
        o.splitGroups = v;
        o.validate();
        return o;
    }

    public PackOptions withSets(List<ProductSet> v) {
        PackOptions o = copy();
        o.sets = v;
        o.validate();
        return o;
    }

    public PackOptions withHandling(HandlingRates v) {
        PackOptions o = copy();
        o.handling = v;
        o.validate();
        return o;
    }

    @Override
    public boolean equals(Object x) {
        return x instanceof PackOptions o && Objects.equals(mode, o.mode)
                && minSupport == o.minSupport
                && requireCenteredSupport == o.requireCenteredSupport
                && enforceAccess == o.enforceAccess
                && Objects.equals(reachLimit, o.reachLimit)
                && walkWidth == o.walkWidth
                && Objects.equals(weightGuardRatio, o.weightGuardRatio)
                && cogTarget == o.cogTarget
                && Objects.equals(enforceStopOrder, o.enforceStopOrder)
                && timeLimit == o.timeLimit
                && maxAlternatives == o.maxAlternatives
                && Objects.equals(strategies, o.strategies)
                && tipFreeRatio == o.tipFreeRatio
                && tipLeanRatio == o.tipLeanRatio
                && Objects.equals(stackMatrix, o.stackMatrix)
                && Objects.equals(segregation, o.segregation)
                && Objects.equals(zones, o.zones)
                && Objects.equals(categoryZones, o.categoryZones)
                && Objects.equals(equipmentRules, o.equipmentRules)
                && keepGroups == o.keepGroups
                && Objects.equals(splitGroups, o.splitGroups)
                && Objects.equals(sets, o.sets)
                && Objects.equals(handling, o.handling);
    }

    @Override
    public int hashCode() {
        return Objects.hash(mode, minSupport, enforceAccess, reachLimit, timeLimit, maxAlternatives);
    }

    @Override
    public String toString() {
        return "PackOptions(mode=" + mode + ", minSupport=" + minSupport + ", enforceAccess=" + enforceAccess
                + ", reachLimit=" + reachLimit + ", timeLimit=" + timeLimit + ")";
    }
}
