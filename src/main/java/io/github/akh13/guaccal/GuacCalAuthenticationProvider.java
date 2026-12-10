package io.github.akh13.guaccal;

import java.time.Clock;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.environment.Environment;
import org.apache.guacamole.environment.LocalEnvironment;
import org.apache.guacamole.net.auth.AbstractAuthenticationProvider;
import org.apache.guacamole.net.auth.AuthenticatedUser;
import org.apache.guacamole.net.auth.Credentials;
import org.apache.guacamole.net.auth.UserContext;
import org.apache.guacamole.net.auth.permission.SystemPermission;
import org.apache.guacamole.properties.BooleanGuacamoleProperty;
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

    private final ReservationStore store;
    private final boolean enforce;
    private final boolean adminsExempt;
    private final Clock clock = Clock.systemUTC();

    public GuacCalAuthenticationProvider() throws GuacamoleException {

        Environment environment = LocalEnvironment.getInstance();

        enforce = environment.getProperty(ENFORCE, true);
        adminsExempt = environment.getProperty(ADMINS_EXEMPT, true);

        ReservationStore parsed;
        try {
            parsed = StaticReservationStore.parse(environment.getProperty(TEST_RESERVATIONS));
        }
        catch (IllegalArgumentException e) {
            logger.error("guaccal: ignoring \"{}\": {}", TEST_RESERVATIONS.getName(), e.getMessage());
            parsed = StaticReservationStore.parse(null);
        }
        store = parsed;

        logger.info("guaccal: loaded (enforce={}, admins exempt={}).", enforce, adminsExempt);

    }

    @Override
    public String getIdentifier() {
        return "guaccal";
    }

    @Override
    public UserContext decorate(UserContext context, AuthenticatedUser authenticatedUser,
            Credentials credentials) throws GuacamoleException {

        String username = authenticatedUser.getIdentifier();
        boolean exempt = !enforce || (adminsExempt && isAdministrator(context));

        return new GuacCalUserContext(context, store, username, exempt, clock);

    }

    @Override
    public UserContext redecorate(UserContext decorated, UserContext context,
            AuthenticatedUser authenticatedUser, Credentials credentials)
            throws GuacamoleException {
        return decorate(context, authenticatedUser, credentials);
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
