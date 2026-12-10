package io.github.akh13.guaccal;

import java.time.Instant;

/**
 * A block of time during which one connection is reserved for one user.
 * The block covers start (inclusive) to end (exclusive).
 *
 * @param id           the stored reservation's identifier, or null if the
 *                     reservation does not come from the database
 * @param connectionId the identifier of the reserved connection
 * @param username     the Guacamole username the connection is reserved for
 * @param start        when the reservation begins
 * @param end          when the reservation ends
 * @param note         what the reservation is for, or null
 */
public record Reservation(Long id, String connectionId, String username,
        Instant start, Instant end, String note) {

    public Reservation {
        if (!end.isAfter(start))
            throw new IllegalArgumentException("Reservation must end after it starts.");
    }

    /** Whether this reservation is in force at the given moment. */
    public boolean isActiveAt(Instant when) {
        return !when.isBefore(start) && when.isBefore(end);
    }

    /** Whether this reservation belongs to the given user. */
    public boolean isHeldBy(String user) {
        return user != null && username.equalsIgnoreCase(user);
    }

}
