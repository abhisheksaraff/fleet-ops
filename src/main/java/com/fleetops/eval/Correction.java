package com.fleetops.eval;

import com.fleetops.domain.geo.GeoPoint;
import com.fleetops.domain.incident.IncidentType;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a user put right in an earlier report, for example "there are actually 30 people, not 12". It only
 * holds what was said; {@link RescueSession} compares it with the incident and plans again.
 *
 * @param people the number of people, or how many more there are if {@code morePeople}
 * @param place a place in words; it still has to be found on the map unless {@code point} is there too
 */
record Correction(Optional<Integer> people, boolean morePeople, Optional<IncidentType> type, Optional<GeoPoint> point, Optional<String> place) {

    static final Correction NONE = new Correction(Optional.empty(), false, Optional.empty(), Optional.empty(), Optional.empty());

    private static final List<String> SMALL = List.of("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
            "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen");
    private static final List<String> TENS = List.of("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety");
    private static final String NUMBER = "((?<![\\w.,-])-?\\d[\\d,]*(?:\\.\\d+)?|\\b(?:" + String.join("|", TENS) + ")(?:[ -](?:" + String.join("|", SMALL.subList(1, 10))
            + "))?|\\b(?:" + String.join("|", SMALL) + "|a hundred|one hundred|a dozen|nobody|no one))";
    private static final String PERSON = "(?:people|persons?|residents|hikers|villagers|workers|children|students|survivors|campers|victims)\\b";

    private static final Pattern PEOPLE = Pattern.compile(
            NUMBER + "(?: (more|additional|extra|other|fewer|less))?(?: (?:stranded|trapped|missing|injured|of the))? " + PERSON);
    private static final Pattern PEOPLE_IS = Pattern.compile(
            "\\b(?:number of |count of )?" + PERSON + "(?: count| number)?\\s*(?:is|are|=|:|to|should be|must be)\\s*(?:actually |really |now |about |only )*" + NUMBER + "(?![\\w.]*\\d)");
    private static final Pattern NOT_ABOUT_THE_REPORT = Pattern.compile("\\b(rescued|saved|carry|carries|capacity|per|each|seats?|room for)\\b");
    private static final Pattern PART_OF_THEM = Pattern.compile("\\b(including|of whom|of them|among them)\\b.*");

    private static final Pattern COORDINATES = Pattern.compile("(-?\\d{1,3}\\.\\d+)\\s*°?\\s*([NnSs])?\\s*,\\s*(-?\\d{1,3}\\.\\d+)\\s*°?\\s*([EeWw]\\b)?");
    private static final Pattern PLACE = Pattern.compile(
            "\\b(?:[Ii]n|[Nn]ear|[Aa]t|[Tt]o|[Ii]s|[Bb]e|[Cc]lose to|[Oo]utside)\\s+(?:the (?:town|city|village|district) of )?(\\p{Lu}[\\p{L}'-]+(?:(?:, | )\\p{Lu}[\\p{L}'-]+){0,3})");
    private static final Pattern NOT_A_PLACE = Pattern.compile(
            "(January|February|March|April|May|June|July|August|September|October|November|December|Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday|"
                    + "Flood\\w*|Fire|Wildfire|Earthquake|Famine|Severity|High|Low|Moderate|Critical|I|We|You|They|It|There)\\b.*");

    /** The old, wrong value: "not 12", "instead of Banff", "from 12 to". */
    private static final Pattern OLD_VALUE = Pattern.compile(
            "(?:,? ?\\b(?i:not|instead of|rather than)\\b (?:an? |the |in |near |at |just |only )*(?:\\(?-?\\d[\\d.,]*\\d\\s*,\\s*-?\\d+\\.\\d+\\)?|(?i:" + NUMBER + ")(?: (?i:" + PERSON
                    + "))?|\\p{Lu}[\\p{L}'-]+(?:(?:, | )\\p{Lu}[\\p{L}'-]+){0,3}|(?i:wildfire|fire|flood|earthquake|quake|famine)))"
                    + "|\\b(?i:from) (?:(?i:" + NUMBER + ")(?: (?i:" + PERSON + "))?|\\p{Lu}[\\p{L}'-]+(?:,? \\p{Lu}[\\p{L}'-]+)*|(?i:an? )?(?i:wildfire|fire|flood|earthquake|famine)) (?=to\\b)");

