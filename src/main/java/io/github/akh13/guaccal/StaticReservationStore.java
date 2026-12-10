package io.github.akh13.guaccal;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A fixed list of reservations, parsed from one setting. This exists to
 * exercise the label and the connection denial before the calendar and
 * its database table are built.
 *
 * Format: entries separated by ";", each entry
 * "connection-id,username,start,end" with ISO-8601 instants, for example
 * "3,someone@example.com,2026-12-11T14:00:00Z,2026-12-11T18:00:00Z".
 */
public class StaticReservationStore implements ReservationStore {

    private final List<Reservation> reservations;

    public StaticReservationStore(List<Reservation> reservations) {
        this.reservations = List.copyOf(reservations);
    }

    /**
     * Parses the setting's value. A null or blank value gives an empty store.
     *
     * @throws IllegalArgumentException if any entry is malformed
     */
    public static StaticReservationStore parse(String value) {

        List<Reservation> parsed = new ArrayList<>();
        if (value == null || value.isBlank())
            return new StaticReservationStore(parsed);

        for (String entry : value.split(";")) {

            if (entry.isBlank())
                continue;

            String[] parts = entry.trim().split("\\s*,\\s*");
            if (parts.length != 4)
                throw new IllegalArgumentException("Expected "
                        + "\"connection-id,username,start,end\" but got \"" + entry.trim() + "\".");

            try {
                parsed.add(new Reservation(parts[0], parts[1],
                        Instant.parse(parts[2]), Instant.parse(parts[3])));
            }
            catch (DateTimeParseException e) {
                throw new IllegalArgumentException("Bad timestamp in \""
                        + entry.trim() + "\": " + e.getMessage(), e);
            }

        }

        return new StaticReservationStore(parsed);

    }

    @Override
    public Optional<Reservation> current(String connectionId, Instant when) {
        return reservations.stream()
                .filter(r -> r.connectionId().equals(connectionId))
                .filter(r -> r.isActiveAt(when))
                .min(Comparator.comparing(Reservation::start));
    }

    @Override
    public Optional<Reservation> next(String connectionId, Instant when) {
        return reservations.stream()
                .filter(r -> r.connectionId().equals(connectionId))
                .filter(r -> r.start().isAfter(when))
                .min(Comparator.comparing(Reservation::start));
    }

}
