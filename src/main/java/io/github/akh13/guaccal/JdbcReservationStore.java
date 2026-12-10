package io.github.akh13.guaccal;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.security.SecureRandom;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.guacamole.GuacamoleClientException;
import org.apache.guacamole.GuacamoleException;
import org.apache.guacamole.GuacamoleResourceConflictException;
import org.apache.guacamole.GuacamoleResourceNotFoundException;
import org.apache.guacamole.GuacamoleServerException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reservations kept in a table of Guacamole's own PostgreSQL database.
 * The database itself refuses overlapping reservations for a connection,
 * so two people booking at once cannot both succeed.
 */
public class JdbcReservationStore implements ReservationBook {

    private static final Logger logger = LoggerFactory.getLogger(JdbcReservationStore.class);

    /**
     * How long the list of unfinished reservations is reused, in
     * milliseconds. Every connection shown and every open session asks
     * for it, far more often than it changes.
     */
    private static final long CACHE_MILLIS = 5000;

    /** SQLSTATE reported when an exclusion constraint refuses a row. */
    private static final String EXCLUSION_VIOLATION = "23P01";

    /** SQLSTATE reported when a referenced row does not exist. */
    private static final String FOREIGN_KEY_VIOLATION = "23503";

    private static final String[] SCHEMA = {

        // Lets an exclusion constraint compare plain integers
        "CREATE EXTENSION IF NOT EXISTS btree_gist",

        "CREATE TABLE IF NOT EXISTS guaccal_reservation ("
            + " reservation_id BIGSERIAL PRIMARY KEY,"
            + " connection_id INTEGER NOT NULL"
            + "     REFERENCES guacamole_connection (connection_id) ON DELETE CASCADE,"
            + " username TEXT NOT NULL,"
            + " start_time TIMESTAMPTZ NOT NULL,"
            + " end_time TIMESTAMPTZ NOT NULL,"
            + " note TEXT,"
            + " created_time TIMESTAMPTZ NOT NULL DEFAULT now(),"
            + " CONSTRAINT guaccal_reservation_order CHECK (end_time > start_time),"
            + " CONSTRAINT guaccal_reservation_no_overlap EXCLUDE USING gist"
            + "     (connection_id WITH =, tstzrange(start_time, end_time) WITH &&)"
            + ")",

        "CREATE TABLE IF NOT EXISTS guaccal_feed ("
            + " username TEXT PRIMARY KEY,"
            + " token TEXT NOT NULL UNIQUE,"
            + " created_time TIMESTAMPTZ NOT NULL DEFAULT now()"
            + ")"

    };

    private static final String COLUMNS =
            "reservation_id, connection_id, username, start_time, end_time, note";

    private final String url;
    private final String username;
    private final String password;

    private volatile Map<String, List<Reservation>> unfinished = Map.of();
    private volatile long loadedAt = 0;

