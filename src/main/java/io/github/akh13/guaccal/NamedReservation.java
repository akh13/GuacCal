package io.github.akh13.guaccal;

/**
 * A reservation together with the name of the connection it is for.
 *
 * @param reservation    the reservation
 * @param connectionName the reserved connection's name
 */
public record NamedReservation(Reservation reservation, String connectionName) {}
