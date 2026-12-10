package io.github.akh13.guaccal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class StaticReservationStoreTest {

    private static final String VALUE =
            "3,alice@example.com,2026-12-11T14:00:00Z,2026-12-11T18:00:00Z;"
          + " 3 , bob@example.com , 2026-12-12T09:00:00Z , 2026-12-12T11:30:00Z ;"
          + "7,bob@example.com,2026-12-11T14:00:00Z,2026-12-11T15:00:00Z";

    private final StaticReservationStore store = StaticReservationStore.parse(VALUE);

    @Test
    void findsTheReservationInForce() {
        Reservation current = store.current("3", Instant.parse("2026-12-11T15:00:00Z")).orElseThrow();
        assertEquals("alice@example.com", current.username());
    }

    @Test
    void startIsInclusiveAndEndIsExclusive() {
        assertTrue(store.current("3", Instant.parse("2026-12-11T14:00:00Z")).isPresent());
        assertFalse(store.current("3", Instant.parse("2026-12-11T18:00:00Z")).isPresent());
    }

    @Test
    void otherConnectionsAreUnaffected() {
        assertFalse(store.current("4", Instant.parse("2026-12-11T15:00:00Z")).isPresent());
    }

    @Test
    void findsTheSoonestUpcomingReservation() {
        Reservation next = store.next("3", Instant.parse("2026-12-11T15:00:00Z")).orElseThrow();
        assertEquals("bob@example.com", next.username());
        assertFalse(store.next("3", Instant.parse("2026-12-13T00:00:00Z")).isPresent());
    }

    @Test
    void holderMatchIgnoresCase() {
        Reservation current = store.current("3", Instant.parse("2026-12-11T15:00:00Z")).orElseThrow();
        assertTrue(current.isHeldBy("Alice@Example.com"));
        assertFalse(current.isHeldBy("bob@example.com"));
        assertFalse(current.isHeldBy(null));
    }

    @Test
    void blankValueGivesAnEmptyStore() {
        assertFalse(StaticReservationStore.parse(null).current("3", Instant.now()).isPresent());
        assertFalse(StaticReservationStore.parse("  ").next("3", Instant.now()).isPresent());
    }

    @Test
    void malformedEntriesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> StaticReservationStore.parse("3,someone@example.com,2026-12-11T14:00:00Z"));
        assertThrows(IllegalArgumentException.class,
                () -> StaticReservationStore.parse("3,someone@example.com,tomorrow,2026-12-11T18:00:00Z"));
        assertThrows(IllegalArgumentException.class,
                () -> StaticReservationStore.parse("3,someone@example.com,2026-12-11T18:00:00Z,2026-12-11T14:00:00Z"));
    }

}
