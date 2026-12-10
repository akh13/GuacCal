package io.github.akh13.guaccal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.GuacamoleResourceConflictException;
import org.apache.guacamole.net.GuacamoleTunnel;
import org.apache.guacamole.net.auth.Connection;
import org.apache.guacamole.net.auth.DelegatingConnection;
import org.apache.guacamole.protocol.GuacamoleClientInformation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One user's view of a connection. It reports the connection's reservations
 * as read-only attributes, refuses to connect anyone but the holder while a
 * reservation is in force, and hands sessions to the registry that ends
 * them when someone else's reservation starts.
 */
public class GuacCalConnection extends DelegatingConnection {

    private static final Logger logger = LoggerFactory.getLogger(GuacCalConnection.class);

    /** Prefix shared by every attribute this extension computes. */
    public static final String ATTR_PREFIX = "guaccal-";

    /** Username the displayed reservation (current, else next) belongs to. */
    public static final String ATTR_RESERVED_BY = ATTR_PREFIX + "reserved-by";

    /** Note the holder left on the displayed reservation, if any. */
    public static final String ATTR_RESERVED_NOTE = ATTR_PREFIX + "reserved-note";

    /** ISO-8601 instant at which the displayed reservation starts. */
    public static final String ATTR_RESERVED_FROM = ATTR_PREFIX + "reserved-from";

    /** ISO-8601 instant at which the displayed reservation ends. */
    public static final String ATTR_RESERVED_UNTIL = ATTR_PREFIX + "reserved-until";

    /** "true" if the displayed reservation is in force right now. */
    public static final String ATTR_RESERVED_NOW = ATTR_PREFIX + "reserved-now";

    /**
     * Username of the next person this user has to make way for: the holder
     * of the earliest unfinished reservation that is not this user's own.
     */
    public static final String ATTR_YIELD_TO = ATTR_PREFIX + "yield-to";

    /** ISO-8601 instant at which that reservation starts. */
    public static final String ATTR_YIELD_AT = ATTR_PREFIX + "yield-at";

    /** ISO-8601 instant at which that reservation ends. */
    public static final String ATTR_YIELD_UNTIL = ATTR_PREFIX + "yield-until";

    /** Whole seconds until that reservation starts; 0 if it already has. */
    public static final String ATTR_YIELD_IN = ATTR_PREFIX + "yield-in";

    /** "true" once that reservation is close enough to warn about. */
    public static final String ATTR_YIELD_WARNING = ATTR_PREFIX + "yield-warning";

    /** "true" if this user's session will be ended when that reservation starts. */
    public static final String ATTR_YIELD_KICK = ATTR_PREFIX + "yield-kick";

    /** Comma-separated usernames of everyone connected right now, if anyone is. */
    public static final String ATTR_IN_USE_BY = ATTR_PREFIX + "in-use-by";

    private final ReservationStore store;
    private final SessionRegistry sessions;
    private final Policy policy;
    private final String username;
    private final boolean administrator;
    private final Clock clock;

    /**
     * @param connection    the connection to wrap
     * @param store         where reservations come from
     * @param sessions      where sessions that reservations may end are registered
     * @param policy        what reservations are allowed to do
     * @param username      the user this view of the connection belongs to
     * @param administrator whether that user is a Guacamole administrator
     * @param clock         source of the current time
     */
    public GuacCalConnection(Connection connection, ReservationStore store,
            SessionRegistry sessions, Policy policy, String username,
            boolean administrator, Clock clock) {
        super(connection);
        this.store = store;
        this.sessions = sessions;
        this.policy = policy;
        this.username = username;
        this.administrator = administrator;
        this.clock = clock;
    }

    /** The wrapped connection, for handing back to the underlying directory. */
    public Connection getUnderlyingConnection() {
        return getDelegateConnection();
    }

    @Override
    public Map<String, String> getAttributes() {

        Map<String, String> attributes = new HashMap<>(super.getAttributes());

        Instant now = clock.instant();
        List<Reservation> upcoming = store.upcoming(getIdentifier(), now);

        // The reservation everyone sees on the connection: current, else next
        upcoming.stream().findFirst().ifPresent(reservation -> {
            attributes.put(ATTR_RESERVED_BY, reservation.username());
            attributes.put(ATTR_RESERVED_FROM, reservation.start().toString());
            attributes.put(ATTR_RESERVED_UNTIL, reservation.end().toString());
            attributes.put(ATTR_RESERVED_NOW, Boolean.toString(reservation.isActiveAt(now)));
            if (reservation.note() != null && !reservation.note().isBlank())
                attributes.put(ATTR_RESERVED_NOTE, reservation.note().strip());
        });

        // The reservation this particular user has to make way for
        upcoming.stream().filter(r -> !r.isHeldBy(username)).findFirst().ifPresent(reservation -> {
            long seconds = Math.max(0, Duration.between(now, reservation.start()).toSeconds());
            boolean warning = !policy.warning().isZero() && seconds <= policy.warning().toSeconds();
            attributes.put(ATTR_YIELD_TO, reservation.username());
            attributes.put(ATTR_YIELD_AT, reservation.start().toString());
            attributes.put(ATTR_YIELD_UNTIL, reservation.end().toString());
            attributes.put(ATTR_YIELD_IN, Long.toString(seconds));
            attributes.put(ATTR_YIELD_WARNING, Boolean.toString(warning));
            attributes.put(ATTR_YIELD_KICK, Boolean.toString(policy.disconnects(administrator)));
        });

        List<String> users = sessions.usersOn(getIdentifier());
        if (!users.isEmpty())
            attributes.put(ATTR_IN_USE_BY, String.join(", ", users));

        return attributes;

    }

    @Override
    public void setAttributes(Map<String, String> attributes) {

        // The reservation attributes are computed, never stored
        Map<String, String> stored = new HashMap<>(attributes);
        stored.keySet().removeIf(name -> name.startsWith(ATTR_PREFIX));

        super.setAttributes(stored);

    }

    @Override
    public GuacamoleTunnel connect(GuacamoleClientInformation info,
            Map<String, String> tokens) throws GuacamoleException {

        Optional<Reservation> current = store.current(getIdentifier(), clock.instant());

        if (current.isPresent() && policy.refuses(administrator)
                && !current.get().isHeldBy(username)) {
            Reservation reservation = current.get();
            logger.info("Denied \"{}\" access to connection \"{}\": reserved for \"{}\" until {}.",
                    username, getIdentifier(), reservation.username(), reservation.end());
            throw new GuacamoleResourceConflictException("This system is currently "
                    + "reserved for " + reservation.username() + ".");
        }

        GuacamoleTunnel tunnel = super.connect(info, tokens);

        sessions.track(tunnel, getIdentifier(), username, policy.disconnects(administrator));

        return tunnel;

    }

}
