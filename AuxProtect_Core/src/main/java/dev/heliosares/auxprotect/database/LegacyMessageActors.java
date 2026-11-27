package dev.heliosares.auxprotect.database;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Resolves the UUID actor behind a pre-cutover MSG name, reading only, so both stored spellings of
 * a legacy name can share one history.
 *
 * <p>The resolver never writes: no uid is inserted, no row is updated and no username cache is
 * touched. It first proves the name is a real legacy actor (a pre-cutover MSG row logged against
 * the name-keyed uid) and only then asks the USERNAME history for its single UUID-backed owner.
 * Every name is a JDBC parameter.
 */
final class LegacyMessageActors {

    /**
     * Snowflake time when Bungee MSG switched from lower-cased player names to {@code $UUID}
     * actors: 2022-04-09T03:36:43Z.
     */
    static final long CUTOVER = 164947540300000000L;

    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    private final Connection connection;
    private final SQLManager sql;

    LegacyMessageActors(Connection connection, SQLManager sql) {
        this.connection = connection;
        this.sql = sql;
    }

    /** Whether the label is an ASCII Minecraft username, the only spelling the resolver accepts. */
    static boolean isUsername(String label) {
        return label != null && USERNAME.matcher(label).matches();
    }

    /**
     * Resolves the legacy name-keyed uid and its single UUID-backed owner.
     *
     * @return the pair, or empty when the name is not a pre-cutover MSG actor or its ownership is
     *         missing, malformed, post-cutover or ambiguous
     */
    Optional<ActorPair> resolve(String label) throws SQLException {
        if (!isUsername(label)) {
            return Optional.empty();
        }
        String folded = label.toLowerCase(Locale.ROOT);
        Integer legacyId = legacyActorId(folded);
        if (legacyId == null || legacyId <= 0) {
            return Optional.empty();
        }
        List<Owner> owners = owners(folded);
        if (owners.size() != 1) {
            return Optional.empty();
        }
        Owner owner = owners.get(0);
        if (owner.id == null || owner.id <= 0 || owner.id == legacyId) {
            return Optional.empty();
        }
        if (!isActorValue(owner.value)) {
            return Optional.empty();
        }
        if (owner.earliest == null || owner.earliest >= CUTOVER) {
            return Optional.empty();
        }
        return Optional.of(new ActorPair(legacyId, owner.id));
    }

    /** The name-keyed uid, but only when a MSG row predating the cutover proves it is one. */
    private Integer legacyActorId(String folded) throws SQLException {
        String query = "SELECT n.id FROM " + Table.AUXPROTECT_UIDS + " n"
                + " WHERE n.value=? AND EXISTS (SELECT 1 FROM " + Table.AUXPROTECT_MAIN + " m"
                + " WHERE m.action_id=? AND m.uid=n.id AND m.time<?)";
        return sql.query(connection, query, rs -> rs.next() ? rs.getInt(1) : null,
                folded, EntryAction.MSG.id, CUTOVER);
    }

    /**
     * The USERNAME history for the label, grouped by owner so a second owner is visible even when
     * its link is newer than the cutover.
     */
    private List<Owner> owners(String folded) throws SQLException {
        String query = "SELECT a.id, a.value, MIN(l.time) FROM " + Table.AUXPROTECT_LONGTERM + " l"
                + " LEFT JOIN " + Table.AUXPROTECT_UIDS + " n ON n.id=l.target_id"
                + " LEFT JOIN " + Table.AUXPROTECT_UIDS + " a ON a.id=l.uid"
                + " WHERE lower(n.value)=? AND l.action_id=?"
                + " GROUP BY a.id, a.value LIMIT 2";
        return sql.query(connection, query, rs -> {
            List<Owner> out = new ArrayList<>();
            while (rs.next()) {
                int id = rs.getInt(1);
                Integer ownerId = rs.wasNull() ? null : id;
                String value = rs.getString(2);
                long time = rs.getLong(3);
                Long earliest = rs.wasNull() ? null : time;
                out.add(new Owner(ownerId, value, earliest));
            }
            return out;
        }, folded, EntryAction.USERNAME.id);
    }

    /** A canonical UUID behind {@code $}, the form every UUID actor is stored under. */
    private static boolean isActorValue(String value) {
        if (value == null || !value.startsWith("$")) {
            return false;
        }
        String text = value.substring(1);
        try {
            return UUID.fromString(text).toString().equalsIgnoreCase(text);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** The resolved pair: the name-keyed legacy uid and its UUID-backed owner. */
    record ActorPair(int legacyId, int ownerId) {
    }

    private record Owner(Integer id, String value, Long earliest) {
    }
}
