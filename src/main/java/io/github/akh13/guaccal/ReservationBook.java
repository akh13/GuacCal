package io.github.akh13.guaccal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.guacamole.GuacamoleException;

/**
 * A reservation store that people can write to: the calendar's back end.
 */
public interface ReservationBook extends ReservationStore {

    /**
     * Every reservation overlapping the given period, ordered by start
     * time, for one connection or (if connectionId is null) for all.
     */
    List<Reservation> between(String connectionId, Instant from, Instant to)
            throws GuacamoleException;

    /** The reservation with the given identifier, if it exists. */
    Optional<Reservation> find(long id) throws GuacamoleException;

    /**
     * Stores a new reservation.
     *
     * @throws org.apache.guacamole.GuacamoleResourceConflictException
     *     if it overlaps an existing reservation for the same connection
     */
    Reservation create(String connectionId, String username, Instant start,
            Instant end, String note) throws GuacamoleException;

    /**
     * Changes when a reservation is and what it is for.
     *
     * @throws org.apache.guacamole.GuacamoleResourceConflictException
     *     if it would overlap another reservation for the same connection
     */
    Reservation update(long id, Instant start, Instant end, String note)
            throws GuacamoleException;

    /** Removes a reservation. Returns false if there was none to remove. */
    boolean delete(long id) throws GuacamoleException;

    /**
     * Every reservation held by the given user that ends after the given
     * moment, ordered by start time, with the names of the connections.
     */
    List<NamedReservation> heldBy(String username, Instant from) throws GuacamoleException;

    /**
     * The secret token of the given user's calendar feed, created on first
     * use. With replace set, the old token stops working and a new one is
     * returned.
     */
    String feedToken(String username, boolean replace) throws GuacamoleException;

    /** The user whose calendar feed has the given token, if any. */
    Optional<String> feedOwner(String token) throws GuacamoleException;

}
