package com.fleetops.eval;

import com.fleetops.plan.PlanningContext;
import com.fleetops.plan.ResponseDecision;
import com.fleetops.strategy.SearchStrategy;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What a user asked to change in a plan. It only holds the wish; whether it is possible is decided by
 * {@link com.fleetops.mission.MissionControl#revise}, like any other change.
 */
record PlanChange(Map<UnitKind, Amount> units, Optional<SearchStrategy> pattern) {

    enum UnitKind { DRONE, HELICOPTER, ROBODOG }

    /** How a number is meant: "3 drones", "2 more drones", "at most 4 drones", "all drones". */
    enum Meaning { EXACTLY, MORE, AT_MOST, AT_LEAST, ALL }

    record Amount(Meaning meaning, int number) {

        int resolve(int current, int ready) {
            return switch (meaning) {
                case EXACTLY -> number;
                case MORE -> current + number;
                case AT_MOST -> Math.min(current, number);
                case AT_LEAST -> Math.max(current, number);
                case ALL -> ready;
            };
        }

        /** The same wish without a need for the plan it was made for: "2 more" becomes the number that gave. */
        Amount settled(int got, boolean exact) {
            return exact && meaning != Meaning.MORE ? this : new Amount(Meaning.EXACTLY, got);
        }

        Amount then(Amount later) {
            return later.meaning == Meaning.MORE && meaning == Meaning.EXACTLY ? new Amount(Meaning.EXACTLY, number + later.number) : later;
        }

        String describe(String unit) {
            String units = number == 1 ? unit : unit + "s";
            return switch (meaning) {
                case EXACTLY -> (number == 0 ? "no" : number) + " " + units;
                case MORE -> Math.abs(number) + (number < 0 ? " fewer " : " more ") + (Math.abs(number) == 1 ? unit : unit + "s");
                case AT_MOST -> "at most " + number + " " + units;
                case AT_LEAST -> "at least " + number + " " + units;
                case ALL -> "all " + unit + "s";
            };
        }
    }

    static final PlanChange NONE = new PlanChange(Map.of(), Optional.empty());

    PlanChange {
        units = units.isEmpty() ? Map.of() : Map.copyOf(new EnumMap<>(units));
        Objects.requireNonNull(pattern, "pattern");
    }

    boolean isEmpty() {
        return units.isEmpty() && pattern.isEmpty();
    }

    /** Both wishes together; where they differ, the later one counts. */
    PlanChange plus(PlanChange later) {
        Map<UnitKind, Amount> all = new EnumMap<>(UnitKind.class);
        all.putAll(units);
        later.units.forEach((kind, amount) -> all.merge(kind, amount, Amount::then));
        return new PlanChange(all, later.pattern.or(() -> pattern));
    }

    /** The wish as the plan could fulfil it. */
    PlanChange settled(ResponseDecision got, boolean exact) {
        Map<UnitKind, Amount> all = new EnumMap<>(UnitKind.class);
        units.forEach((kind, amount) -> all.put(kind, amount.settled(number(kind, got), exact)));
        return new PlanChange(all, pattern);
    }

    /** One wish for each thing to change. The pattern comes first, because it decides how many drones are needed. */
    List<PlanChange> parts() {
        List<PlanChange> parts = new ArrayList<>();
        pattern.ifPresent(p -> parts.add(new PlanChange(Map.of(), pattern)));
        for (UnitKind kind : UnitKind.values()) {
            if (units.containsKey(kind)) {
                parts.add(new PlanChange(Map.of(kind, units.get(kind)), Optional.empty()));
            }
        }
        return parts;
    }

    /** For example "5 drones, no robodogs, the spiral pattern". */
    String describe() {
        List<String> texts = new ArrayList<>();
        for (UnitKind kind : UnitKind.values()) {
            if (units.containsKey(kind)) {
                texts.add(units.get(kind).describe(kind.name().toLowerCase(Locale.ROOT)));
            }
        }
        pattern.ifPresent(p -> texts.add("the " + p.name() + " pattern"));
        return String.join(", ", texts);
    }

    private static int number(UnitKind kind, ResponseDecision decision) {
        return switch (kind) {
            case DRONE -> decision.drones();
            case HELICOPTER -> decision.helicopters();
            case ROBODOG -> decision.robodogs();
        };
    }

    int drones(ResponseDecision now, PlanningContext ready) {
        return resolve(UnitKind.DRONE, now.drones(), ready.availableDrones());
    }

    int helicopters(ResponseDecision now, PlanningContext ready) {
        return resolve(UnitKind.HELICOPTER, now.helicopters(), ready.availableHelicopters());
    }

    int robodogs(ResponseDecision now, PlanningContext ready) {
        return resolve(UnitKind.ROBODOG, now.robodogs(), ready.availableRobodogs());
    }

    private int resolve(UnitKind kind, int current, int ready) {
        Amount amount = units.get(kind);
        return amount == null ? current : amount.resolve(current, ready);
    }
}
