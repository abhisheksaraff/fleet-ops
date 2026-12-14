package com.fleetops.debrief;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * What the operator changed in the proposed plan, and a check that a debrief written by an AI tells it right:
 * the change was made before launch, it is no problem, and undoing it is no lesson.
 */
final class OperatorChanges {

    private static final Pattern UNITS = Pattern.compile("\\b(drone|helicopter|robodog)s (\\d+) to (\\d+)");
    private static final Pattern PATTERN = Pattern.compile("\\bsearch pattern (\\w+) to (\\w+)");

    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?;])\\s+");
    private static final String CHANGED = "(?:chang|adjust|modif|revis|alter|reduc|increas|rais|lower|switch|swap|overrid|overrul|deviat|cut (?!short|the mission))\\w*";
    private static final Pattern CHANGE = Pattern.compile("\\b" + CHANGED);
    private static final Pattern OPERATOR_OR_PLAN = Pattern.compile("\\b(?:operator\\w*|plan|plans|planned|planner\\w*)\\b");
    private static final Pattern OPERATOR_CHANGED = Pattern.compile(
            "\\boperator\\b[^.;]*\\b" + CHANGED + "[^.;]*\\b(?:plan|drones?|helicopters?|robodogs?|pattern)\\b|\\b(?:plan|drones?|helicopters?|robodogs?|pattern)\\b[^.;]*\\b"
                    + CHANGED + "[^.;]*\\bby the operator\\b");
    private static final Pattern BEFORE = Pattern.compile("\\b(?:before|prior to|ahead of|pre-?launch)\\b");
    private static final Pattern DURING = Pattern.compile(
            "\\b(?:during|mid-?\\s?(?:mission|flight|operation|way|search)|midway|halfway|partway|on the fly|in the middle of|after (?:the )?launch\\w*|while|once)\\b");
    private static final Pattern COMPARED = Pattern.compile("\\b(?:instead of|rather than|than|choice|decision|only)\\b");
    private static final Pattern REASON_IS_THE_PLAN = Pattern.compile(
            "\\b(?:operator\\w*|planner\\w*|original\\w*|initial\\w*|first plan|planned|proposed|recommended)\\b");

    private final DebriefFacts facts;

    private OperatorChanges(DebriefFacts facts) {
        this.facts = facts;
    }

    static OperatorChanges of(DebriefFacts facts) {
        return new OperatorChanges(facts);
    }

    /** @return what is wrong with the text, worded for the AI that wrote it, or empty if nothing is */
    Optional<String> misreportedIn(String summary, List<String> wentWell, List<String> problems, List<String> nextTime) {
        List<String> sentences = Stream.of(List.of(summary), wentWell, problems, nextTime).flatMap(List::stream)
                .flatMap(text -> SENTENCE_END.splitAsStream(text.toLowerCase(Locale.ROOT))).toList();
        if (facts.operatorChange().isEmpty()) {
            return sentences.stream().anyMatch(s -> OPERATOR_CHANGED.matcher(s).find())
                    ? Optional.of("the operator did not change the plan") : Optional.empty();
        }
        if (sentences.stream().anyMatch(OperatorChanges::saysDuringTheMission)) {
            return Optional.of("the operator changed the plan before launch, not during the mission");
        }
        if (problems.stream().anyMatch(this::isAboutTheChange)) {
            return Optional.of("the operator's change is a normal choice and must not be listed under \"problems\"");
        }
        if (nextTime.stream().anyMatch(this::undoesTheChange)) {
            return Optional.of("\"nextTime\" must follow from what happened in the mission, not go back to what the operator changed");
        }
        return Optional.empty();
    }

    private static boolean saysDuringTheMission(String sentence) {
        return CHANGE.matcher(sentence).find() && OPERATOR_OR_PLAN.matcher(sentence).find()
                && DURING.matcher(sentence).find() && !BEFORE.matcher(sentence).find();
    }

    private boolean isAboutTheChange(String item) {
        String text = digits(item);
        if (OPERATOR_OR_PLAN.matcher(text).find() && (CHANGE.matcher(text).find() || COMPARED.matcher(text).find())) {
            return true;
        }
        Matcher units = UNITS.matcher(facts.operatorChange());
        while (units.find()) {
            String before = "\\b" + units.group(2) + "\\b";
            String after = "\\b" + units.group(3) + "\\b";
            if (text.contains(units.group(1)) && Pattern.compile(before + ".{0,30}\\bto\\b.{0,15}" + after + "|" + after + ".{0,30}\\b(?:instead of|rather than)\\b.{0,15}" + before)
                    .matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    /** True if the advice goes back towards the proposed plan, unless people who were left behind are a reason for it. */
    private boolean undoesTheChange(String item) {
        String text = digits(item);
        if (REASON_IS_THE_PLAN.matcher(text).find()) {
            return true;
        }
        for (String unit : List.of("drone", "helicopter", "robodog")) {
            int direction = DebriefRules.direction(text, unit, facts);
            boolean needed = direction > 0 && facts.rescued() < facts.people();
            if (direction != 0 && !needed && movesBack(unit, direction)) {
                return true;
            }
        }
        Matcher pattern = PATTERN.matcher(facts.operatorChange());
        return pattern.find() && facts.notFound() == 0
                && Pattern.compile("(?<!instead of |rather than |instead of the |rather than the )\\b" + Pattern.quote(pattern.group(1)) + "\\b|\\bother (?:search )?pattern\\b").matcher(text).find();
    }

    /** True if sending more ({@code > 0}) or fewer ({@code < 0}) units of this kind would undo a change. */
    boolean movesBack(String unit, int direction) {
        Matcher units = UNITS.matcher(facts.operatorChange());
        while (units.find()) {
            if (units.group(1).equals(unit)) {
                return Integer.signum(Integer.parseInt(units.group(2)) - Integer.parseInt(units.group(3))) == Integer.signum(direction);
            }
        }
        return false;
    }

    private static String digits(String item) {
        String text = item.toLowerCase(Locale.ROOT);
        List<String> words = List.of("zero", "one", "two", "three", "four", "five", "six");
        for (int i = 0; i < words.size(); i++) {
            text = text.replaceAll("\\b" + words.get(i) + "\\b", String.valueOf(i));
        }
        return text;
    }
}
