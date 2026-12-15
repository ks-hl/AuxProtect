package dev.heliosares.auxprotect.database;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Types;

/**
 * Builds SQLite databases that reproduce historical AuxProtect schemas so the migration can be
 * exercised without a live server.
 *
 * <p>The v15 schema is transcribed from tag 1.3.3 (Table.getSQLCreateString and
 * SQLUserManager), not from the current branch: AP tables have no primary key on time and the uids
 * table is (uid, uuid) with uid as the primary key.
 */
public final class MigrationFixtures {

    /**
     * Milliseconds used by the v15 fixture. After scaling every one of these must still be
     * represented by a row whose time falls in [T * COUNTER_FACTOR, T * COUNTER_FACTOR + COUNTER_FACTOR).
     */
    public static final long SESSION_START = 1700000000000L;
    public static final long SESSION_END = 1700000000001L;
    public static final long DUPLICATE_TIME = 1700000001000L;
    public static final long LONGTERM_TIME = 1700000002000L;
    public static final long CHAT_TIME = 1700000003000L;
    public static final long INVDIFF_TIME = 1700000004000L;

    public static final long[] V15_MILLIS = {SESSION_START, SESSION_END, DUPLICATE_TIME,
            LONGTERM_TIME, CHAT_TIME, INVDIFF_TIME};

    /**
     * Row counts of every table the v15 fixture fills; a migration must not change them.
     */
    public static final int MAIN_ROWS = 4;
    public static final int LONGTERM_ROWS = 1;
    public static final int CHAT_ROWS = 1;
    public static final int INVDIFF_ROWS = 3;

    public static final String SESSION_ADDRESS = "1.2.3.4";
    public static final String CHAT_MESSAGE = "hello world";
    public static final String LONGTERM_NAME = "SomePlayer";

    private final File directory;

    public MigrationFixtures(File directory) {
        this.directory = directory;
    }

    public static File newDirectory() throws IOException {
        return Files.createTempDirectory("auxprotect-migration-").toFile();
    }

    public File v15() throws SQLException, IOException {
        return buildV15(newFile("v15.db"), 15, 1);
    }

    /**
     * A v16 database: the v15 schema with every time already scaled into the snowflake domain.
     */
    public File v16() throws SQLException, IOException {
        return buildV15(newFile("v16.db"), 16, Snowflake.COUNTER_FACTOR);
    }

    private File buildV15(File file, int version, long timeFactor) throws SQLException {
        try (Connection connection = open(file)) {
            // AP tables exactly as 1.3.3 created them: time BIGINT with no primary key.
            execute(connection,
                    "CREATE TABLE auxprotect_main (time BIGINT, uid integer, action_id SMALLINT, "
                            + "world_id SMALLINT, x INTEGER, y SMALLINT, z INTEGER, target_id integer, data LONGTEXT)");
            execute(connection,
                    "CREATE TABLE auxprotect_longterm (time BIGINT, uid integer, action_id SMALLINT, "
                            + "target varchar(255), target_hash INT)");
            execute(connection,
                    "CREATE TABLE auxprotect_chat (time BIGINT, uid integer, world_id SMALLINT, "
                            + "x INTEGER, y SMALLINT, z INTEGER, target LONGTEXT)");
            execute(connection,
                    "CREATE TABLE auxprotect_invdiff (time BIGINT, uid INT, slot INT, qty INT, blobid BIGINT, damage INT)");
            execute(connection, "CREATE TABLE auxprotect_uids (uid integer PRIMARY KEY, uuid varchar(200))");
            execute(connection, "CREATE TABLE auxprotect_version (time BIGINT, version INTEGER)");

            execute(connection, "INSERT INTO auxprotect_uids (uid, uuid) VALUES (1, 'uuid-alice')");
            execute(connection, "INSERT INTO auxprotect_uids (uid, uuid) VALUES (2, 'uuid-bob')");

            insertMain(connection, SESSION_START * timeFactor, 1, EntryAction.SESSION.id, 0, null);
            // Historical session-end rows keep the address in data and never had a target_id.
            insertMain(connection, SESSION_END * timeFactor, 1, EntryAction.SESSION.idPos, 0, "IP: " + SESSION_ADDRESS);
            // Two rows deliberately share one millisecond.
            insertMain(connection, DUPLICATE_TIME * timeFactor, 2, EntryAction.ALERT.id, 1, "alert");
            insertMain(connection, DUPLICATE_TIME * timeFactor, 2, EntryAction.RESPAWN.id, 1, null);

            execute(connection, "INSERT INTO auxprotect_longterm (time, uid, action_id, target, target_hash) "
                            + "VALUES (?, 1, ?, ?, ?)", LONGTERM_TIME * timeFactor, EntryAction.USERNAME.id, LONGTERM_NAME,
                    LONGTERM_NAME.toLowerCase().hashCode());
            execute(connection, "INSERT INTO auxprotect_chat (time, uid, world_id, x, y, z, target) "
                    + "VALUES (?, 2, 0, 0, 0, 0, ?)", CHAT_TIME * timeFactor, CHAT_MESSAGE);
            for (int slot = 0; slot < INVDIFF_ROWS; slot++) {
                execute(connection, "INSERT INTO auxprotect_invdiff (time, uid, slot, qty, blobid, damage) "
                        + "VALUES (?, 1, ?, 64, NULL, NULL)", INVDIFF_TIME * timeFactor, slot);
            }
            stampVersion(connection, version);
        }
        return file;
    }