    /**
     * Connects to the database and makes sure the reservation table exists.
     *
     * @throws GuacamoleException if the database cannot be reached or prepared
     */
    public JdbcReservationStore(String hostname, int port, String database,
            String username, String password) throws GuacamoleException {

        this.url = "jdbc:postgresql://" + hostname + ":" + port + "/" + database;
        this.username = username;
        this.password = password;

        try {
            Class.forName("org.postgresql.Driver");
        }
        catch (ClassNotFoundException e) {
            throw new GuacamoleServerException("The bundled PostgreSQL driver is missing.", e);
        }

        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            for (String sql : SCHEMA)
                statement.execute(sql);
        }
        catch (SQLException e) {
            throw new GuacamoleServerException("Could not prepare the reservation table"
                    + " (the btree_gist extension must be installable or already installed): "
                    + e.getMessage(), e);
        }

    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, username, password);
    }

    private static Reservation read(ResultSet row) throws SQLException {
        return new Reservation(
                row.getLong("reservation_id"),
                Integer.toString(row.getInt("connection_id")),
                row.getString("username"),
                row.getObject("start_time", OffsetDateTime.class).toInstant(),
                row.getObject("end_time", OffsetDateTime.class).toInstant(),
                row.getString("note"));
    }

    private static OffsetDateTime timestamp(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static int connectionNumber(String connectionId) throws GuacamoleException {
        try {
            return Integer.parseInt(connectionId);
        }
        catch (NumberFormatException e) {
            throw new GuacamoleClientException("This connection cannot be reserved.");
        }
    }

    @Override
    public List<Reservation> upcoming(String connectionId, Instant when) {

        if (System.currentTimeMillis() - loadedAt > CACHE_MILLIS)
            reload();

        return unfinished.getOrDefault(connectionId, List.of()).stream()
                .filter(r -> r.end().isAfter(when))
                .toList();

    }

    /**
     * Re-reads every unfinished reservation. If the database cannot be
     * read, the previous list stays in use.
     */
    private synchronized void reload() {

        if (System.currentTimeMillis() - loadedAt <= CACHE_MILLIS)
            return;

        Map<String, List<Reservation>> loaded = new HashMap<>();
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement("SELECT " + COLUMNS
                     + " FROM guaccal_reservation WHERE end_time > now() ORDER BY start_time");
             ResultSet rows = statement.executeQuery()) {

            while (rows.next()) {
                Reservation reservation = read(rows);
                loaded.computeIfAbsent(reservation.connectionId(), id -> new ArrayList<>())
                        .add(reservation);
            }
            unfinished = loaded;

        }
        catch (SQLException e) {
            logger.warn("guaccal: could not read reservations, using the last known list: {}",
                    e.getMessage());
        }

        loadedAt = System.currentTimeMillis();

    }

    /** Makes the next question about unfinished reservations hit the database. */
    private void changed() {
        loadedAt = 0;
    }

    @Override
    public List<Reservation> between(String connectionId, Instant from, Instant to)
            throws GuacamoleException {

        String sql = "SELECT " + COLUMNS + " FROM guaccal_reservation"
                + " WHERE end_time > ? AND start_time < ?"
                + (connectionId != null ? " AND connection_id = ?" : "")
                + " ORDER BY start_time";

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {

            statement.setObject(1, timestamp(from));
            statement.setObject(2, timestamp(to));
            if (connectionId != null)
                statement.setInt(3, connectionNumber(connectionId));

            List<Reservation> found = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next())
                    found.add(read(rows));
            }
            return found;

        }
        catch (SQLException e) {
            throw new GuacamoleServerException("Could not read reservations.", e);
        }

    }

    @Override
    public Optional<Reservation> find(long id) throws GuacamoleException {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement("SELECT " + COLUMNS
                     + " FROM guaccal_reservation WHERE reservation_id = ?")) {

            statement.setLong(1, id);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(read(rows)) : Optional.empty();
            }

        }
        catch (SQLException e) {
            throw new GuacamoleServerException("Could not read the reservation.", e);
        }
    }

    @Override
    public Reservation create(String connectionId, String holder, Instant start,
            Instant end, String note) throws GuacamoleException {

        int connectionNumber = connectionNumber(connectionId);

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO guaccal_reservation"
                     + " (connection_id, username, start_time, end_time, note)"
                     + " VALUES (?, ?, ?, ?, ?) RETURNING " + COLUMNS)) {

            statement.setInt(1, connectionNumber);
            statement.setString(2, holder);
            statement.setObject(3, timestamp(start));
            statement.setObject(4, timestamp(end));
            statement.setString(5, note);

            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                changed();
                return read(rows);
            }

        }
        catch (SQLException e) {
            throw explain(e, connectionId, start, end, null);
        }

    }

    @Override
    public Reservation update(long id, Instant start, Instant end, String note)
            throws GuacamoleException {

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE guaccal_reservation SET start_time = ?, end_time = ?, note = ?"
                     + " WHERE reservation_id = ? RETURNING " + COLUMNS)) {

            statement.setObject(1, timestamp(start));
            statement.setObject(2, timestamp(end));
            statement.setString(3, note);
            statement.setLong(4, id);

            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next())
                    throw new GuacamoleResourceNotFoundException("No such reservation.");
                changed();
                return read(rows);
            }

        }
        catch (SQLException e) {
            String connectionId = find(id).map(Reservation::connectionId).orElse(null);
            throw explain(e, connectionId, start, end, id);
        }

    }

    @Override
    public boolean delete(long id) throws GuacamoleException {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "DELETE FROM guaccal_reservation WHERE reservation_id = ?")) {

            statement.setLong(1, id);
            boolean deleted = statement.executeUpdate() > 0;
            changed();
            return deleted;

        }
        catch (SQLException e) {
            throw new GuacamoleServerException("Could not delete the reservation.", e);
        }
    }

    @Override
    public List<NamedReservation> heldBy(String holder, Instant from) throws GuacamoleException {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT r.reservation_id, r.connection_id, r.username, r.start_time,"
                     + " r.end_time, r.note, c.connection_name"
                     + " FROM guaccal_reservation r"
                     + " JOIN guacamole_connection c ON c.connection_id = r.connection_id"
                     + " WHERE lower(r.username) = lower(?) AND r.end_time > ?"
                     + " ORDER BY r.start_time")) {

            statement.setString(1, holder);
            statement.setObject(2, timestamp(from));

            List<NamedReservation> found = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next())
                    found.add(new NamedReservation(read(rows), rows.getString("connection_name")));
            }
            return found;

        }
        catch (SQLException e) {
            throw new GuacamoleServerException("Could not read reservations.", e);
        }
    }

    @Override
    public String feedToken(String owner, boolean replace) throws GuacamoleException {

        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String fresh = Base64.getUrlEncoder().withoutPadding().encodeToString(random);

        // Keeps the existing token unless asked to replace it
        String sql = "INSERT INTO guaccal_feed (username, token) VALUES (?, ?)"
                + " ON CONFLICT (username) DO UPDATE SET token = "
                + (replace ? "EXCLUDED.token, created_time = now()" : "guaccal_feed.token")
                + " RETURNING token";

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {

            statement.setString(1, owner);
            statement.setString(2, fresh);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getString(1);
            }

        }
        catch (SQLException e) {
            throw new GuacamoleServerException("Could not prepare the calendar feed.", e);
        }

    }

    @Override
    public Optional<String> feedOwner(String token) throws GuacamoleException {
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT username FROM guaccal_feed WHERE token = ?")) {

            statement.setString(1, token);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(rows.getString(1)) : Optional.empty();
            }

        }
        catch (SQLException e) {
            throw new GuacamoleServerException("Could not read the calendar feed.", e);
        }
    }

    /**
     * Turns a failed write into an error people can act on. An overlap is
     * reported with whoever already holds the time.
     */
    private GuacamoleException explain(SQLException e, String connectionId,
            Instant start, Instant end, Long ignoredId) {

        if (FOREIGN_KEY_VIOLATION.equals(e.getSQLState()))
            return new GuacamoleResourceNotFoundException("No such connection.");

        if (!EXCLUSION_VIOLATION.equals(e.getSQLState()) || connectionId == null)
            return new GuacamoleServerException("Could not save the reservation.", e);

        try {
            for (Reservation other : between(connectionId, start, end)) {
                if (!other.id().equals(ignoredId))
                    return new GuacamoleResourceConflictException("That time overlaps a"
                            + " reservation held by " + other.username() + ".");
            }
        }
        catch (GuacamoleException lookupFailure) {
            // Fall through to the unnamed message
        }

        return new GuacamoleResourceConflictException("That time overlaps another reservation.");

    }

}
