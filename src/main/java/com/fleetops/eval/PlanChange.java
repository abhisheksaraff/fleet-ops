package com.fleetops.eval;

import com.fleetops.plan.PlanningContext;
import com.fleetops.plan.ResponseDecision;
import com.fleetops.strategy.SearchStrategy;
import java.util.EnumMap;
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
    }

    static final PlanChange NONE = new PlanChange(Map.of(), Optional.empty());

    PlanChange {
        units = units.isEmpty() ? Map.of() : Map.copyOf(new EnumMap<>(units));
        Objects.requireNonNull(pattern, "pattern");
    }

    boolean isEmpty() {
        return units.isEmpty() && pattern.isEmpty();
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