    /**
     * A v17 database: scaled times, the new (id, value) uids table and chat already carrying data,
     * while longterm and the session rows have not been rewritten yet. The duplicate pair still
     * shares one timestamp, as step 18 never ran.
     */
    public File v17() throws SQLException, IOException {
        File file = newFile("v17.db");
        long factor = Snowflake.COUNTER_FACTOR;
        try (Connection connection = open(file)) {
            execute(connection,
                    "CREATE TABLE auxprotect_main (time BIGINT, uid integer, action_id SMALLINT, "
                            + "world_id SMALLINT, x INTEGER, y SMALLINT, z INTEGER, target_id integer, data LONGTEXT)");
            execute(connection,
                    "CREATE TABLE auxprotect_longterm (time BIGINT, uid integer, action_id SMALLINT, "
                            + "target varchar(255), target_hash INT)");
            execute(connection,
                    "CREATE TABLE auxprotect_chat (time BIGINT, uid integer, world_id SMALLINT, "
                            + "x INTEGER, y SMALLINT, z INTEGER, target LONGTEXT, data LONGTEXT, target_id INTEGER)");
            execute(connection,
                    "CREATE TABLE auxprotect_invdiff (time BIGINT, uid INT, slot INT, qty INT, blobid BIGINT, damage INT)");
            execute(connection, "CREATE TABLE auxprotect_uids (value varchar(200) UNIQUE, "
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT UNIQUE)");
            execute(connection, "CREATE TABLE auxprotect_version (time BIGINT, version INTEGER)");

            execute(connection, "INSERT INTO auxprotect_uids (id, value) VALUES (1, 'uuid-alice')");
            execute(connection, "INSERT INTO auxprotect_uids (id, value) VALUES (2, 'uuid-bob')");

            insertMain(connection, SESSION_START * factor, 1, EntryAction.SESSION.id, 0, null);
            // The address still sits in data; normalizeSessions has to resolve it later.
            execute(connection, "INSERT INTO auxprotect_main (time, uid, action_id, world_id, x, y, z, target_id, data) "
                            + "VALUES (?, 1, ?, 0, 0, 0, 0, NULL, ?)", SESSION_END * factor,
                    EntryAction.SESSION.idPos, "IP: " + SESSION_ADDRESS);
            // Step 18 has not de-duplicated these yet.
            insertMain(connection, DUPLICATE_TIME * factor, 2, EntryAction.ALERT.id, 1, "alert");
            insertMain(connection, DUPLICATE_TIME * factor, 2, EntryAction.RESPAWN.id, 1, null);

            execute(connection, "INSERT INTO auxprotect_longterm (time, uid, action_id, target, target_hash) "
                            + "VALUES (?, 1, ?, ?, ?)", LONGTERM_TIME * factor, EntryAction.USERNAME.id, LONGTERM_NAME,
                    LONGTERM_NAME.toLowerCase().hashCode());
            execute(connection, "INSERT INTO auxprotect_chat (time, uid, world_id, x, y, z, target, data, target_id) "
                    + "VALUES (?, 2, 0, 0, 0, 0, NULL, ?, NULL)", CHAT_TIME * factor, CHAT_MESSAGE);
            for (int slot = 0; slot < INVDIFF_ROWS; slot++) {
                execute(connection, "INSERT INTO auxprotect_invdiff (time, uid, slot, qty, blobid, damage) "
                        + "VALUES (?, 1, ?, 64, NULL, NULL)", INVDIFF_TIME * factor, slot);
            }
            stampVersion(connection, 17);
        }
        return file;
    }

