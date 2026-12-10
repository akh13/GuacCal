package io.github.akh13.guaccal;

import java.time.Clock;
import java.time.Duration;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.environment.Environment;
import org.apache.guacamole.environment.LocalEnvironment;
import org.apache.guacamole.net.auth.AbstractAuthenticationProvider;
import org.apache.guacamole.net.auth.AuthenticatedUser;
import org.apache.guacamole.net.auth.Credentials;
import org.apache.guacamole.net.auth.UserContext;
import org.apache.guacamole.net.auth.permission.SystemPermission;
import org.apache.guacamole.properties.BooleanGuacamoleProperty;
import org.apache.guacamole.properties.IntegerGuacamoleProperty;
import org.apache.guacamole.properties.StringGuacamoleProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Entry point of the extension. It authenticates nobody itself; it wraps
 * the user contexts produced by the other extensions so that every
 * connection becomes reservation-aware.
 */
public class GuacCalAuthenticationProvider extends AbstractAuthenticationProvider {

    private static final Logger logger =
            LoggerFactory.getLogger(GuacCalAuthenticationProvider.class);

    /**
     * Fixed reservations for testing, in the format documented on
     * {@link StaticReservationStore}.
     */
    private static final StringGuacamoleProperty TEST_RESERVATIONS =
            new StringGuacamoleProperty() {
                @Override
                public String getName() { return "guaccal-test-reservations"; }
            };

    /**
     * Whether reservations stop other users from connecting. When false,
     * reservations are only displayed. Defaults to true.
     */
    private static final BooleanGuacamoleProperty ENFORCE =
            new BooleanGuacamoleProperty() {
                @Override
                public String getName() { return "guaccal-enforce"; }
            };

    /**
     * Whether Guacamole administrators may connect to a system that is
     * reserved for someone else. Defaults to true.
     */
    private static final BooleanGuacamoleProperty ADMINS_EXEMPT =
            new BooleanGuacamoleProperty() {
                @Override
                public String getName() { return "guaccal-admins-exempt"; }
            };

    /**
     * Whether people already connected are disconnected when someone
     * else's reservation starts. Only applies when enforcing. Defaults
     * to true.
     */
    private static final BooleanGuacamoleProperty KICK =
            new BooleanGuacamoleProperty() {
                @Override
                public String getName() { return "guaccal-kick"; }
            };

    /**
     * How many minutes before a reservation the people connected are
     * warned. Zero turns warnings off. Defaults to 30.
     */
    private static final IntegerGuacamoleProperty WARNING_MINUTES =
            new IntegerGuacamoleProperty() {
                @Override
                public String getName() { return "guaccal-warning-minutes"; }
            };

    private final ReservationStore store;
    private final SessionRegistry sessions;
    private final Policy policy;
    private final Clock clock = Clock.systemUTC();

    public GuacCalAuthenticationProvider() throws GuacamoleException {

        Environment environment = LocalEnvironment.getInstance();

        policy = new Policy(
                environment.getProperty(ENFORCE, true),
                environment.getProperty(KICK, true),
                Duration.ofMinutes(Math.max(0, environment.getProperty(WARNING_MINUTES, 30))),
                environment.getProperty(ADMINS_EXEMPT, true));

        ReservationStore parsed;
        try {
            parsed = StaticReservationStore.parse(environment.getProperty(TEST_RESERVATIONS));
        }
        catch (IllegalArgumentException e) {
            logger.error("guaccal: ignoring \"{}\": {}", TEST_RESERVATIONS.getName(), e.getMessage());
            parsed = StaticReservationStore.parse(null);
        }
        store = parsed;
        sessions = new SessionRegistry(store, clock);

        logger.info("guaccal: loaded ({}).", policy);

    }

    @Override
    public String getIdentifier() {
        return "guaccal";
    }

    @Override
    public UserContext decorate(UserContext context, AuthenticatedUser authenticatedUser,
            Credentials credentials) throws GuacamoleException {

        return new GuacCalUserContext(context, store, sessions, policy,
                authenticatedUser.getIdentifier(), isAdministrator(context), clock);

    }

    @Override
    public UserContext redecorate(UserContext decorated, UserContext context,
            AuthenticatedUser authenticatedUser, Credentials credentials)
            throws GuacamoleException {
        return decorate(context, authenticatedUser, credentials);
    }

    @Override
    public void shutdown() {
        sessions.shutdown();
    }

    /**
     * Whether the owner of the given context is a Guacamole administrator.
     * A failure to find out counts as "no", so an error can never grant
     * an exemption.
     */
    private boolean isAdministrator(UserContext context) {
        try {
            return context.self().getEffectivePermissions().getSystemPermissions()
                    .hasPermission(SystemPermission.Type.ADMINISTER);
        }
        catch (GuacamoleException e) {
            logger.warn("guaccal: could not read permissions, treating user as non-admin: {}",
                    e.getMessage());
            return false;
        }
    }

}
