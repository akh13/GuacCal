package io.github.akh13.guaccal;

import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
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
 * A connection that reports its current or next reservation as read-only
 * attributes, and refuses to connect anyone but the holder (or an exempt
 * user) while a reservation is in force.
 */
public class GuacCalConnection extends DelegatingConnection {

    private static final Logger logger = LoggerFactory.getLogger(GuacCalConnection.class);

    /** Username the displayed reservation belongs to. */
    public static final String ATTR_RESERVED_BY = "guaccal-reserved-by";

    /** ISO-8601 instant at which the displayed reservation starts. */
    public static final String ATTR_RESERVED_FROM = "guaccal-reserved-from";

    /** ISO-8601 instant at which the displayed reservation ends. */
    public static final String ATTR_RESERVED_UNTIL = "guaccal-reserved-until";

    /** "true" if the displayed reservation is in force right now. */
    public static final String ATTR_RESERVED_NOW = "guaccal-reserved-now";

    private final ReservationStore store;
    private final String username;
    private final boolean exempt;
    private final Clock clock;

    /**
     * @param connection the connection to wrap
     * @param store      where reservations come from
     * @param username   the user this view of the connection belongs to
     * @param exempt     whether that user may connect despite reservations
     * @param clock      source of the current time
     */
    public GuacCalConnection(Connection connection, ReservationStore store,
            String username, boolean exempt, Clock clock) {
        super(connection);
        this.store = store;
        this.username = username;
        this.exempt = exempt;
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
        Optional<Reservation> current = store.current(getIdentifier(), now);
        Optional<Reservation> shown = current.isPresent()
                ? current : store.next(getIdentifier(), now);

        shown.ifPresent(reservation -> {
            attributes.put(ATTR_RESERVED_BY, reservation.username());
            attributes.put(ATTR_RESERVED_FROM, reservation.start().toString());
            attributes.put(ATTR_RESERVED_UNTIL, reservation.end().toString());
            attributes.put(ATTR_RESERVED_NOW, Boolean.toString(current.isPresent()));
        });

        return attributes;

    }

    @Override
    public void setAttributes(Map<String, String> attributes) {

        // The reservation attributes are computed, never stored
        Map<String, String> stored = new HashMap<>(attributes);
        stored.remove(ATTR_RESERVED_BY);
        stored.remove(ATTR_RESERVED_FROM);
        stored.remove(ATTR_RESERVED_UNTIL);
        stored.remove(ATTR_RESERVED_NOW);

        super.setAttributes(stored);

    }

    @Override
    public GuacamoleTunnel connect(GuacamoleClientInformation info,
            Map<String, String> tokens) throws GuacamoleException {

        Optional<Reservation> current = store.current(getIdentifier(), clock.instant());

        if (current.isPresent() && !exempt && !current.get().isHeldBy(username)) {
            Reservation reservation = current.get();
            logger.info("Denied \"{}\" access to connection \"{}\": reserved for \"{}\" until {}.",
                    username, getIdentifier(), reservation.username(), reservation.end());
            throw new GuacamoleResourceConflictException("This system is currently "
                    + "reserved for " + reservation.username() + ".");
        }

        return super.connect(info, tokens);

    }

}
