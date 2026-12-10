package io.github.akh13.guaccal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.GuacamoleResourceNotFoundException;

/**
 * Serves each person's own reservations as a calendar feed, at
 * api/ext/guaccal/feed/{token}.ics. Calendar services fetch feeds without
 * signing in, so the long random token in the address is what identifies
 * the person; anyone holding the address can read that person's
 * reservations and nothing else.
 */
@Produces("text/calendar; charset=utf-8")
public class FeedResource {

    /** How far back the feed reaches. */
    private static final Duration HISTORY = Duration.ofDays(30);

    private final ReservationBook book;
    private final Clock clock;

    public FeedResource(ReservationBook book, Clock clock) {
        this.book = book;
        this.clock = clock;
    }

    @GET
    @Path("feed/{token}.ics")
    public String feed(@PathParam("token") String token) throws GuacamoleException {

        String owner = book.feedOwner(token).orElseThrow(
                () -> new GuacamoleResourceNotFoundException("No such calendar."));

        Instant now = clock.instant();
        return CalendarFeed.render(book.heldBy(owner, now.minus(HISTORY)), now);

    }

}
