package io.github.akh13.guaccal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Source of reservations. The rest of the extension only asks one question,
 * so the backing store (test setting now, database later) can change
 * without touching anything else.
 */
public interface ReservationStore {

    /**
     * Every reservation for the connection that has not yet ended at the
     * given moment, ordered by start time. A reservation already in force
     * comes first.
     */
    List<Reservation> upcoming(String connectionId, Instant when);

    /** The reservation in force for the connection at the given moment, if any. */
    default Optional<Reservation> current(String connectionId, Instant when) {
        return upcoming(connectionId, when).stream()
                .filter(r -> r.isActiveAt(when))
                .findFirst();
    }

    /** The soonest reservation for the connection starting after the given moment, if any. */
    default Optional<Reservation> next(String connectionId, Instant when) {
        return upcoming(connectionId, when).stream()
                .filter(r -> r.start().isAfter(when))
                .findFirst();
    }

}
