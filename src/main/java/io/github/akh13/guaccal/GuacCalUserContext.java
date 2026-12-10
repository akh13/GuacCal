package io.github.akh13.guaccal;

import java.time.Clock;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.net.auth.Connection;
import org.apache.guacamole.net.auth.DecoratingDirectory;
import org.apache.guacamole.net.auth.DelegatingUserContext;
import org.apache.guacamole.net.auth.Directory;
import org.apache.guacamole.net.auth.UserContext;

/**
 * A user's view of Guacamole in which every connection is reservation-aware.
 */
public class GuacCalUserContext extends DelegatingUserContext {

    private final ReservationStore store;
    private final SessionRegistry sessions;
    private final Policy policy;
    private final String username;
    private final boolean administrator;
    private final Clock clock;

    /**
     * @param context       the user context to wrap
     * @param store         where reservations come from
     * @param sessions      where sessions that reservations may end are registered
     * @param policy        what reservations are allowed to do
     * @param username      the user this context belongs to
     * @param administrator whether that user is a Guacamole administrator
     * @param clock         source of the current time
     */
    public GuacCalUserContext(UserContext context, ReservationStore store,
            SessionRegistry sessions, Policy policy, String username,
            boolean administrator, Clock clock) {
        super(context);
        this.store = store;
        this.sessions = sessions;
        this.policy = policy;
        this.username = username;
        this.administrator = administrator;
        this.clock = clock;
    }

    /**
     * The calendar's web API. It is served under the wrapped data source's
     * own extension path, in a "guaccal" folder of its own.
     */
    @Override
    public Object getResource() throws GuacamoleException {
        return new ReservationResource(this, store, policy, username, administrator, clock);
    }

    @Override
    public Directory<Connection> getConnectionDirectory() throws GuacamoleException {
        return new DecoratingDirectory<Connection>(super.getConnectionDirectory()) {

            @Override
            protected Connection decorate(Connection connection) {
                return new GuacCalConnection(connection, store, sessions, policy,
                        username, administrator, clock);
            }

            @Override
            protected Connection undecorate(Connection connection) {
                if (connection instanceof GuacCalConnection wrapped)
                    return wrapped.getUnderlyingConnection();
                return connection;
            }

        };
    }

}
