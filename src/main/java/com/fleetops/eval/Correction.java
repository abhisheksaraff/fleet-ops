package com.fleetops.eval;

import com.fleetops.domain.geo.GeoPoint;
import com.fleetops.domain.incident.IncidentType;
import com.fleetops.domain.incident.Severity;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * What a user put right in an earlier report, for example "there are actually 30 people, not 12". It only
 * holds what was said; {@link RescueSession} compares it with the incident and plans again.
 *
 * @param people the number of people, or how many more there are if {@code morePeople}
 * @param place a place in words; it still has to be found on the map unless {@code point} is there too
 */
record Correction(Optional<Integer> people, boolean morePeople, Optional<IncidentType> type, Optional<Severity> severity,
        Optional<GeoPoint> point, Optional<String> place) {

    static final Correction NONE = new Correction(Optional.empty(), false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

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

    /** Keeps the search for numbers fast in a very long report. */
    private static final int MAX_SEARCHED_CHARS = 10_000;
    /** Anyone a report may count; wider than {@link #PERSON}, because here a word only has to be recognised, not corrected. */
    private static final String ANYONE = "(?:people|persons?|adults?|m[ea]n|wom[ea]n|boys?|girls?|child(?:ren)?|kids?|bab(?:y|ies)|infants?|toddlers?|seniors?|elderly|residents?|inhabitants|"
            + "locals|citizens?|villagers?|hikers?|campers?|climbers?|skiers?|swimmers?|tourists?|visitors?|guests?|passengers?|drivers?|travell?ers?|workers?|miners?|farmers?|fishermen|"
            + "employees?|staff|firefighters?|rescuers?|soldiers?|students?|pupils?|teachers?|patients?|nurses?|tenants?|occupants?|homeowners?|refugees?|evacuees?|survivors?|victims?|casualties|individuals?)";
    private static final String IN_DANGER = "(?:stranded|trapped|stuck|missing|injured|hurt|wounded|homeless|displaced|unaccounted|starving|hungry|cut off|in danger|at risk|(?:need|needs|needing|awaiting|waiting for) (?:help|rescue|rescuing|food))";
    /** Things that are counted in reports but are not people: "5 km from where people live". */
    private static final String NOT_PEOPLE = "(?!\\s*(?:%|°|(?:km|kilomet\\w*|met(?:er|re)s?|m|cm|mm|miles?|mi|feet|foot|ft|degrees?|am|pm|percent|seconds?|minutes?|mins?|hours?|hrs?|days?|weeks?|months?|years?|"
            + "homes?|houses?|buildings?|streets?|roads?|villages?|towns?|cars?|vehicles?|boats?|families|households|drones?|helicopters?|robo\\w*|units?|of (?:the|these|those|them))\\b))";
    private static final Pattern COUNTED_PEOPLE = Pattern.compile(
            "(?<!\\b(?:highway|route|road|street|magnitude|level|day|unit|number) )" + NUMBER + "(?![\\d.,:]*\\d)" + NOT_PEOPLE + "\\s+(?:[\\p{L}'-]+ ){0,3}?(?:" + ANYONE + "|" + IN_DANGER + ")\\b");
    private static final Pattern PEOPLE_COUNTED = Pattern.compile(
            "\\b(?:" + ANYONE + "|" + IN_DANGER + "|(?:group|family|party|crew|team|class) of)(?:(?: in danger| at risk| trapped| stranded| missing)? ?(?:is|are|=|:|-) ?| )(?:about |around |roughly |nearly |over |up to )?"
                    + NUMBER + "(?![\\d.,:]*\\d)" + NOT_PEOPLE);
    private static final Pattern ONE_PERSON = Pattern.compile(
            "\\b(?:an?|one|the) (?:[\\p{L}'-]+ ){0,2}?(?:person|adult|man|woman|boy|girl|child|kid|baby|infant|toddler|senior|resident|villager|hiker|camper|climber|skier|swimmer|tourist|driver|worker|miner|farmer|firefighter|student|patient|survivor|victim)\\b");

    private static final Pattern COORDINATES = Pattern.compile("(-?\\d{1,3}\\.\\d+)\\s*°?\\s*([NnSs])?\\s*,\\s*(-?\\d{1,3}\\.\\d+)\\s*°?\\s*([EeWw]\\b)?");
    private static final Pattern PLACE = Pattern.compile(
            "\\b(?:[Ii]n|[Nn]ear|[Aa]t|[Tt]o|[Ii]s|[Bb]e|[Cc]lose to|[Oo]utside)\\s+(?:the (?:town|city|village|district) of )?(\\p{Lu}[\\p{L}'-]+(?:(?:, | )\\p{Lu}[\\p{L}'-]+){0,3})");
    private static final Pattern NOT_A_PLACE = Pattern.compile(
            "(January|February|March|April|May|June|July|August|September|October|November|December|Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday|"
                    + "Flood\\w*|Fire|Wildfire|Earthquake|Famine|Severity|High|Low|Moderate|Critical|I|We|You|They|It|There)\\b.*");

    private static final String LEVEL = "(low|moderate|medium|high|critical)";
    /** Words that say something about the severity, but not which of the four levels it is. */
    private static final String VAGUE = "(severe|extreme|minor|mild|serious|major|catastrophic|worse|(?:more|less) (?:severe|serious|critical)|higher|lower|\\d+)";
    private static final String ADVERBS = "(?:(?:actually|really|now|only|just|even|much|rated|classed as|a) )*";
    private static final Pattern SEVERITY = Pattern.compile(
            "\\bseverity(?: level| rating)?\\s*(?:is|was|should be|must be|has to be|as|to|=|:)?\\s*" + ADVERBS + "(?:" + LEVEL + "|" + VAGUE + ")\\b"
                    + "|\\b(?:" + LEVEL + "|" + VAGUE + ")[ -]severity\\b");
    private static final Pattern IT_IS = Pattern.compile(
            "\\b(?:(?:it|this|(?:the|this) (?:incident|situation|emergency|flood|fire|wildfire|earthquake|famine))(?:'s| is| was| should be)|rate it|rated|raise it to|upgrade it to|downgrade it to|lower it to) "
                    + ADVERBS + "(?:" + LEVEL + "|" + VAGUE + ")(?=\\s*(?:$|[.,;:!)]|(?:and|but|now|than|not)\\b))");
    private static final Pattern ANY_LEVEL = Pattern.compile("\\b" + LEVEL + "\\b");

    /** The old, wrong value: "not 12", "instead of Banff", "from 12 to". */
    private static final Pattern OLD_VALUE = Pattern.compile(
            "(?:,? ?\\b(?i:not|instead of|rather than)\\b (?:an? |the |in |near |at |just |only )*(?:\\(?-?\\d[\\d.,]*\\d\\s*,\\s*-?\\d+\\.\\d+\\)?|(?i:" + NUMBER + ")(?: (?i:" + PERSON
                    + "))?|\\p{Lu}[\\p{L}'-]+(?:(?:, | )\\p{Lu}[\\p{L}'-]+){0,3}|(?i:wildfire|fire|flood|earthquake|quake|famine)"
                    + "|(?i:" + LEVEL + ")(?=\\s*(?:$|[.,;:!)]|severity\\b))(?i: severity)?))"
                    + "|\\b(?i:from) (?:(?i:" + NUMBER + ")(?: (?i:" + PERSON + "))?|\\p{Lu}[\\p{L}'-]+(?:,? \\p{Lu}[\\p{L}'-]+)*|(?i:an? )?(?i:wildfire|fire|flood|earthquake|famine)|(?i:" + LEVEL + ")) (?=to\\b)");

    private static final Pattern MARKER = Pattern.compile(
            "^\\W*(update|updated|correction|corrected|sorry|oops|apologies|my mistake)\\b|\\b(actually|i meant|i made a mistake|was a mistake|is a mistake|i was wrong|is wrong|was wrong|"
                    + "are wrong|is incorrect|turns? out|should be|in fact|correct(?:ion)? (?:the|to|that|it)|(?:change|update|set|move) the (?:location|place|type|severity|number of people|people))\\b");
    private static final Pattern ANOTHER_INCIDENT = Pattern.compile(
            "\\b(also|another|second|different|separate|new) (an? )?(\\w+ )?(flood\\w*|fire|wildfire|earthquake|quake|famine|incident|report|emergency|disaster|one)\\b|\\balso\\b");

    private static final List<Pattern> TYPES = List.of(
            Pattern.compile("\\bflood\\w*\\b"), Pattern.compile("\\b(famine|food shortage|starvation)\\b"),
            Pattern.compile("\\b(wildfires?|fires?|blaze)\\b"), Pattern.compile("\\b(earthquakes?|quakes?)\\b"));
    private static final List<IncidentType> TYPE_ORDER = List.of(IncidentType.FLOOD, IncidentType.FAMINE, IncidentType.FIRE, IncidentType.EARTHQUAKE);
    private static final Pattern OTHER_TYPE = Pattern.compile("\\b(landslide|tsunami|hurricane|tornado|avalanche|explosion|mudslide)\\b");

    boolean isEmpty() {
        return people.isEmpty() && type.isEmpty() && severity.isEmpty() && point.isEmpty() && place.isEmpty();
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
            if (NOT_ABOUT_THE_REPORT.matcher(s).find()) { // "30 people, and 4 were already rescued": only leave out the second part
                s = CLAUSE_END.splitAsStream(s).filter(part -> !NOT_ABOUT_THE_REPORT.matcher(part).find()).collect(Collectors.joining("; "));
            }
            readPeople(s, numbers, more, problems);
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
        boolean oldLevel = OLD_VALUE.matcher(text).results().anyMatch(m -> ANY_LEVEL.matcher(m.group().toLowerCase(Locale.ROOT)).find());
        Optional<Severity> severity = readSeverity(now.toLowerCase(Locale.ROOT), marked, oldLevel, problems);
        if (!marked && people.isEmpty() && severity.isEmpty()) {
            return NONE;
        }
        Optional<GeoPoint> point = readPoint(now, problems);
        return new Correction(people, isMore, readType(now.toLowerCase(Locale.ROOT), problems), severity, point, readPlace(now, problems));
    }

    /** The text without the old values, so that the "not" in "not 12" is not taken for "do not". */
    static String withoutOldValues(String text) {
        return OLD_VALUE.matcher(text).replaceAll(" ");
    }

    /** True if the text itself gives this number of people, alone or as the sum of its numbers, so that it is not just an estimate. */
    static boolean statesPeople(String report, int people) {
        String start = report.substring(0, Math.min(report.length(), MAX_SEARCHED_CHARS));
        String text = COORDINATES.matcher(start).replaceAll(" ").toLowerCase(Locale.ROOT);
        Set<Integer> numbers = new LinkedHashSet<>();
        for (Pattern pattern : List.of(COUNTED_PEOPLE, PEOPLE_COUNTED)) {
            pattern.matcher(text).results().forEach(m -> number(m.group(1), new LinkedHashSet<>()).ifPresent(numbers::add));
        }
        return numbers.contains(people) || numbers.size() > 1 && numbers.stream().mapToLong(Integer::longValue).sum() == people
                || people == 1 && ONE_PERSON.matcher(text).find();
    }

    /** True if the text itself gives the incident this severity. */
    static boolean statesSeverity(String report, Severity severity) {
        return readSeverity(report.toLowerCase(Locale.ROOT), true, false, new LinkedHashSet<>()).filter(severity::equals).isPresent();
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
        if (found.size() > 1) {
            problems.add("You named more than one type of incident, so I kept the type as it was. Please give me one: flood, fire, earthquake or famine.");
        }
        return found.size() == 1 ? Optional.of(found.iterator().next()) : Optional.empty();
    }

    private static Optional<Severity> readSeverity(String now, boolean marked, boolean oldLevel, Set<String> problems) {
        Set<Severity> found = EnumSet.noneOf(Severity.class);
        boolean vague = false;
        List<Pattern> patterns = oldLevel ? List.of(SEVERITY, IT_IS, ANY_LEVEL) : marked ? List.of(SEVERITY, IT_IS) : List.of(SEVERITY);
        for (Pattern pattern : patterns) {
            Matcher m = pattern.matcher(now);
            while (m.find()) {
                Matcher level = ANY_LEVEL.matcher(m.group().replaceAll("(more|less) critical", ""));
                if (level.find()) {
                    found.add(level.group(1).equals("medium") ? Severity.MODERATE : Severity.parse(level.group(1)));
                } else {
                    vague = true;
                }
            }
        }
        if (found.size() > 1) {
            problems.add("You named more than one severity, so I kept it as it was. Please give me one: low, moderate, high or critical.");
        } else if (found.isEmpty() && vague) {
            problems.add("I kept the severity as it was, because I only know four levels: low, moderate, high and critical. Which one is it?");
        }
        return found.size() == 1 ? Optional.of(found.iterator().next()) : Optional.empty();
    }

    private static Optional<GeoPoint> readPoint(String now, Set<String> problems) {
        Matcher m = COORDINATES.matcher(now);
        if (!m.find()) {
            return Optional.empty();
        }
        String first = m.group();
        if (COORDINATES.matcher(now).results().anyMatch(other -> !other.group().strip().equals(first.strip()))) {
            problems.add("You gave more than one pair of coordinates, so I kept the location as it was. Please give me one.");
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

    private static Optional<String> readPlace(String now, Set<String> problems) {
        Set<String> places = new LinkedHashSet<>();
        Matcher m = PLACE.matcher(now);
        while (m.find()) {
            if (!NOT_A_PLACE.matcher(m.group(1)).matches()) {
                places.add(m.group(1));
            }
        }
        if (places.size() > 1) {
            problems.add("You named more than one place (" + String.join("; ", places) + "), so I kept the location as it was. Please give me one.");
            return Optional.empty();
        }
        return places.stream().findFirst();
    }

    // ---- what was not understood ---------------------------------------------------------------

    private static final char USED = '\u0001';
    private static final List<Pattern> DETAILS = List.of(PEOPLE, PEOPLE_IS, COORDINATES, SEVERITY, IT_IS, OTHER_TYPE, TYPES.get(0), TYPES.get(1), TYPES.get(2), TYPES.get(3));
    /** Where one statement ends and another begins within a sentence. */
    private static final Pattern CLAUSE_END = Pattern.compile(
            "[,;:](?!\\d)|\\s[-–—]\\s|\\s(?=(?:with|including|while|but)\\b)|\\sand\\s(?=(?:the|a|an|it|it's|its|they|we|there|that|some|no|\\d+)\\b)");
    private static final Pattern SAYS_NOTHING_NEW = Pattern.compile(
            "\\b(updated?|updates?|correct(?:ion|ed|ing)?|actually|sorry|oops|apologies|please|mistaken?|meant|made|wrong|incorrect|outdated|in fact|turns? out|not|"
                    + "that|there|these|those|now|just|also|and|but|so|ok|okay|yes|no|thanks|thank|hi|hello|the|a|an|is|are|was|were|be|it|its|it's|i|i'm|we|my|me|you|this|to|of|for|"
                    + "new|latest|earlier|first|previous|information|info|news|report|message|details?|change|set|only|about|we've|have|just got|got|heard|hear)\\b|[^\\p{L}\\d]+");
    private static final Pattern IS_WRONG = Pattern.compile("\\b(wrong|mistaken?|incorrect|outdated|not right)\\b");

    /**
     * The parts of the user's sentences that state something, but nothing this correction or {@code understood}
     * could use. The answer names them, so that nobody thinks they were taken into account.
     *
     * @param understood true for text that is followed in another way, for example "use 5 drones"
     */
    List<String> unusedParts(List<String> sentences, Predicate<String> understood) {
        List<String> unused = new ArrayList<>();
        for (String sentence : sentences) {
            if (understood.test(sentence) && CLAUSE_END.split(sentence).length == 1) {
                continue;
            }
            String masked = mask(sentence);
            int start = 0;
            Matcher end = CLAUSE_END.matcher(masked);
            boolean more = true;
            while (more) {
                more = end.find();
                int stop = more ? end.start() : masked.length();
                String clause = sentence.substring(start, stop).strip();
                if (!isUsed(clause, masked.substring(start, stop)) && !understood.test(clause)) {
                    unused.add(clause.replaceAll("[.!\\s]+$", ""));
                }
                start = more ? end.end() : stop;
            }
        }
        return unused;
    }

    /** Covers everything that was read as a detail, without moving the rest of the text. */
    private static String mask(String sentence) {
        StringBuilder lower = new StringBuilder(sentence);
        for (int i = 0; i < lower.length(); i++) {
            lower.setCharAt(i, Character.toLowerCase(lower.charAt(i))); // keeps the length, unlike String.toLowerCase
        }
        StringBuilder masked = new StringBuilder(lower);
        Consumer<MatchResult> cover = m -> {
            for (int i = m.start(); i < m.end(); i++) {
                masked.setCharAt(i, USED);
            }
        };
        OLD_VALUE.matcher(sentence).results().forEach(cover);
        PLACE.matcher(sentence).results().filter(m -> !NOT_A_PLACE.matcher(m.group(1)).matches()).forEach(cover);
        DETAILS.forEach(p -> p.matcher(lower).results().forEach(cover));
        return masked.toString();
    }

    /** True for "the location is wrong", which names a detail of the report but not its right value. */
    static boolean onlySaysWrong(String part) {
        return IS_WRONG.matcher(part.toLowerCase(Locale.ROOT)).find()
                && part.toLowerCase(Locale.ROOT).matches(".*\\b(number|count|people|location|place|coordinates|position|type|kind|severity|rating)\\b.*");
    }

    private boolean isUsed(String original, String masked) {
        String clause = original.toLowerCase(Locale.ROOT);
        if (PART_OF_THEM.matcher(clause).find() || NOT_ABOUT_THE_REPORT.matcher(clause).find()) {
            return false;
        }
        if (masked.indexOf(USED) >= 0) {
            return true;
        }
        if (IS_WRONG.matcher(clause).find()) {
            return (!clause.matches(".*\\b(number|count|people)\\b.*") || people.isPresent())
                    && (!clause.matches(".*\\b(location|place|coordinates|position)\\b.*") || point.isPresent() || place.isPresent())
                    && (!clause.matches(".*\\b(type|kind)\\b.*") || type.isPresent())
                    && (!clause.matches(".*\\b(severity|rating)\\b.*") || severity.isPresent());
        }
        return SAYS_NOTHING_NEW.matcher(clause).replaceAll("").isEmpty();
    }
}
