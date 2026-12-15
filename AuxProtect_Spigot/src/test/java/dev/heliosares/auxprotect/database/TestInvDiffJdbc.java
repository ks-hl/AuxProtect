package dev.heliosares.auxprotect.database;

import org.junit.jupiter.api.Test;

import javax.sql.rowset.serial.SerialBlob;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.sql.Blob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the two ways the inventory command reads diff blobs: the real SQLite LEFT JOIN (where a
 * NULL column comes back as SQL NULL) and the MySQL driver contract, where a nullable BLOB column
 * is returned as a null {@link Blob} rather than as null bytes.
 */
class TestInvDiffJdbc {

    @Test
    void diffQuery_sqliteLeftJoin_preservesQtyOnlyClearReplacementAndMissingBlob() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            createDiffTables(connection);
            byte[] replacement = new byte[]{1, 2, 3, 4};
            insertBlob(connection, 500L, replacement);

            insertDiff(connection, 100_000L, 1, 0, 6, null, null);      // quantity-only
            insertDiff(connection, 100_001L, 1, 1, 0, null, null);      // cleared
            insertDiff(connection, 100_002L, 1, 2, null, 500L, 7);      // replacement
            insertDiff(connection, 100_003L, 1, 3, 4, 999L, null);      // blob row absent from LEFT JOIN
            insertDiff(connection, 100_004L, 2, 4, 5, null, null);      // other actor, excluded