    /**
     * The schema the current branch produced after upgrading a v15 database to 18.
     */
    public File v18() throws SQLException, IOException {
        return buildV19(newFile("v18.db"), 18);
    }

    /**
     * The schema the current branch produces after upgrading a v15 database to 19.
     */
    public File v19Clean() throws SQLException, IOException {
        return buildV19(newFile("v19clean.db"), 19);
    }

    private File buildV19(File file, int version) throws SQLException, IOException {
        try (Connection connection = open(file)) {
            createV19Tables(connection);
            execute(connection, "INSERT INTO auxprotect_uids (id, value) VALUES (1, 'uuid-alice')");
            execute(connection, "INSERT INTO auxprotect_uids (id, value) VALUES (2, 'uuid-bob')");
            execute(connection, "INSERT INTO auxprotect_uids (id, value) VALUES (3, ?)", LONGTERM_NAME);
            execute(connection, "INSERT INTO auxprotect_uids (id, value) VALUES (4, ?)", SESSION_ADDRESS);

            insertMainV19(connection, SESSION_START, 1, EntryAction.SESSION.id, 1, null);
            insertMainV19(connection, SESSION_END, 1, EntryAction.SESSION.idPos, 4, null);
            insertMainV19(connection, DUPLICATE_TIME, 2, EntryAction.ALERT.id, 1, "alert");
            insertMainV19(connection, DUPLICATE_TIME + 1, 2, EntryAction.RESPAWN.id, 1, null);

            execute(connection, "INSERT INTO auxprotect_longterm (time, uid, action_id, target_id) "
                    + "VALUES (?, 1, ?, 3)", LONGTERM_TIME, EntryAction.USERNAME.id);
            execute(connection, "INSERT INTO auxprotect_chat (time, uid, world_id, x, y, z, data) "
                    + "VALUES (?, 2, 0, 0, 0, 0, ?)", CHAT_TIME, CHAT_MESSAGE);
            for (int slot = 0; slot < INVDIFF_ROWS; slot++) {
                execute(connection, "INSERT INTO auxprotect_invdiff (time, uid, slot, qty, blobid, damage) "
                        + "VALUES (?, 1, ?, 64, NULL, NULL)", INVDIFF_TIME, slot);
            }
            stampVersion(connection, version);
        }
        return file;
    }

    /**
     * A v21 database: the v19 clean schema stamped 21, with one exact duplicate of the first invdiff
     * row on (uid, time, slot) and one row each without a slot and without a uid, all three of which
     * step 22 has to drop.
     */
    public File v21DuplicateInvdiff() throws SQLException, IOException {
        File file = buildV19(newFile("v21-duplicate-invdiff.db"), 21);
        try (Connection connection = open(file)) {
            execute(connection, "INSERT INTO auxprotect_invdiff (time, uid, slot, qty, blobid, damage) "
                    + "VALUES (?, 1, 0, 64, NULL, NULL)", INVDIFF_TIME);
            execute(connection, "INSERT INTO auxprotect_invdiff (time, uid, slot, qty, blobid, damage) "
                    + "VALUES (?, 1, NULL, 7, NULL, NULL)", INVDIFF_TIME + 1);
            execute(connection, "INSERT INTO auxprotect_invdiff (time, uid, slot, qty, blobid, damage) "
                    + "VALUES (?, NULL, 1, 8, NULL, NULL)", INVDIFF_TIME + 2);
        }
        return file;
    }

    /**
     * A v21 database that never had an invdiff table, as a database only used on a proxy does.
     */
    public File v21WithoutInvdiff() throws SQLException, IOException {
        File file = buildV19(newFile("v21-without-invdiff.db"), 21);
        try (Connection connection = open(file)) {
            execute(connection, "DROP TABLE auxprotect_invdiff");
        }
        return file;
    }

    /**
     * A v19 database captured after the uids table was renamed but before its rows were copied:
     * auxprotect_uids_aptemp holds the only copy and auxprotect_uids does not exist.
     */
    public File v19PartialUids() throws SQLException, IOException {
        return v19PartialUids(newFile("v19partial-uids.db"));
    }

    /**
     * The same mid-failure shape, plus the two non-unique indexes the old migration created before it
     * died: idx_auxprotect_main_time and idx_auxprotect_main_action_time.
     */
    public File v19PartialUidsWithStaleTimeIndexes() throws SQLException, IOException {
        File file = v19PartialUids(newFile("v19partial-uids-stale-indexes.db"));
        try (Connection connection = open(file)) {
            execute(connection, "CREATE INDEX idx_auxprotect_main_time ON auxprotect_main (time)");
            execute(connection, "CREATE INDEX idx_auxprotect_main_action_time ON auxprotect_main (action_id, time)");
        }
        return file;
    }

