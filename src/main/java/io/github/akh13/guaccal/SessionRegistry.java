package io.github.akh13.guaccal;

import java.time.Clock;
import java.util.Iterator;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.net.GuacamoleTunnel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps track of open sessions that must end when someone else's
 * reservation starts, and ends them when it does.
 */
public class SessionRegistry {

    private static final Logger logger = LoggerFactory.getLogger(SessionRegistry.class);

    /** How often open sessions are checked against the reservations. */
    private static final long SWEEP_SECONDS = 5;

    private record Session(GuacamoleTunnel tunnel, String connectionId, String username) {}

    private final Queue<Session> sessions = new ConcurrentLinkedQueue<>();
    private final ReservationStore store;
    private final Clock clock;
    private final ScheduledExecutorService executor;

    public SessionRegistry(ReservationStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "guaccal-sessions");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::sweep, SWEEP_SECONDS, SWEEP_SECONDS, TimeUnit.SECONDS);
    }

    /** Starts watching a session that reservations are allowed to end. */
    public void track(GuacamoleTunnel tunnel, String connectionId, String username) {
        sessions.add(new Session(tunnel, connectionId, username));
    }

    /** Ends every watched session whose connection is now reserved for someone else. */
    void sweep() {
        try {
            for (Iterator<Session> i = sessions.iterator(); i.hasNext();) {

                Session session = i.next();
                if (!session.tunnel().isOpen()) {
                    i.remove();
                    continue;
                }

                Optional<Reservation> current = store.current(session.connectionId(), clock.instant());
                if (current.isEmpty() || current.get().isHeldBy(session.username()))
                    continue;

                logger.info("Ending \"{}\"'s session on connection \"{}\": reserved for \"{}\" until {}.",
                        session.username(), session.connectionId(),
                        current.get().username(), current.get().end());

                try {
                    session.tunnel().close();
                }
                catch (GuacamoleException e) {
                    logger.warn("guaccal: could not close a session on connection \"{}\": {}",
                            session.connectionId(), e.getMessage());
                }
                i.remove();

            }
        }
        catch (RuntimeException e) {
            // A failed sweep must not stop the ones after it
            logger.warn("guaccal: session check failed: {}", e.getMessage());
        }
    }

    /** Stops checking. Open sessions are left alone. */
    public void shutdown() {
        executor.shutdownNow();
    }

}
