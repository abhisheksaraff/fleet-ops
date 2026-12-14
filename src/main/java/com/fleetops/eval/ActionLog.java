package com.fleetops.eval;

import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/** Gets told what a {@link RescueSession} really does, such as checking a report or launching a mission. */
interface ActionLog {

    /** Does the work and records nothing. */
    ActionLog NONE = new ActionLog() {
        @Override
        public <T> T record(String action, Map<String, ?> arguments, Supplier<T> work, Function<? super T, Map<String, ?>> result) {
            return work.get();
        }
    };

    /**
     * Does the work exactly once and records it. What the work returns or throws is passed on unchanged.
     *
     * @param action a short name such as {@code make_plan}
     * @param arguments what the action was given, as JSON values
     * @param result describes the outcome as JSON values
     */
    <T> T record(String action, Map<String, ?> arguments, Supplier<T> work, Function<? super T, Map<String, ?>> result);
}
