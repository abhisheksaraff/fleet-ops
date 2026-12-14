package com.fleetops.intel;

import com.fleetops.domain.incident.Incident;
import java.util.Objects;
import java.util.Optional;

/**
 * What happened to one news item during a scan.
 *
 * @param item the item
 * @param status the result
 * @param incident the stored incident (for {@code CREATED}, and {@code DUPLICATE} when it was stored as a duplicate)
 * @param reason why, in plain words
 * @param peopleBeforeLimit the number of people before it was cut to the most that can be planned for; 0 without an incident
 */
public record IngestOutcome(com.fleetops.news.NewsItem item, Status status, Optional<Incident> incident, String reason,
        int peopleBeforeLimit) {

    /** The result for one item. */
    public enum Status {
        /** Verified and stored as a new incident. */
        CREATED,
        /** Describes an incident that is already known. */
        DUPLICATE,
        /** The AI judged it not a usable incident; it will not be looked at again. */
        REJECTED,
        /** The AI could not be used, so the item was not judged. Scans try it again until the limit of failed attempts. */
        FAILED
    }

    /** The result for an item that did not become an incident. */
    public IngestOutcome(com.fleetops.news.NewsItem item, Status status, Optional<Incident> incident, String reason) {
        this(item, status, incident, reason, 0);
    }

    public IngestOutcome {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(incident, "incident");
        Objects.requireNonNull(reason, "reason");
    }
}
