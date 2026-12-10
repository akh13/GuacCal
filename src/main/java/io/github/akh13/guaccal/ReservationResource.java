package io.github.akh13.guaccal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;
import org.apache.guacamole.GuacamoleClientException;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.GuacamoleResourceNotFoundException;
import org.apache.guacamole.GuacamoleSecurityException;
import org.apache.guacamole.GuacamoleUnsupportedException;
import org.apache.guacamole.net.auth.UserContext;

/**
 * The calendar's web API, reached by a signed-in user at
 * api/session/ext/{data source}/guaccal/reservations. Everyone may read the
 * reservations of connections they can see and manage their own;
 * administrators may manage anyone's.
 */
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class ReservationResource {

    /** How far back and ahead reservations are listed when not specified. */
    private static final Duration DEFAULT_PAST = Duration.ofDays(1);
    private static final Duration DEFAULT_AHEAD = Duration.ofDays(60);

    /** Longest note stored with a reservation. */
    private static final int MAX_NOTE_LENGTH = 200;

    /** A reservation as sent to the browser. */
    public static class View {
        public long id;
        public String connection;
        public String username;
        public String start;
        public String end;
        public String note;

        /** Whether the reservation belongs to the person asking. */
        public boolean mine;

        /** Whether the person asking may change or delete it. */
        public boolean editable;
    }

    /** A reservation as received from the browser. */
    public static class Request {
        public String connection;
        public String username;
        public String start;
        public String end;
        public String note;
    }

    /** The address token of someone's calendar feed, as sent to the browser. */
    public static class Feed {
        public String token;
    }

    private final UserContext context;
    private final ReservationStore store;
    private final Policy policy;
    private final String username;
    private final boolean administrator;
    private final Clock clock;

    /**
     * @param context       the asking user's own view of Guacamole
     * @param store         where reservations are kept
     * @param policy        what reservations are allowed to be
     * @param username      the asking user
     * @param administrator whether that user is a Guacamole administrator
     * @param clock         source of the current time
     */
    public ReservationResource(UserContext context, ReservationStore store,
            Policy policy, String username, boolean administrator, Clock clock) {
        this.context = context;
        this.store = store;
        this.policy = policy;
        this.username = username;
        this.administrator = administrator;
        this.clock = clock;
    }

    private ReservationBook book() throws GuacamoleException {
        if (store instanceof ReservationBook book)
            return book;
        throw new GuacamoleUnsupportedException("Reservations are read-only on this server.");
    }

    private boolean canSee(String connectionId) throws GuacamoleException {
        return connectionId != null && context.getConnectionDirectory().get(connectionId) != null;
    }

    private void requireVisible(String connectionId) throws GuacamoleException {
        if (!canSee(connectionId))
            throw new GuacamoleResourceNotFoundException("No such connection.");
    }

    private static Instant instant(String value, String name) throws GuacamoleException {
        if (value == null || value.isBlank())
            throw new GuacamoleClientException("A reservation needs a " + name + " time.");
        try {
            return Instant.parse(value);
        }
        catch (DateTimeParseException e) {
            throw new GuacamoleClientException("The " + name + " time is not a valid timestamp.");
        }
    }

    private static String note(String value) throws GuacamoleException {
        if (value == null || value.isBlank())
            return null;
        if (value.length() > MAX_NOTE_LENGTH)
            throw new GuacamoleClientException("The note is limited to "
                    + MAX_NOTE_LENGTH + " characters.");
        return value.trim();
    }

    private void requireSensible(Instant start, Instant end) throws GuacamoleException {
        if (!end.isAfter(start))
            throw new GuacamoleClientException("A reservation must end after it starts.");
        if (!end.isAfter(clock.instant()))
            throw new GuacamoleClientException("A reservation cannot be entirely in the past.");

        // The limits are for sharing fairly; administrators may exceed them
        if (administrator)
            return;

        Duration maxLength = policy.maxLength();
        if (!maxLength.isZero() && Duration.between(start, end).compareTo(maxLength) > 0)
            throw new GuacamoleClientException("A reservation can be at most "
                    + plural(maxLength.toHours(), "hour") + " long.");

        Duration maxAhead = policy.maxAhead();
        if (!maxAhead.isZero() && start.isAfter(clock.instant().plus(maxAhead)))
            throw new GuacamoleClientException("A reservation can start at most "
                    + plural(maxAhead.toDays(), "day") + " from now.");

    }

    private static String plural(long count, String unit) {
        return count + " " + unit + (count == 1 ? "" : "s");
    }

    private View view(Reservation reservation) {
        View view = new View();
        view.id = reservation.id();
        view.connection = reservation.connectionId();
        view.username = reservation.username();
        view.start = reservation.start().toString();
        view.end = reservation.end().toString();
        view.note = reservation.note();
        view.mine = reservation.isHeldBy(username);
        view.editable = view.mine || administrator;
        return view;
    }

    /** The reservation with the given identifier, if the user may change it. */
    private Reservation editable(long id) throws GuacamoleException {

        Reservation reservation = book().find(id).orElse(null);
        if (reservation == null || !canSee(reservation.connectionId()))
            throw new GuacamoleResourceNotFoundException("No such reservation.");

        if (!administrator && !reservation.isHeldBy(username))
            throw new GuacamoleSecurityException("This reservation belongs to "
                    + reservation.username() + ".");

        return reservation;

    }

    @GET
    @Path("guaccal/reservations")
    public List<View> list(@QueryParam("connection") String connectionId,
            @QueryParam("from") String from, @QueryParam("to") String to)
            throws GuacamoleException {

        Instant now = clock.instant();
        Instant start = from != null ? instant(from, "from") : now.minus(DEFAULT_PAST);
        Instant end = to != null ? instant(to, "to") : now.plus(DEFAULT_AHEAD);

        if (connectionId != null)
            requireVisible(connectionId);

        List<View> views = new ArrayList<>();
        for (Reservation reservation : book().between(connectionId, start, end)) {
            if (connectionId != null || canSee(reservation.connectionId()))
                views.add(view(reservation));
        }
        return views;

    }

    @POST
    @Path("guaccal/reservations")
    public View create(Request request) throws GuacamoleException {

        if (request == null)
            throw new GuacamoleClientException("A reservation is required.");

        requireVisible(request.connection);

        Instant start = instant(request.start, "start");
        Instant end = instant(request.end, "end");
        requireSensible(start, end);

        // Only administrators may reserve on someone else's behalf
        String holder = username;
        if (request.username != null && !request.username.isBlank()
                && !request.username.equalsIgnoreCase(username)) {
            if (!administrator)
                throw new GuacamoleSecurityException("Only administrators may reserve for someone else.");
            holder = request.username.trim();
        }

        return view(book().create(request.connection, holder, start, end, note(request.note)));

    }

    @PUT
    @Path("guaccal/reservations/{id}")
    public View update(@PathParam("id") long id, Request request) throws GuacamoleException {

        if (request == null)
            throw new GuacamoleClientException("A reservation is required.");

        Reservation existing = editable(id);

        Instant start = request.start != null ? instant(request.start, "start") : existing.start();
        Instant end = request.end != null ? instant(request.end, "end") : existing.end();
        requireSensible(start, end);

        String note = request.note != null ? note(request.note) : existing.note();

        return view(book().update(id, start, end, note));

    }

    @DELETE
    @Path("guaccal/reservations/{id}")
    public void delete(@PathParam("id") long id) throws GuacamoleException {
        editable(id);
        book().delete(id);
    }

    /** The address token of the user's own calendar feed. */
    @GET
    @Path("guaccal/feed")
    public Feed feed() throws GuacamoleException {
        Feed feed = new Feed();
        feed.token = book().feedToken(username, false);
        return feed;
    }

    /** Replaces the user's calendar feed address; the old one stops working. */
    @POST
    @Path("guaccal/feed")
    public Feed replaceFeed() throws GuacamoleException {
        Feed feed = new Feed();
        feed.token = book().feedToken(username, true);
        return feed;
    }

}