    private File v19PartialUids(File file) throws SQLException, IOException {
        try (Connection connection = open(file)) {
            createV19Tables(connection);
            execute(connection, "CREATE TABLE auxprotect_uids_aptemp (uid integer PRIMARY KEY, uuid varchar(200))");
            execute(connection, "INSERT INTO auxprotect_uids_aptemp (uid, uuid) VALUES (1, 'uuid-alice')");
            execute(connection, "INSERT INTO auxprotect_uids_aptemp (uid, uuid) VALUES (2, 'uuid-bob')");

            insertMainV19(connection, SESSION_START, 1, EntryAction.SESSION.id, 0, null);
            insertMainV19(connection, SESSION_END, 1, EntryAction.SESSION.idPos, 0, "IP: " + SESSION_ADDRESS);
            insertMainV19(connection, DUPLICATE_TIME, 2, EntryAction.ALERT.id, 1, "alert");
            insertMainV19(connection, DUPLICATE_TIME + 1, 2, EntryAction.RESPAWN.id, 1, null);

            execute(connection, "INSERT INTO auxprotect_longterm (time, uid, action_id, target_id) "
                    + "VALUES (?, 1, ?, NULL)", LONGTERM_TIME, EntryAction.USERNAME.id);
            execute(connection, "INSERT INTO auxprotect_chat (time, uid, world_id, x, y, z, data) "
                    + "VALUES (?, 2, 0, 0, 0, 0, ?)", CHAT_TIME, CHAT_MESSAGE);
            for (int slot = 0; slot < INVDIFF_ROWS; slot++) {
                execute(connection, "INSERT INTO auxprotect_invdiff (time, uid, slot, qty, blobid, damage) "
                        + "VALUES (?, 1, ?, 64, NULL, NULL)", INVDIFF_TIME, slot);
            }
            stampVersion(connection, 19);
        }
        return file;
    }

    /**
     * A v19 database captured after the uids were copied but before the chat table was rewritten:
     * chat still has its target column while data exists and is empty.
     */
    public File v19PartialChat() throws SQLException, IOException {
        File file = newFile("v19partial-chat.db");
        try (Connection connection = open(file)) {
            createV19Tables(connection);
            execute(connection, "DROP TABLE auxprotect_chat");
            execute(connection,
                    "CREATE TABLE auxprotect_chat (time BIGINT, uid integer, world_id SMALLINT, "
                            + "x INTEGER, y SMALLINT, z INTEGER, target LONGTEXT)");
            execute(connection, "ALTER TABLE auxprotect_chat ADD COLUMN data LONGTEXT");
            execute(connection, "ALTER TABLE auxprotect_chat ADD COLUMN target_id INTEGER");

            execute(connection, "INSERT INTO auxprotect_uids (id, value) VALUES (1, 'uuid-alice')");
            execute(connection, "INSERT INTO auxprotect_uids (id, value) VALUES (2, 'uuid-bob')");
            execute(connection, "INSERT INTO auxprotect_uids (id, value) VALUES (4, ?)", SESSION_ADDRESS);

            insertMainV19(connection, SESSION_START, 1, EntryAction.SESSION.id, 1, null);
            insertMainV19(connection, SESSION_END, 1, EntryAction.SESSION.idPos, 4, null);
            insertMainV19(connection, DUPLICATE_TIME, 2, EntryAction.ALERT.id, 1, "alert");
            insertMainV19(connection, DUPLICATE_TIME + 1, 2, EntryAction.RESPAWN.id, 1, null);

            execute(connection, "INSERT INTO auxprotect_longterm (time, uid, action_id, target_id) "
                    + "VALUES (?, 1, ?, NULL)", LONGTERM_TIME, EntryAction.USERNAME.id);
            execute(connection, "INSERT INTO auxprotect_chat (time, uid, world_id, x, y, z, target, data) "
                    + "VALUES (?, 2, 0, 0, 0, 0, ?, '')", CHAT_TIME, CHAT_MESSAGE);
            for (int slot = 0; slot < INVDIFF_ROWS; slot++) {
                execute(connection, "INSERT INTO auxprotect_invdiff (time, uid, slot, qty, blobid, damage) "
                        + "VALUES (?, 1, ?, 64, NULL, NULL)", INVDIFF_TIME, slot);
            }
            stampVersion(connection, 19);
        }
        return file;
    }

