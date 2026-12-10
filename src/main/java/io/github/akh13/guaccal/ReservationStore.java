package io.github.akh13.guaccal;

import java.time.Instant;
import java.util.Optional;

/**
 * Source of reservations. The rest of the extension only asks these two
 * questions, so the backing store (test setting now, database later) can
 * change without touching anything else.
 */
public interface ReservationStore {

    /** The reservation in force for the connection at the given moment, if any. */
    Optional<Reservation> current(String connectionId, Instant when);

    /** The soonest reservation for the connection starting after the given moment, if any. */
    Optional<Reservation> next(String connectionId, Instant when);

}