    private static final Pattern MARKER = Pattern.compile(
            "^\\W*(update|updated|correction|corrected|sorry|oops|apologies|my mistake)\\b|\\b(actually|i meant|i made a mistake|was a mistake|is a mistake|i was wrong|is wrong|was wrong|"
                    + "are wrong|is incorrect|turns? out|should be|in fact|correct(?:ion)? (?:the|to|that|it)|(?:change|update|set|move) the (?:location|place|type|number of people|people))\\b");
    private static final Pattern ANOTHER_INCIDENT = Pattern.compile(
            "\\b(also|another|second|different|separate|new) (an? )?(\\w+ )?(flood\\w*|fire|wildfire|earthquake|quake|famine|incident|report|emergency|disaster|one)\\b|\\balso\\b");

    private static final List<Pattern> TYPES = List.of(
            Pattern.compile("\\bflood\\w*\\b"), Pattern.compile("\\b(famine|food shortage|starvation)\\b"),
            Pattern.compile("\\b(wildfires?|fires?|blaze)\\b"), Pattern.compile("\\b(earthquakes?|quakes?)\\b"));
    private static final List<IncidentType> TYPE_ORDER = List.of(IncidentType.FLOOD, IncidentType.FAMINE, IncidentType.FIRE, IncidentType.EARTHQUAKE);
    private static final Pattern OTHER_TYPE = Pattern.compile("\\b(landslide|tsunami|hurricane|tornado|avalanche|explosion|mudslide)\\b");

    boolean isEmpty() {
        return people.isEmpty() && type.isEmpty() && point.isEmpty() && place.isEmpty();
    }

    /**
     * Looks for a correction in the user's own sentences.
     *
     * @param sentences the sentences that state something (no questions)
     * @param likeAReport true if the message could also be a full report; then only clear words of correction count
     * @param problems gets a sentence for every part that is not usable
     */
    static Correction read(List<String> sentences, boolean likeAReport, Set<String> problems) {
        String text = String.join(" ", sentences);
        String lower = text.toLowerCase(Locale.ROOT);
        boolean oldValue = OLD_VALUE.matcher(text).find();
        boolean marked = MARKER.matcher(lower).find() || oldValue;
        if (likeAReport && (!marked || ANOTHER_INCIDENT.matcher(lower).find())) {
            return NONE;
        }
        String now = OLD_VALUE.matcher(text).replaceAll(" ");
        Set<Integer> numbers = new LinkedHashSet<>();
        Set<Integer> more = new LinkedHashSet<>();
        for (String sentence : sentences) {
            String s = PART_OF_THEM.matcher(OLD_VALUE.matcher(sentence).replaceAll(" ").toLowerCase(Locale.ROOT)).replaceAll(" ").replaceAll("\\s+", " ");
            if (!NOT_ABOUT_THE_REPORT.matcher(s).find()) {
                readPeople(s, numbers, more, problems);
            }
        }
        Optional<Integer> people = Optional.empty();
        boolean isMore = false;
        if (numbers.size() + more.size() > 1) {
            problems.add("It isn't clear how many people are in danger. Please give me one number.");
        } else if (numbers.size() == 1) {
            people = Optional.of(numbers.iterator().next());
        } else if (more.size() == 1) {
            people = Optional.of(more.iterator().next());
            isMore = true;
        }
        if (!marked) {
            return new Correction(people, isMore, Optional.empty(), Optional.empty(), Optional.empty());
        }
        Optional<GeoPoint> point = readPoint(now, problems);
        return new Correction(people, isMore, readType(now.toLowerCase(Locale.ROOT), problems), point, readPlace(now));
    }

