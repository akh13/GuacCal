package io.github.akh13.guaccal;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Writes reservations as an iCalendar (RFC 5545) feed, which calendar
 * applications can subscribe to.
 */
public final class CalendarFeed {

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    /** Longest line allowed before it must be folded, in characters. */
    private static final int LINE_LENGTH = 70;

    private CalendarFeed() {}

    /**
     * @param reservations the reservations to include
     * @param generated    the moment the feed is produced
     * @return the complete text of the feed
     */
    public static String render(List<NamedReservation> reservations, Instant generated) {

        StringBuilder feed = new StringBuilder();
        line(feed, "BEGIN:VCALENDAR");
        line(feed, "VERSION:2.0");
        line(feed, "PRODID:-//GuacCal//Reservations//EN");
        line(feed, "CALSCALE:GREGORIAN");
        line(feed, "METHOD:PUBLISH");
        line(feed, "X-WR-CALNAME:Reservations");

        for (NamedReservation named : reservations) {
            Reservation reservation = named.reservation();
            line(feed, "BEGIN:VEVENT");
            line(feed, "UID:reservation-" + reservation.id() + "@guaccal");
            line(feed, "DTSTAMP:" + TIMESTAMP.format(generated));
            line(feed, "DTSTART:" + TIMESTAMP.format(reservation.start()));
            line(feed, "DTEND:" + TIMESTAMP.format(reservation.end()));
            line(feed, "SUMMARY:" + escape("Reserved: " + named.connectionName()));
            if (reservation.note() != null)
                line(feed, "DESCRIPTION:" + escape(reservation.note()));
            line(feed, "END:VEVENT");
        }

        line(feed, "END:VCALENDAR");
        return feed.toString();

    }

    /** Escapes the characters that have meaning inside iCalendar text. */
    static String escape(String text) {
        return text.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace("\r\n", "\\n")
                .replace("\n", "\\n")
                .replace("\r", "\\n");
    }

    /** Appends one content line, folded if it is too long. */
    private static void line(StringBuilder feed, String content) {
        int position = 0;
        while (content.length() - position > LINE_LENGTH) {
            feed.append(content, position, position + LINE_LENGTH).append("\r\n ");
            position += LINE_LENGTH;
        }
        feed.append(content, position, content.length()).append("\r\n");
    }

}