            String query = String.format(InvDiffManager.DIFF_ROWS_QUERY,
                    Table.AUXPROTECT_INVDIFF, Table.AUXPROTECT_INVDIFFBLOB);
            List<InvDiffReconstruction.DiffRow> rows = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(query)) {
                statement.setInt(1, 1);
                statement.setLong(2, 0L);
                statement.setLong(3, 200_000L);
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        rows.add(InvDiffManager.readDiffRow(rs, false));
                    }
                }
            }

            assertEquals(4, rows.size(), "the other actor's row must stay outside the filter");
            assertEquals(List.of(3, 2, 1, 0), rows.stream().map(InvDiffReconstruction.DiffRow::slot).toList(),
                    "rows stay newest first");

            InvDiffReconstruction.DiffRow quantityOnly = rows.get(3);
            assertEquals(6, quantityOnly.qty());
            assertNull(quantityOnly.blob(), "a qty-only row must not become empty bytes");
            assertNull(quantityOnly.damage());

            InvDiffReconstruction.DiffRow cleared = rows.get(2);
            assertEquals(0, cleared.qty());
            assertNull(cleared.blob(), "a cleared row must not become empty bytes");

            InvDiffReconstruction.DiffRow replacementRow = rows.get(1);
            assertNull(replacementRow.qty(), "a replacement row without a count keeps a null qty");
            assertEquals(7, replacementRow.damage());
            assertArrayEquals(replacement, replacementRow.blob());

            InvDiffReconstruction.DiffRow missingJoin = rows.get(0);
            assertEquals(4, missingJoin.qty());
            assertNull(missingJoin.blob(), "a blob id without a joined row is NULL, not empty bytes");

            Map<Integer, InvDiffReconstruction.SlotState> states = InvDiffReconstruction.reconstruct(rows);
            assertNull(states.get(0).blob(), "qty-only slots keep their base item");
            assertEquals(6, states.get(0).qty());
            assertTrue(states.get(1).emptied(), "qty 0 clears the slot");
            assertArrayEquals(replacement, states.get(2).blob(), "replacement bytes pass through unchanged");
            assertNull(states.get(2).qty());
            assertNull(states.get(3).blob());
        }
    }

    @Test
    void readDiffRow_mysqlNullBlob_returnsNullWithoutDereferencing() throws Exception {
        InvDiffReconstruction.DiffRow row = InvDiffManager.readDiffRow(
                mysqlResultSet(0, 6, null, null, null), true);

        assertEquals(0, row.slot());
        assertEquals(6, row.qty());
        assertNull(row.damage());
        assertNull(row.blob());
    }

    @Test
    void readDiffRow_mysqlPartialNulls_preservesWasNullPerColumn() throws Exception {
        InvDiffReconstruction.DiffRow cleared = InvDiffManager.readDiffRow(
                mysqlResultSet(1, 0, null, null, null), true);
        assertEquals(0, cleared.qty(), "an intentional zero survives wasNull");
        assertNull(cleared.blob());

        InvDiffReconstruction.DiffRow replacement = InvDiffManager.readDiffRow(
                mysqlResultSet(2, null, 7, new SerialBlob(new byte[]{9, 8}), null), true);
        assertNull(replacement.qty());
        assertEquals(7, replacement.damage());
        assertArrayEquals(new byte[]{9, 8}, replacement.blob());
    }

    @Test
    void readDiffRow_mysqlBlob_fetchesBlobOnceAndClosesStream() throws Exception {
        AtomicInteger blobFetches = new AtomicInteger();
        AtomicInteger opened = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        Blob blob = new ForwardingBlob(new SerialBlob(new byte[]{4, 5, 6})) {
            @Override
            public InputStream getBinaryStream() throws SQLException {
                opened.incrementAndGet();
                InputStream delegate = super.getBinaryStream();
                return new InputStream() {
                    @Override
                    public int read() throws IOException {
                        return delegate.read();
                    }

                    @Override
                    public void close() throws IOException {
                        closed.incrementAndGet();
                        delegate.close();
                    }
                };
            }
        };
        InvDiffReconstruction.DiffRow row = InvDiffManager.readDiffRow(
                mysqlResultSet(2, null, null, blob, blobFetches), true);

        assertArrayEquals(new byte[]{4, 5, 6}, row.blob());
        assertEquals(1, blobFetches.get(), "the MySQL blob must be fetched exactly once");
        assertEquals(1, opened.get());
        assertEquals(1, closed.get());
    }

    @Test
    void readDiffRow_mysqlBlobStreamFails_throwsSqlExceptionWithIoCause() {
        Blob failing = new ForwardingBlob(null) {
            @Override
            public InputStream getBinaryStream() {
                return new InputStream() {
                    @Override
                    public int read() throws IOException {
                        throw new IOException("boom");
                    }
                };
            }
        };

        SQLException thrown = assertThrows(SQLException.class,
                () -> InvDiffManager.readDiffRow(mysqlResultSet(0, 1, null, failing, null), true));
        assertNotNull(thrown.getCause());
        assertTrue(thrown.getCause() instanceof IOException);
        assertEquals("boom", thrown.getCause().getMessage());
    }

    @Test
    void readDiffRow_sqliteValue_returnsNullForNullColumnAndBytesForValue() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            createDiffTables(connection);
            insertBlob(connection, 500L, new byte[]{7});
            insertDiff(connection, 1L, 1, 0, null, 500L, null);

            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT slot, qty, damage, ablob FROM " + Table.AUXPROTECT_INVDIFF
                            + " LEFT JOIN " + Table.AUXPROTECT_INVDIFFBLOB + " USING (blobid)")) {
                try (ResultSet rs = statement.executeQuery()) {
                    assertTrue(rs.next());
                    InvDiffReconstruction.DiffRow row = InvDiffManager.readDiffRow(rs, false);
                    assertArrayEquals(new byte[]{7}, row.blob());
                    assertNull(row.qty());
                }
            }
        }
    }

    private static void createDiffTables(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE " + Table.AUXPROTECT_INVDIFF
                    + " (time BIGINT, uid INT, slot INT, qty INT, blobid BIGINT, damage INT)");
            statement.execute("CREATE TABLE " + Table.AUXPROTECT_INVDIFFBLOB
                    + " (blobid BIGINT PRIMARY KEY, ablob BLOB)");
        }
    }

    private static void insertBlob(Connection connection, long blobid, byte[] blob) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + Table.AUXPROTECT_INVDIFFBLOB + " (blobid, ablob) VALUES (?,?)")) {
            statement.setLong(1, blobid);
            statement.setBytes(2, blob);
            statement.executeUpdate();
        }
    }

    private static void insertDiff(Connection connection, long time, int uid, int slot, Integer qty,
                                   Long blobid, Integer damage) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO " + Table.AUXPROTECT_INVDIFF
                        + " (time, uid, slot, qty, blobid, damage) VALUES (?,?,?,?,?,?)")) {
            statement.setLong(1, time);
            statement.setInt(2, uid);
            statement.setInt(3, slot);
            if (qty == null) statement.setNull(4, java.sql.Types.INTEGER);
            else statement.setInt(4, qty);
            if (blobid == null) statement.setNull(5, java.sql.Types.BIGINT);
            else statement.setLong(5, blobid);
            if (damage == null) statement.setNull(6, java.sql.Types.INTEGER);
            else statement.setInt(6, damage);
            statement.executeUpdate();
        }
    }

    private static ResultSet mysqlResultSet(Integer slot, Integer qty, Integer damage, Blob blob,
                                            AtomicInteger blobFetches) {
        Map<String, Integer> ints = new HashMap<>();
        Map<String, Boolean> nulls = new HashMap<>();
        putInt(ints, nulls, "slot", slot);
        putInt(ints, nulls, "qty", qty);
        putInt(ints, nulls, "damage", damage);
        boolean[] lastWasNull = {false};
        return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getInt":
                            lastWasNull[0] = nulls.getOrDefault((String) args[0], false);
                            return ints.getOrDefault((String) args[0], 0);
                        case "wasNull":
                            return lastWasNull[0];
                        case "getBlob":
                            if (blobFetches != null) blobFetches.incrementAndGet();
                            return blob;
                        case "close":
                            return null;
                        default:
                            throw new UnsupportedOperationException(method.getName());
                    }
                });
    }

    private static void putInt(Map<String, Integer> ints, Map<String, Boolean> nulls,
                               String label, Integer value) {
        ints.put(label, value == null ? 0 : value);
        nulls.put(label, value == null);
    }

    /**
     * Narrow Blob implementation so a test can intercept a single method of SerialBlob.
     */
    private static class ForwardingBlob implements Blob {
        private final Blob delegate;

        private ForwardingBlob(Blob delegate) {
            this.delegate = delegate;
        }

        @Override
        public long length() throws SQLException {
            return delegate.length();
        }

        @Override
        public byte[] getBytes(long pos, int length) throws SQLException {
            return delegate.getBytes(pos, length);
        }

        @Override
        public InputStream getBinaryStream() throws SQLException {
            return delegate.getBinaryStream();
        }

        @Override
        public long position(byte[] pattern, long start) throws SQLException {
            return delegate.position(pattern, start);
        }

        @Override
        public long position(Blob pattern, long start) throws SQLException {
            return delegate.position(pattern, start);
        }

        @Override
        public int setBytes(long pos, byte[] bytes) throws SQLException {
            return delegate.setBytes(pos, bytes);
        }

        @Override
        public int setBytes(long pos, byte[] bytes, int offset, int len) throws SQLException {
            return delegate.setBytes(pos, bytes, offset, len);
        }

        @Override
        public java.io.OutputStream setBinaryStream(long pos) throws SQLException {
            return delegate.setBinaryStream(pos);
        }

        @Override
        public void truncate(long len) throws SQLException {
            delegate.truncate(len);
        }

        @Override
        public void free() throws SQLException {
            delegate.free();
        }

        @Override
        public InputStream getBinaryStream(long pos, long length) throws SQLException {
            return delegate.getBinaryStream(pos, length);
        }
    }
}
