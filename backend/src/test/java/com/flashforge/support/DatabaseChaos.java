package com.flashforge.support;

import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;

import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Database faults for the chaos tests (TEST-009, {@code TestingStrategy.md} §8), injected from the test side only:
 * nothing in the application knows about them.
 *
 * <ul>
 *   <li><b>Gate:</b> a trigger that makes a chosen write wait for an advisory lock the test holds. The application's
 *       transaction then stops at that exact statement, after its earlier writes, until the test lets it go or kills
 *       it. {@link #awaitGatedBackend()} waits on {@code pg_stat_activity} until it is there.</li>
 *   <li><b>Kill:</b> {@link #terminate(int)} ends one session with {@code pg_terminate_backend}: the client gets
 *       {@code 57P01} (the signal a PostgreSQL restart sends) and PostgreSQL rolls the open transaction back, as for
 *       a process or connection that dies.</li>
 *   <li><b>Outage:</b> {@link #startOutage()} stops the database accepting connections ({@code ALLOW_CONNECTIONS
 *       false}) and ends every other session; {@link #endOutage()} brings it back.</li>
 * </ul>
 *
 * <p>Everything runs on an own JDBC connection to the test database, opened directly with the container's
 * credentials, so the test can still read and repair the database while the application's pools have no
 * connection. {@link #close()} always ends an outage, lets the gate go, drops the trigger and closes the
 * connection, so a failed test does not leave the shared container unusable.
 */
public final class DatabaseChaos implements AutoCloseable {

    /** The advisory lock key of the gate; any value no application code uses. */
    private static final long GATE_KEY = 7_009_001L;

    private static final String GATE_FUNCTION = "chaos_gate";
    private static final Duration WAIT = Duration.ofSeconds(30);

    private final Connection connection;
    private final JdbcClient sql;
    private final int ownPid;
    private final JdbcConnectionDetails details;
    private String gateTrigger;
    private String gateTable;
    private boolean outage;

    private DatabaseChaos(Connection connection, JdbcConnectionDetails details) {
        this.connection = connection;
        this.details = details;
        this.sql = JdbcClient.create(new SingleConnectionDataSource(connection, true));
        this.ownPid = sql.sql("SELECT pg_backend_pid()").query(Integer.class).single();
    }

    /** Opens the chaos connection to the database the application uses. */
    public static DatabaseChaos open(JdbcConnectionDetails details) {
        try {
            Connection connection = DriverManager.getConnection(details.getJdbcUrl(), details.getUsername(),
                    details.getPassword());
            connection.setAutoCommit(true);
            // The core tables, as on the application's pools (flashforge.datasource.*.schema).
            connection.setSchema("flashforge");
            return new DatabaseChaos(connection, details);
        } catch (SQLException failure) {
            throw new IllegalStateException("Cannot open the chaos connection", failure);
        }
    }

    /** Reads and writes on the chaos connection; usable during an outage. */
    public JdbcClient sql() {
        return sql;
    }

    /**
     * Installs the gate: every row written by {@code event} on {@code table} that matches {@code condition} (a
     * trigger {@code WHEN} condition on {@code NEW} or {@code OLD}) waits for the gate first. The gate is closed
     * until {@link #openGate()}.
     *
     * @param event {@code INSERT}, {@code UPDATE} or {@code DELETE}
     */
    public void installGate(String table, String event, String condition) {
        if (gateTrigger != null) {
            throw new IllegalStateException("A gate is installed already");
        }
        sql.sql("SELECT pg_advisory_lock(" + GATE_KEY + ")").query().singleRow();
        sql.sql("CREATE OR REPLACE FUNCTION " + GATE_FUNCTION + "() RETURNS trigger LANGUAGE plpgsql AS $$"
                + " BEGIN PERFORM pg_advisory_xact_lock_shared(" + GATE_KEY + "); RETURN NULL; END; $$").update();
        gateTrigger = "chaos_gate_" + table;
        gateTable = table;
        sql.sql("CREATE TRIGGER " + gateTrigger + " AFTER " + event + " ON " + table
                + " FOR EACH ROW WHEN (" + condition + ") EXECUTE FUNCTION " + GATE_FUNCTION + "()").update();
    }

    /**
     * Waits until exactly one other session waits at the gate and returns its process ID. That session is inside
     * its transaction, at the gated write, with every earlier write of the transaction done.
     */
    public int awaitGatedBackend() {
        return await("a session waiting at the chaos gate").atMost(WAIT).pollInterval(Duration.ofMillis(20))
                .until(this::gatedBackends, pids -> pids.size() == 1).getFirst();
    }

    private List<Integer> gatedBackends() {
        return sql.sql("""
                        SELECT pid FROM pg_stat_activity
                         WHERE wait_event_type = 'Lock' AND wait_event = 'advisory' AND pid <> :own
                        """).param("own", ownPid).query(Integer.class).list();
    }

    /** The tables the session holds a write lock on: what its open transaction has written so far. */
    public List<String> tablesWrittenBy(int pid) {
        return sql.sql("""
                        SELECT c.relname FROM pg_locks l JOIN pg_class c ON c.oid = l.relation
                         WHERE l.pid = :pid AND l.mode = 'RowExclusiveLock' AND c.relkind = 'r'
                         ORDER BY c.relname
                        """).param("pid", pid).query(String.class).list();
    }

    /** Lets every session waiting at the gate go on. */
    public void openGate() {
        sql.sql("SELECT pg_advisory_unlock_all()").query().singleRow();
    }

    /** Drops the gate trigger (and opens the gate). */
    public void removeGate() {
        openGate();
        if (gateTrigger != null) {
            sql.sql("DROP TRIGGER IF EXISTS " + gateTrigger + " ON " + gateTable).update();
            sql.sql("DROP FUNCTION IF EXISTS " + GATE_FUNCTION + "()").update();
            gateTrigger = null;
            gateTable = null;
        }
    }

    /**
     * Kills one session as a crash or a lost connection would, and waits until it is gone: its open transaction is
     * rolled back by then.
     */
    public void terminate(int pid) {
        Boolean terminated = sql.sql("SELECT pg_terminate_backend(:pid, 10000)").param("pid", pid)
                .query(Boolean.class).single();
        if (!Boolean.TRUE.equals(terminated)) {
            throw new IllegalStateException("Session " + pid + " was not terminated");
        }
    }

    /**
     * The database stops accepting connections and every other session is killed (and gone when this returns):
     * every connection of the application's pools is lost, open transactions are rolled back, and new connections
     * are refused until {@link #endOutage()}. Same as {@link #refuseConnections()} followed by
     * {@link #killOtherSessions()}.
     */
    public void startOutage() {
        refuseConnections();
        killOtherSessions();
    }

    /** New connections to the database are refused until {@link #endOutage()}; existing sessions go on. */
    public void refuseConnections() {
        outage = true;
        allowConnections(false);
    }

    /** Kills every other client session of the database and waits until they are gone. */
    public void killOtherSessions() {
        List<Integer> others = sql.sql("""
                        SELECT pid FROM pg_stat_activity
                         WHERE datname = current_database() AND pid <> :own AND backend_type = 'client backend'
                        """).param("own", ownPid).query(Integer.class).list();
        others.forEach(this::terminateIfAlive);
    }

    /** Whether the database refuses connections because of this object. */
    public boolean inOutage() {
        return outage;
    }

    private void terminateIfAlive(int pid) {
        sql.sql("SELECT pg_terminate_backend(:pid, 10000)").param("pid", pid).query(Boolean.class).optional();
    }

    /** The database accepts connections again. */
    public void endOutage() {
        allowConnections(true);
        outage = false;
    }

    /**
     * PostgreSQL refuses this on a connection to the database itself, so it runs on a short connection to the
     * {@code postgres} maintenance database of the same server.
     */
    private void allowConnections(boolean allow) {
        String database = sql.sql("SELECT current_database()").query(String.class).single();
        String url = details.getJdbcUrl().replaceFirst("/" + database + "(\\?|$)", "/postgres$1");
        try (Connection maintenance = DriverManager.getConnection(url, details.getUsername(), details.getPassword());
                var statement = maintenance.createStatement()) {
            statement.execute("ALTER DATABASE \"" + database.replace("\"", "\"\"") + "\" ALLOW_CONNECTIONS " + allow);
        } catch (SQLException failure) {
            throw new IllegalStateException("Cannot set ALLOW_CONNECTIONS " + allow + " on " + database, failure);
        }
    }

    /** The number of other client sessions on the test database (the application's pooled connections). */
    public int otherSessions() {
        return sql.sql("""
                        SELECT count(*) FROM pg_stat_activity
                         WHERE datname = current_database() AND pid <> :own AND backend_type = 'client backend'
                        """).param("own", ownPid).query(Integer.class).single();
    }

    @Override
    public void close() {
        try {
            if (outage) {
                endOutage();
            }
            removeGate();
        } finally {
            try {
                connection.close();
            } catch (SQLException ignored) {
                // Closing is best effort; the container goes away with the test context.
            }
        }
    }
}