    /** The text without the old values, so that the "not" in "not 12" is not taken for "do not". */
    static String withoutOldValues(String text) {
        return OLD_VALUE.matcher(text).replaceAll(" ");
    }

    /** True if the text itself says how many people are in danger, so that the number is not just an estimate. */
    static boolean statesPeople(String report) {
        return PEOPLE.matcher(report.toLowerCase(Locale.ROOT)).find();
    }

    static boolean statesCoordinates(String report) {
        return COORDINATES.matcher(report).find();
    }

    private static void readPeople(String s, Set<Integer> numbers, Set<Integer> more, Set<String> problems) {
        Matcher m = PEOPLE.matcher(s);
        while (m.find()) {
            Optional<Integer> n = number(m.group(1), problems);
            String how = m.group(2) == null ? "" : m.group(2);
            if (how.isEmpty()) {
                n.ifPresent(numbers::add);
            } else {
                n.ifPresent(value -> more.add(how.matches("fewer|less") ? -value : value));
            }
        }
        Matcher is = PEOPLE_IS.matcher(s);
        while (is.find()) {
            number(is.group(1), problems).ifPresent(numbers::add);
        }
    }

    private static Optional<Integer> number(String word, Set<String> problems) {
        if (SMALL.contains(word)) {
            return Optional.of(SMALL.indexOf(word));
        }
        switch (word) {
            case "nobody", "no one":
                return Optional.of(0);
            case "a dozen":
                return Optional.of(12);
            case "a hundred", "one hundred":
                return Optional.of(100);
            default:
                break;
        }
        String[] parts = word.split("[ -]");
        if (TENS.contains(parts[0])) {
            return Optional.of((TENS.indexOf(parts[0]) + 2) * 10 + (parts.length > 1 ? SMALL.indexOf(parts[1]) : 0));
        }
        double n = Double.parseDouble(word.replace(",", ""));
        if (n < 0 || n != Math.rint(n)) {
            problems.add("The number of people must be a whole number, not " + word + ".");
            return Optional.empty();
        }
        return Optional.of((int) Math.min(n, 1_000_000));
    }

    private static Optional<IncidentType> readType(String now, Set<String> problems) {
        Set<IncidentType> found = EnumSet.noneOf(IncidentType.class);
        for (int i = 0; i < TYPES.size(); i++) {
            if (TYPES.get(i).matcher(now).find()) {
                found.add(TYPE_ORDER.get(i));
            }
        }
        if (found.isEmpty() && OTHER_TYPE.matcher(now).find()) {
            problems.add("I only plan for floods, fires, earthquakes and famines, so I can't change the type of incident to that.");
        }
        return found.size() == 1 ? Optional.of(found.iterator().next()) : Optional.empty();
    }

    private static Optional<GeoPoint> readPoint(String now, Set<String> problems) {
        Matcher m = COORDINATES.matcher(now);
        if (!m.find()) {
            return Optional.empty();
        }
        double lat = Double.parseDouble(m.group(1)) * ("s".equalsIgnoreCase(m.group(2)) ? -1 : 1);
        double lon = Double.parseDouble(m.group(3)) * ("w".equalsIgnoreCase(m.group(4)) ? -1 : 1);
        try {
            return Optional.of(new GeoPoint(lat, lon));
        } catch (IllegalArgumentException e) {
            problems.add("Those coordinates are not a place on the map. Latitude goes from -90 to 90 and longitude from -180 to 180.");
            return Optional.empty();
        }
    }

    private static Optional<String> readPlace(String now) {
        List<String> places = new ArrayList<>();
        Matcher m = PLACE.matcher(now);
        while (m.find()) {
            if (!NOT_A_PLACE.matcher(m.group(1)).matches()) {
                places.add(m.group(1));
            }
        }
        return places.stream().findFirst();
    }
}
