package io.github.akh13.guaccal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CalendarFeedTest {

    private static final Instant GENERATED = Instant.parse("2026-12-10T12:00:00Z");

    private static NamedReservation reservation(long id, String name, String note) {
        return new NamedReservation(new Reservation(id, "3", "alice@example.com",
                Instant.parse("2026-12-11T14:00:00Z"), Instant.parse("2026-12-11T18:30:00Z"), note), name);
    }

    @Test
    void anEmptyFeedIsStillACalendar() {
        String feed = CalendarFeed.render(List.of(), GENERATED);
        assertTrue(feed.startsWith("BEGIN:VCALENDAR\r\nVERSION:2.0\r\n"));
        assertTrue(feed.endsWith("END:VCALENDAR\r\n"));
        assertFalse(feed.contains("VEVENT"));
    }

    @Test
    void aReservationBecomesAnEventInUtc() {
        String feed = CalendarFeed.render(List.of(reservation(7, "node-one", "training run")), GENERATED);
        assertTrue(feed.contains("BEGIN:VEVENT\r\nUID:reservation-7@guaccal\r\nDTSTAMP:20261210T120000Z\r\n"
                + "DTSTART:20261211T140000Z\r\nDTEND:20261211T183000Z\r\n"
                + "SUMMARY:Reserved: node-one\r\nDESCRIPTION:training run\r\nEND:VEVENT\r\n"));
    }

    @Test
    void aReservationWithoutANoteHasNoDescription() {
        assertFalse(CalendarFeed.render(List.of(reservation(7, "node-one", null)), GENERATED)
                .contains("DESCRIPTION"));
    }

    @Test
    void specialCharactersAreEscaped() {
        String semicolon = "\\" + ";";
        assertEquals("a\\, b" + semicolon + " c\\\\d\\ne", CalendarFeed.escape("a, b; c\\d\ne"));
    }

    @Test
    void longLinesAreFolded() {
        String feed = CalendarFeed.render(List.of(reservation(7, "n".repeat(200), null)), GENERATED);
        for (String line : feed.split("\r\n"))
            assertTrue(line.length() <= 71, "line too long: " + line.length());
        assertTrue(feed.replace("\r\n ", "").contains("SUMMARY:Reserved: " + "n".repeat(200)));
    }

}