    /**
     * A v19 database with two uids rows that differ only by case, both referenced by rows.
     */
    public File v19DuplicateUids() throws SQLException, IOException {
        File file = newFile("v19-duplicate-uids.db");
        try (Connection connection = open(file)) {
            createV19Tables(connection);
            execute(connection, "CREATE TABLE auxprotect_uids_aptemp (uid integer PRIMARY KEY, uuid varchar(200))");
            execute(connection, "INSERT INTO auxprotect_uids_aptemp (uid, uuid) VALUES (1, 'uuid-alice')");
            execute(connection, "INSERT INTO auxprotect_uids_aptemp (uid, uuid) VALUES (2, 'uuid-bob')");
            execute(connection, "INSERT INTO auxprotect_uids_aptemp (uid, uuid) VALUES (5, 'uuid-alice')");

            insertMainV19(connection, SESSION_START, 1, EntryAction.SESSION.id, 5, null);
            insertMainV19(connection, SESSION_END, 1, EntryAction.SESSION.idPos, 2, null);
            insertMainV19(connection, DUPLICATE_TIME, 2, EntryAction.ALERT.id, 5, "alert");
            execute(connection, "INSERT INTO auxprotect_longterm (time, uid, action_id, target_id) "
                    + "VALUES (?, 5, ?, 5)", LONGTERM_TIME, EntryAction.USERNAME.id);
            execute(connection, "INSERT INTO auxprotect_chat (time, uid, world_id, x, y, z, data) "
                    + "VALUES (?, 2, 0, 0, 0, 0, ?)", CHAT_TIME, CHAT_MESSAGE);
            stampVersion(connection, 19);
        }
        return file;
    }

    private void createV19Tables(Connection connection) throws SQLException {
        execute(connection,
                "CREATE TABLE auxprotect_main (time BIGINT PRIMARY KEY, uid INTEGER, action_id SMALLINT, "
                        + "world_id SMALLINT, x INTEGER, y SMALLINT, z INTEGER, target_id INTEGER, data LONGTEXT)");
        execute(connection,
                "CREATE TABLE auxprotect_longterm (time BIGINT PRIMARY KEY, uid INTEGER, action_id SMALLINT, "
                        + "target_id INTEGER)");
        execute(connection,
                "CREATE TABLE auxprotect_chat (time BIGINT PRIMARY KEY, uid INTEGER, world_id SMALLINT, "
                        + "x INTEGER, y SMALLINT, z INTEGER, data LONGTEXT, target_id INTEGER)");
        execute(connection,
                "CREATE TABLE auxprotect_invdiff (time BIGINT, uid INT, slot INT, qty INT, blobid BIGINT, damage INT)");
        execute(connection, "CREATE TABLE auxprotect_uids (value varchar(200) UNIQUE, "
                + "id INTEGER PRIMARY KEY AUTOINCREMENT UNIQUE)");
        execute(connection, "CREATE TABLE auxprotect_version (time BIGINT, version INTEGER)");
    }

    private void insertMain(Connection connection, long time, int uid, int action, int targetId, String data)
            throws SQLException {
        execute(connection, "INSERT INTO auxprotect_main (time, uid, action_id, world_id, x, y, z, target_id, data) "
                + "VALUES (?, ?, ?, 0, 0, 0, 0, ?, ?)", time, uid, action, targetId, data);
    }

    private void insertMainV19(Connection connection, long millis, int uid, int action, int targetId, String data)
            throws SQLException {
        insertMain(connection, millis * Snowflake.COUNTER_FACTOR, uid, action, targetId, data);
    }

    private void stampVersion(Connection connection, int version) throws SQLException {
        execute(connection, "INSERT INTO auxprotect_version (time, version) VALUES (?, ?)",
                System.currentTimeMillis(), version);
    }

    private File newFile(String name) {
        File file = new File(directory, name);
        if (file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
        return file;
    }

    private static Connection open(File file) throws SQLException {
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.setSynchronous(org.sqlite.SQLiteConfig.SynchronousMode.OFF);
        return config.createConnection("jdbc:sqlite:" + file.getAbsolutePath());
    }

    private static void execute(Connection connection, String sql, Object... args) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] == null) {
                    statement.setNull(i + 1, Types.NULL);
                } else {
                    statement.setObject(i + 1, args[i]);
                }
            }
            statement.executeUpdate();
        }
    }
}
