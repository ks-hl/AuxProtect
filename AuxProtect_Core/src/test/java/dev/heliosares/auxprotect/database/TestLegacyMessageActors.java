package dev.heliosares.auxprotect.database;

import dev.heliosares.auxprotect.core.Language;
import dev.heliosares.auxprotect.core.Parameters;
import dev.heliosares.auxprotect.exceptions.LookupException;
import dev.heliosares.auxprotect.core.PlatformType;
import dev.heliosares.auxprotect.utils.TestPlugin;
import dev.kshl.kshlib.function.ConnectionFunction;
import org.junit.Test;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The legacy MSG actor resolver: it recognizes a pre-cutover name-keyed MSG actor and its single
 * UUID-backed owner without writing anything, and refuses every ambiguous or unverifiable case.
 */
public class TestLegacyMessageActors {

    static final int LEGACY_ID = 71;
    static final int LABEL_ID = 54500;
    static final int OWNER_ID = 4766;
    static final String OWNER_VALUE = "$00000000-0000-0000-0000-000000000001";
    static final long OLD_MSG_TIME = 164842803100000000L;
    static final long OWNER_MSG_TIME = 164955574500000000L;
    static final long OWNER_SESSION_TIME = 179531099700000000L;
    static final long LINK_TIME = 163737010500000000L;
    static final long OWNER_OTHER_MSG_TIME = OWNER_MSG_TIME - 1000;
    static final long LEGACY_OTHER_MSG_TIME = OLD_MSG_TIME + 1000;
    /** Spec boundary: 2022-04-09T03:36:43Z, pinned here instead of read from the resolver. */
    static final long SPEC_CUTOVER = 164947540300000000L;

    @Test
    public void resolve_bothStoredSpellings_returnsSameLegacyAndOwner() throws Exception {
        File file = baseDatabase();
        try (TestPlugin plugin = open(file)) {
            LegacyMessageActors.ActorPair expected = new LegacyMessageActors.ActorPair(LEGACY_ID, OWNER_ID);
            assertEquals(expected, resolve(plugin, "legacyfox").orElse(null));
            assertEquals(expected, resolve(plugin, "LegacyFox").orElse(null));
        }
    }

    @Test
    public void cutoverConstant_matchesPinnedSpecBoundary() {
        assertEquals(SPEC_CUTOVER, LegacyMessageActors.CUTOVER);
    }

    @Test
    public void resolve_controlCase_returnsPair() throws Exception {
        File file = legacyActorCase(75, "controlfox", 54510, "ControlFox",
                SPEC_CUTOVER - 1, EntryAction.MSG, LINK_TIME);
        try (TestPlugin plugin = open(file)) {
            LegacyMessageActors.ActorPair expected = new LegacyMessageActors.ActorPair(75, OWNER_ID);
            assertEquals(expected, resolve(plugin, "ControlFox").orElse(null));
            assertEquals(expected, resolve(plugin, "controlfox").orElse(null));
        }
    }

    @Test
    public void resolve_noPreCutoverMsg_returnsEmpty() throws Exception {
        File file = legacyActorCase(76, "plainfox", 54511, "PlainFox",
                SPEC_CUTOVER - 1, EntryAction.SESSION, LINK_TIME);
        try (TestPlugin plugin = open(file)) {
            assertFalse(resolve(plugin, "plainfox").isPresent());
        }
    }

    @Test
    public void resolve_msgAtCutover_returnsEmpty() throws Exception {
        File file = legacyActorCase(77, "cutofffox", 54512, "CutoffFox",
                SPEC_CUTOVER, EntryAction.MSG, LINK_TIME);
        try (TestPlugin plugin = open(file)) {
            assertFalse(resolve(plugin, "cutofffox").isPresent());
        }
    }

    @Test
    public void resolve_postCutoverOnlyMsg_returnsEmpty() throws Exception {
        File file = legacyActorCase(78, "newonlyfox", 54513, "NewOnlyFox",
                SPEC_CUTOVER + 1, EntryAction.MSG, LINK_TIME);
        try (TestPlugin plugin = open(file)) {
            assertFalse(resolve(plugin, "newonlyfox").isPresent());
        }
    }

    @Test
    public void resolve_actorWithoutUsernameLink_returnsEmpty() throws Exception {
        File file = schemaOnly();
        seed(file, connection -> {
            uid(connection, 79, "unlinkedfox");
            mainRow(connection, OLD_MSG_TIME, 79, EntryAction.MSG, 0, null);
        });
        try (TestPlugin plugin = open(file)) {
            assertFalse(resolve(plugin, "unlinkedfox").isPresent());
        }
    }

    @Test
    public void resolve_postCutoverLinkOnly_returnsEmpty() throws Exception {
        File file = legacyActorCase(80, "latelinkfox", 54514, "LateLinkFox",
                SPEC_CUTOVER - 1, EntryAction.MSG, SPEC_CUTOVER);
        try (TestPlugin plugin = open(file)) {
            assertFalse(resolve(plugin, "latelinkfox").isPresent());
        }
    }

    @Test
    public void resolve_ownerWithoutUidRow_returnsEmpty() throws Exception {
        File file = schemaOnly();
        seed(file, connection -> {
            uid(connection, 80, "orphanfox");
            uid(connection, 54520, "OrphanFox");
            mainRow(connection, OLD_MSG_TIME, 80, EntryAction.MSG, 0, null);
            usernameLink(connection, LINK_TIME, 9998, 54520);
        });
        try (TestPlugin plugin = open(file)) {
            assertFalse(resolve(plugin, "orphanfox").isPresent());
        }
    }

    @Test
    public void resolve_malformedOwnerValues_returnsEmpty() throws Exception {
        File file = schemaOnly();
        String[] values = {"notauuid", "$not-a-uuid", "$00000000-0000-0000-0000-00000000000G",
                "$00000000000000000000000000000001"};
        seed(file, connection -> {
            for (int i = 0; i < values.length; i++) {
                int actor = 81 + i;
                int label = 54530 + i;
                uid(connection, actor, "badowner" + i);
                uid(connection, 5000 + i, values[i]);
                uid(connection, label, "BadOwner" + i);
                mainRow(connection, OLD_MSG_TIME + 100 + i, actor, EntryAction.MSG, 0, null);
                usernameLink(connection, LINK_TIME + 100 + i, 5000 + i, label);
            }
        });
        try (TestPlugin plugin = open(file)) {
            for (int i = 0; i < values.length; i++) {
                assertFalse(values[i], resolve(plugin, "badowner" + i).isPresent());
            }
        }
    }

    @Test
    public void resolve_nullOwnerValue_returnsEmpty() throws Exception {
        File file = schemaOnly();
        seed(file, connection -> {
            uid(connection, 90, "nullownerfox");
            uid(connection, 5009, null);
            uid(connection, 54540, "NullOwnerFox");
            mainRow(connection, OLD_MSG_TIME + 2, 90, EntryAction.MSG, 0, null);
            usernameLink(connection, LINK_TIME + 10, 5009, 54540);
        });
        try (TestPlugin plugin = open(file)) {
            assertFalse(resolve(plugin, "nullownerfox").isPresent());
        }
    }

    @Test
    public void resolve_secondDistinctOwnerEvenIfModern_returnsEmpty() throws Exception {
        File file = baseDatabase();
        seed(file, connection -> {
            uid(connection, 4768, "$00000000-0000-0000-0000-000000000002");
            usernameLink(connection, SPEC_CUTOVER + 1, 4768, LABEL_ID);
        });
        try (TestPlugin plugin = open(file)) {
            assertFalse(resolve(plugin, "LegacyFox").isPresent());
            assertFalse(resolve(plugin, "legacyfox").isPresent());
        }
    }

    @Test
    public void resolve_repeatedLinksToSameOwner_returnPair() throws Exception {
        File file = baseDatabase();
        seed(file, connection -> usernameLink(connection,
                SPEC_CUTOVER + 1, OWNER_ID, LABEL_ID));
        try (TestPlugin plugin = open(file)) {
            assertEquals(new LegacyMessageActors.ActorPair(LEGACY_ID, OWNER_ID),
                    resolve(plugin, "LegacyFox").orElse(null));
        }
    }

    @Test
    public void resolve_nonNameLabel_returnsEmpty() throws Exception {
        File file = schemaOnly();
        seed(file, connection -> {
            uid(connection, 5001, "$00000000-0000-0000-0000-000000000003");
            uid(connection, 54550, "AtoZ_123");
            mainRow(connection, OLD_MSG_TIME, 5001, EntryAction.MSG, 0, null);
            usernameLink(connection, LINK_TIME, OWNER_ID, 54550);
        });
        try (TestPlugin plugin = open(file)) {
            assertFalse(resolve(plugin, OWNER_VALUE).isPresent());
            assertFalse(resolve(plugin, "AtoZ_1234").isPresent());
            assertFalse(resolve(plugin, "ab").isPresent());
            assertFalse(resolve(plugin, ".NoSuchFox").isPresent());
            assertFalse(resolve(plugin, "").isPresent());
        }
    }

    @Test
    public void resolve_nonVanillaName_returnsPair() throws Exception {
        File file = legacyActorCase(77, ".bedrockfox", 54512, ".BedrockFox",
                OLD_MSG_TIME, EntryAction.MSG, LINK_TIME);
        seed(file, connection -> mainRow(connection, OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG, 0, null));
        try (TestPlugin plugin = open(file)) {
            LegacyMessageActors.ActorPair expected = new LegacyMessageActors.ActorPair(77, OWNER_ID);
            assertEquals(expected, resolve(plugin, ".BedrockFox").orElse(null));
            assertEquals(expected, resolve(plugin, ".bedrockfox").orElse(null));
        }
        try (TestPlugin plugin = openVelocity(file)) {
            List<String> expected = List.of(
                    tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                    tuple(OLD_MSG_TIME, 77, EntryAction.MSG));
            for (String name : List.of(".BedrockFox", ".bedrockfox")) {
                assertEquals(name, expected, tuples(lookup(plugin, userParameters(plugin, name))));
            }
        }
    }

    @Test
    public void resolve_readOnly_leavesDatabaseUnchanged() throws Exception {
        File file = baseDatabase();
        long version;
        String before;
        try (Connection connection = TestMigration.openConnection(file)) {
            version = TestMigration.readVersion(file);
            before = rowSnapshot(connection);
        }
        try (TestPlugin plugin = open(file)) {
            resolve(plugin, "legacyfox");
            resolve(plugin, "LegacyFox");
            resolve(plugin, "plainfox");
            assertEquals(version, TestMigration.readVersion(file));
            try (Connection connection = TestMigration.openConnection(file)) {
                assertEquals(before, rowSnapshot(connection));
            }
        }
    }

    @Test
    public void lookup_bothStoredSpellings_returnBothErasInTimeOrder() throws Exception {
        File file = baseDatabase();
        try (TestPlugin plugin = openVelocity(file)) {
            List<String> expected = List.of(
                    tuple(OWNER_SESSION_TIME, OWNER_ID, EntryAction.SESSION),
                    tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                    tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG));
            for (String name : List.of("legacyfox", "LegacyFox")) {
                Parameters parameters = userParameters(plugin, name);
                assertEquals(name, expected, tuples(lookup(plugin, parameters)));
                assertEquals("the same prebuilt parameters must give the same result",
                        expected, tuples(lookup(plugin, parameters)));
                assertEquals("a clone must not leak state",
                        expected, tuples(lookup(plugin, parameters.clone())));
                assertEquals(name, 3, count(plugin, parameters));
                assertEquals(name, 3, count(plugin, parameters));
            }
            List<String> msgExpected = List.of(
                    tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                    tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG));
            for (String name : List.of("legacyfox", "LegacyFox")) {
                Parameters parameters = userParameters(plugin, name);
                parameters.action(null, "msg");
                assertEquals(name, msgExpected, tuples(lookup(plugin, parameters)));
                assertEquals(name, 2, count(plugin, parameters));
            }
            assertEquals("an unrelated name between requests must not leak",
                    List.of(), tuples(lookup(plugin, userParameters(plugin, "targetone"))));
            assertEquals(expected, tuples(lookup(plugin, userParameters(plugin, "LegacyFox"))));
        }
    }

    @Test
    public void lookup_supplementalLegacyRows_onlyBeforeCutover() throws Exception {
        File file = baseWithSupplementalLegacyRows();
        try (TestPlugin plugin = openVelocity(file)) {
            List<String> expected = supplementalTuples();
            for (String name : List.of("legacyfox", "LegacyFox")) {
                Parameters parameters = userParameters(plugin, name);
                assertEquals(name, expected, tuples(lookup(plugin, parameters)));
                assertEquals(name, 4, count(plugin, parameters));
                assertEquals(name, 4, count(plugin, parameters));
            }
        }
    }

    @Test
    public void lookup_msgFilter_returnsOnlyMsgRowsForBothSpellings() throws Exception {
        File file = baseWithSupplementalLegacyRows();
        try (TestPlugin plugin = openVelocity(file)) {
            List<String> expected = List.of(
                    tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                    tuple(SPEC_CUTOVER - 1, LEGACY_ID, EntryAction.MSG),
                    tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG));
            for (String name : List.of("legacyfox", "LegacyFox")) {
                Parameters parameters = userParameters(plugin, name);
                parameters.action(null, "msg");
                assertEquals(name, expected, tuples(lookup(plugin, parameters)));
                assertEquals(name, 3, count(plugin, parameters));
            }
        }
    }

    @Test
    public void lookup_timePredicate_appliesToBothSpellings() throws Exception {
        File file = filterDatabase();
        try (TestPlugin plugin = openVelocity(file)) {
            List<String> expected = List.of(
                    tuple(LEGACY_OTHER_MSG_TIME, LEGACY_ID, EntryAction.MSG),
                    tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG));
            for (String name : List.of("legacyfox", "LegacyFox")) {
                Parameters parameters = userParameters(plugin, name);
                // One millisecond above the upper legacy snowflake, so the owner rows fall out.
                parameters.before(OLD_MSG_TIME / Snowflake.COUNTER_FACTOR + 1);
                assertEquals(name, expected, tuples(lookup(plugin, parameters)));
                assertEquals(name, 2, count(plugin, parameters));
            }
        }
    }

    @Test
    public void lookup_dataPredicate_appliesToBothActorBranchesAndSpellings() throws Exception {
        File file = filterDatabase();
        try (TestPlugin plugin = openVelocity(file)) {
            List<String> expected = List.of(
                    tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                    tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG));
            for (String name : List.of("legacyfox", "LegacyFox")) {
                Parameters parameters = userParameters(plugin, name);
                parameters.data("hello");
                assertEquals(name, expected, tuples(lookup(plugin, parameters)));
                assertEquals(name, 2, count(plugin, parameters));
            }
        }
    }

    @Test
    public void lookup_targetPredicate_appliesToBothActorBranchesAndSpellings() throws Exception {
        File file = filterDatabase();
        try (TestPlugin plugin = openVelocity(file)) {
            List<String> expected = List.of(
                    tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                    tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG));
            for (String name : List.of("legacyfox", "LegacyFox")) {
                Parameters parameters = userParameters(plugin, name);
                parameters.target("targetone");
                assertEquals(name, expected, tuples(lookup(plugin, parameters)));
                assertEquals(name, 2, count(plugin, parameters));
            }
        }
    }

    @Test
    public void lookup_hostileCutoffRows_remainOnTheExactBranch() throws Exception {
        File file = hostileCutoffDatabase();
        try (TestPlugin plugin = openVelocity(file)) {
            List<String> lowerExpected = List.of(
                    tuple(OWNER_SESSION_TIME, OWNER_ID, EntryAction.SESSION),
                    tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                    tuple(SPEC_CUTOVER + 5, LEGACY_ID, EntryAction.MSG),
                    tuple(SPEC_CUTOVER, LEGACY_ID, EntryAction.MSG),
                    tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG));
            List<String> mixedExpected = List.of(
                    tuple(OWNER_SESSION_TIME, OWNER_ID, EntryAction.SESSION),
                    tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                    tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG));

            Parameters lowercase = userParameters(plugin, "legacyfox");
            assertEquals(lowerExpected, tuples(lookup(plugin, lowercase)));
            assertEquals(5, count(plugin, lowercase));

            Parameters mixed = userParameters(plugin, "LegacyFox");
            assertEquals(mixedExpected, tuples(lookup(plugin, mixed)));
            assertEquals(3, count(plugin, mixed));

            lowercase.action(null, "msg");
            assertEquals(lowerExpected.subList(1, lowerExpected.size()),
                    tuples(lookup(plugin, lowercase)));
            assertEquals(4, count(plugin, lowercase));
            mixed.action(null, "msg");
            assertEquals(mixedExpected.subList(1, mixedExpected.size()),
                    tuples(lookup(plugin, mixed)));
            assertEquals(2, count(plugin, mixed));
        }
    }

    @Test
    public void queryPlan_usesUidValueAndActionUidIndexes() throws Exception {
        File file = baseDatabase();
        try (TestPlugin ignored = open(file);
             Connection connection = TestMigration.openConnection(file)) {
            List<String> plan = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "EXPLAIN QUERY PLAN SELECT n.id FROM auxprotect_uids n WHERE n.value=?"
                            + " AND EXISTS (SELECT 1 FROM auxprotect_main m"
                            + " WHERE m.action_id=? AND m.uid=n.id AND m.time<?)")) {
                statement.setString(1, "legacyfox");
                statement.setInt(2, EntryAction.MSG.id);
                statement.setLong(3, LegacyMessageActors.CUTOVER);
                try (ResultSet rs = statement.executeQuery()) {
                    while (rs.next()) {
                        plan.add(rs.getString("detail"));
                    }
                }
            }
            assertTrue(plan.toString(), plan.stream()
                    .anyMatch(detail -> detail.contains("auxprotect_uids") && detail.contains("value=?")));
            String uidIndex = Table.Index.UID.getName(Table.AUXPROTECT_MAIN);
            assertTrue(plan.toString(), plan.stream().anyMatch(detail -> detail.contains(uidIndex)
                    && detail.contains("action_id=?") && detail.contains("uid=?")));
        }
    }


    /**
     * One legacy actor with a real label uid, a real UUID owner, a historical main row and one
     * pre-cutover USERNAME link. Every field is a parameter so each test can change exactly one.
     */
    static File legacyActorCase(int actorId, String actorName, int labelId, String labelName,
                                long mainTime, EntryAction action, long linkTime) throws Exception {
        File file = schemaOnly();
        seed(file, connection -> {
            uid(connection, actorId, actorName);
            uid(connection, labelId, labelName);
            uid(connection, OWNER_ID, OWNER_VALUE);
            mainRow(connection, mainTime, actorId, action, 0, null);
            usernameLink(connection, linkTime, OWNER_ID, labelId);
        });
        return file;
    }

    static File baseWithSupplementalLegacyRows() throws Exception {
        File file = baseDatabase();
        seed(file, TestLegacyMessageActors::supplementalRows);
        return file;
    }

    /** A Velocity-created current-version database holding the base rows plus one pre-cutover legacy MSG. */
    static File velocityBaseWithSupplementalLegacyRows() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "velocity-legacy.db");
        try (TestPlugin ignored = openVelocity(file)) {
            // First startup on Velocity creates the current schema.
        }
        seed(file, connection -> {
            baseRows(connection);
            supplementalRows(connection);
        });
        return file;
    }

    /** Every actor branch has a matching and a nonmatching row for the data and target filters. */
    static File filterDatabase() throws Exception {
        File file = schemaOnly();
        seed(file, connection -> {
            uid(connection, LEGACY_ID, "legacyfox");
            uid(connection, LABEL_ID, "LegacyFox");
            uid(connection, OWNER_ID, OWNER_VALUE);
            uid(connection, 88, "targetone");
            mainRow(connection, OWNER_SESSION_TIME, OWNER_ID, EntryAction.SESSION, 0, null);
            mainRow(connection, OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG, 88, "hello");
            mainRow(connection, OWNER_OTHER_MSG_TIME, OWNER_ID, EntryAction.MSG, 0, "other");
            mainRow(connection, OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG, 88, "hello");
            mainRow(connection, LEGACY_OTHER_MSG_TIME, LEGACY_ID, EntryAction.MSG, 0, "other");
            usernameLink(connection, LINK_TIME, OWNER_ID, LABEL_ID);
        });
        return file;
    }

    /** Base rows plus MSG rows on both sides of the pinned cutover for the exact-branch case. */
    /**
     * A qualifying pair whose mixed label has no main row: the USERNAME link targets the
     * lower-case uid, so the unexpanded mixed lookup is empty while the joined one has both eras.
     */
    static File groupedVelocityDatabase() throws Exception {
        File file = schemaOnly();
        seed(file, connection -> {
            uid(connection, LEGACY_ID, "legacyfox");
            uid(connection, LABEL_ID, "LegacyFox");
            uid(connection, OWNER_ID, OWNER_VALUE);
            mainRow(connection, OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG, 0, null);
            mainRow(connection, OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG, 0, null);
            mainRow(connection, OWNER_SESSION_TIME, OWNER_ID, EntryAction.SESSION, 0, null);
            usernameLink(connection, LINK_TIME, OWNER_ID, LEGACY_ID);
        });
        return file;
    }

    static File hostileCutoffDatabase() throws Exception {
        File file = baseDatabase();
        seed(file, connection -> {
            mainRow(connection, SPEC_CUTOVER, LEGACY_ID, EntryAction.MSG, 0, "boundary");
            mainRow(connection, SPEC_CUTOVER + 5, LEGACY_ID, EntryAction.MSG, 0, "late");
        });
        return file;
    }

    static TestPlugin openVelocity(File file) throws Exception {
        return new TestPlugin(null, null, null, file, null, null) {
            @Override
            public PlatformType getPlatform() {
                return PlatformType.VELOCITY;
            }
        };
    }

    static Parameters userParameters(TestPlugin plugin, String user) throws Exception {
        Parameters parameters = new Parameters(Table.AUXPROTECT_MAIN);
        parameters.user(user);
        return parameters;
    }

    static List<DbEntry> lookup(TestPlugin plugin, Parameters parameters) throws Exception {
        return plugin.getSqlManager().getLookupManager().lookup(parameters);
    }

    static int count(TestPlugin plugin, Parameters parameters) throws Exception {
        return plugin.getSqlManager().getLookupManager().count(parameters);
    }

    static String summaryRow(long time, String actor, EntryAction action) {
        return time + ":" + actor + ":" + action.id;
    }

    static String tuple(long snowflake, int uid, EntryAction action) {
        return snowflake + ":" + uid + ":" + action.id;
    }

    static List<String> tuples(List<DbEntry> entries) throws Exception {
        List<String> out = new ArrayList<>();
        for (DbEntry entry : entries) {
            out.add(tuple(entry.getSnowflake(), entry.getUid(), entry.getAction()));
        }
        return out;
    }

    static List<String> supplementalTuples() {
        return List.of(
                tuple(OWNER_SESSION_TIME, OWNER_ID, EntryAction.SESSION),
                tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                tuple(SPEC_CUTOVER - 1, LEGACY_ID, EntryAction.MSG),
                tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG));
    }

    static List<String> summary(List<DbEntry> entries) throws Exception {
        List<String> out = new ArrayList<>();
        for (DbEntry entry : entries) {
            out.add(entry.getSnowflake() + ":" + entry.getUserUUID() + ":" + entry.getAction().id);
        }
        return out;
    }

    @Test
    public void gatedOutLookups_matchBaseline() throws Exception {
        File file = baseWithSupplementalLegacyRows();
        try (TestPlugin velocity = openVelocity(file)) {
            Parameters uuidActor = new Parameters(Table.AUXPROTECT_MAIN);
            uuidActor.user(UUID.fromString("00000000-0000-0000-0000-000000000001"), false);
            // The gate no longer rejects a name by its shape; a UUID has no legacy MSG actor, so
            // the resolver declines and the result is the untouched baseline.
            assertEligibleButBaseline(velocity, uuidActor);

            Parameters targetOnly = new Parameters(Table.AUXPROTECT_MAIN);
            targetOnly.target("targetone");
            assertGatedOutAndBaseline(velocity, targetOnly);

            assertGatedOutAndBaseline(velocity, userParameters(velocity, "!LegacyFox"));
            assertGatedOutAndBaseline(velocity, userParameters(velocity, "legacyfox,LegacyFox"));

            Parameters sessionOnly = userParameters(velocity, "LegacyFox");
            sessionOnly.action(null, "session");
            assertGatedOutAndBaseline(velocity, sessionOnly);

            Parameters combine = userParameters(velocity, "LegacyFox");
            combine.flag(Parameters.Flag.COMBINE_USER_TARGET);
            assertGatedOutAndBaseline(velocity, combine);

            Parameters hidden = userParameters(velocity, "LegacyFox");
            hidden.flag(Parameters.Flag.HIDE_DATA);
            assertGatedOutAndBaseline(velocity, hidden);
        }
        try (TestPlugin spigot = open(file)) {
            assertGatedOutAndBaseline(spigot, userParameters(spigot, "LegacyFox"));
            assertGatedOutAndBaseline(spigot, userParameters(spigot, "legacyfox"));
        }
    }

    @Test
    public void groupedVelocityLookup_matchesUnexpandedBaseline() throws Exception {
        File file = groupedVelocityDatabase();
        try (TestPlugin velocity = openVelocity(file)) {
            Parameters grouped = userParameters(velocity, "LegacyFox");
            grouped.group(5);
            assertFalse("grouped lookups must not expand",
                    LookupManager.legacyExpansionEligible(grouped, velocity, false));
            assertEquals("the unexpanded baseline finds no rows by the mixed label's own id",
                    List.of(), tuples(baselineLookup(velocity, grouped)));
            assertEquals(0, baselineCount(velocity, grouped));
            assertEquals("a grouped Velocity lookup must match the baseline rows",
                    tuples(baselineLookup(velocity, grouped)), tuples(lookup(velocity, grouped)));
            assertEquals("a grouped Velocity count must match the baseline count",
                    baselineCount(velocity, grouped), count(velocity, grouped));

            Parameters ungrouped = userParameters(velocity, "LegacyFox");
            assertEquals("the same mixed input without grouping still joins both eras",
                    List.of(
                            tuple(OWNER_SESSION_TIME, OWNER_ID, EntryAction.SESSION),
                            tuple(OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG),
                            tuple(OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG)),
                    tuples(lookup(velocity, ungrouped)));
            assertEquals(3, count(velocity, ungrouped));
        }
    }

    @Test
    public void groupedSpigotLookup_matchesBaseline() throws Exception {
        File file = baseWithSupplementalLegacyRows();
        try (TestPlugin spigot = open(file)) {
            Parameters grouped = userParameters(spigot, "LegacyFox");
            grouped.group(5);
            assertGatedOut(spigot, grouped);
            assertEquals(summary(baselineLookup(spigot, grouped)),
                    summary(flatten(lookup(spigot, grouped))));
            assertEquals(baselineCount(spigot, grouped), count(spigot, grouped));
        }
    }

    @Test
    public void mysqlDialect_isGatedOutWithoutAServer() throws Exception {
        File file = baseDatabase();
        try (TestPlugin velocity = openVelocity(file)) {
            Parameters parameters = userParameters(velocity, "LegacyFox");
            assertTrue("SQLite on Velocity may expand",
                    LookupManager.legacyExpansionEligible(parameters, velocity, false));
            assertFalse("MySQL must not expand",
                    LookupManager.legacyExpansionEligible(parameters, velocity, true));
            assertNotEquals("the expanded builder still differs when handed ids",
                    String.join(" AND ", parameters.toSQL(velocity)),
                    String.join(" AND ", parameters.toSQL(velocity, LEGACY_ID, OWNER_ID,
                            LegacyMessageActors.CUTOVER)));
        }
    }

    @Test
    public void modernOnlyNames_doNotMixAcrossSpellings() throws Exception {
        File file = modernOnlyDatabase();
        try (TestPlugin velocity = openVelocity(file)) {
            Parameters lowercase = userParameters(velocity, "modernfox");
            assertEligibleButBaseline(velocity, lowercase);
            assertEquals(List.of(summaryRow(OWNER_MSG_TIME, "modernfox", EntryAction.MSG)),
                    summary(lookup(velocity, lowercase)));

            Parameters mixed = userParameters(velocity, "ModernFox");
            assertEligibleButBaseline(velocity, mixed);
            assertEquals(List.of(summaryRow(OWNER_SESSION_TIME, OWNER_VALUE, EntryAction.SESSION)),
                    summary(lookup(velocity, mixed)));
        }
    }

    @Test
    public void ambiguousLegacyName_fallsBackToExactFilters() throws Exception {
        File file = baseDatabase();
        seed(file, connection -> {
            uid(connection, 4768, "$00000000-0000-0000-0000-000000000002");
            mainRow(connection, OWNER_SESSION_TIME + 1, 4768, EntryAction.SESSION, 0, null);
            usernameLink(connection, LegacyMessageActors.CUTOVER + 1, 4768, LABEL_ID);
        });
        try (TestPlugin velocity = openVelocity(file)) {
            Parameters mixed = userParameters(velocity, "LegacyFox");
            assertEligibleButBaseline(velocity, mixed);
            assertEquals(List.of(summaryRow(OWNER_SESSION_TIME + 1, "$00000000-0000-0000-0000-000000000002",
                    EntryAction.SESSION)), summary(lookup(velocity, mixed)));

            Parameters lowercase = userParameters(velocity, "legacyfox");
            assertEligibleButBaseline(velocity, lowercase);
            assertEquals(List.of(summaryRow(OLD_MSG_TIME, "legacyfox", EntryAction.MSG)),
                    summary(lookup(velocity, lowercase)));
        }
    }

    @Test
    public void freshV21UsernameLookupsStayExact() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "fresh-v21.db");
        UUID uuid = UUID.fromString("00000000-0000-0000-0000-0000000000ab");
        int playerId;
        try (TestPlugin plugin = new TestPlugin(null, null, null, file, null, null)) {
            assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
            plugin.getSqlManager().getUserManager().updateUsernameAndIP(uuid, "Alice", "1.2.3.4");
            plugin.drain();
            playerId = plugin.getSqlManager().getUserManager().getUID("$" + uuid, false);
            assertTrue(playerId > 0);
        }
        long messageTime = System.currentTimeMillis() * Snowflake.COUNTER_FACTOR;
        seed(file, connection -> mainRow(connection, messageTime,
                playerId, EntryAction.MSG, 0, "hello"));
        try (TestPlugin velocity = openVelocity(file)) {
            Parameters byName = userParameters(velocity, "Alice");
            List<DbEntry> rows = lookup(velocity, byName);
            assertEquals(List.of(summaryRow(messageTime, "$" + uuid, EntryAction.MSG)),
                    summary(rows));
            assertEquals(summary(baselineLookup(velocity, byName)), summary(rows));

            try {
                userParameters(velocity, "alice");
                fail("a cold difference in case must stay unresolved");
            } catch (LookupException expected) {
                assertEquals("the exact-name miss must be reported as not found",
                        Language.L.LOOKUP_PLAYERNOTFOUND, expected.getLang());
            }

            Parameters byUuid = new Parameters(Table.AUXPROTECT_MAIN);
            byUuid.user(uuid, false);
            assertEquals(summary(rows), summary(lookup(velocity, byUuid)));
            assertEquals(1, count(velocity, byUuid));
            assertEquals(1, count(velocity, byName));
        }
    }

    @Test
    public void repeatedLookupsAndReopen_leaveSchemaVersionAndRowsUntouched() throws Exception {
        File file = velocityBaseWithSupplementalLegacyRows();
        assertEquals("a Velocity database is created at the current target",
                MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
        Map<String, List<String>> before = fullSnapshot(file);
        assertEquals(List.of(), backupFiles(file));
        assertUnchangedSnapshot(file, before);

        List<String> expected = supplementalTuples();
        try (TestPlugin velocity = openVelocity(file)) {
            for (String name : List.of("legacyfox", "LegacyFox")) {
                Parameters parameters = userParameters(velocity, name);
                assertEquals(name, expected, tuples(lookup(velocity, parameters)));
                assertEquals(name, expected, tuples(lookup(velocity, parameters)));
                assertEquals(name, 4, count(velocity, parameters));
                assertEquals(name, 4, count(velocity, parameters));
            }
        }
        assertEquals(before, fullSnapshot(file));
        assertUnchangedSnapshot(file, before);

        try (TestPlugin velocity = openVelocity(file)) {
            for (String name : List.of("legacyfox", "LegacyFox")) {
                Parameters parameters = userParameters(velocity, name);
                assertEquals("after reopen " + name, expected, tuples(lookup(velocity, parameters)));
                assertEquals("after reopen " + name, expected, tuples(lookup(velocity, parameters)));
                assertEquals("after reopen " + name, 4, count(velocity, parameters));
                assertEquals("after reopen " + name, 4, count(velocity, parameters));
            }
        }
        assertEquals(before, fullSnapshot(file));
        assertUnchangedSnapshot(file, before);
        try (Connection connection = TestMigration.openConnection(file)) {
            assertEquals(1, TestMigration.count(connection,
                    "SELECT COUNT(*) FROM auxprotect_version"));
            assertEquals(1, TestMigration.count(connection,
                    "SELECT COUNT(*) FROM auxprotect_uids WHERE value='legacyfox'"));
            assertEquals(1, TestMigration.count(connection,
                    "SELECT COUNT(*) FROM auxprotect_uids WHERE value='LegacyFox'"));
        }
    }

    @Test
    public void queryCells_delimiterCollidingRows_stayDistinct() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "cell-collision.db");
        try (Connection connection = TestMigration.openConnection(file)) {
            connection.setAutoCommit(false);
            TestMigration.execute(connection, "CREATE TABLE collision (first TEXT, second TEXT)");
            TestMigration.execute(connection, "INSERT INTO collision (first,second) VALUES (?,?)",
                    "a", "b\u0001java.lang.String:c");
            TestMigration.execute(connection, "INSERT INTO collision (first,second) VALUES (?,?)",
                    "a\u0001java.lang.String:b", "c");
            TestMigration.execute(connection, "INSERT INTO collision (first,second) VALUES (?,?)",
                    "a", "b\u0001java.lang.String:c");
            connection.commit();
            List<String> rows = queryCells(connection, "SELECT first,second FROM collision");
            assertEquals(3, rows.size());
            assertEquals("a repeated row must be retained", rows.get(0), rows.get(1));
            assertNotEquals("cells split at different boundaries must not merge",
                    rows.get(1), rows.get(2));
            assertEquals("the row order must be deterministic",
                    rows, queryCells(connection, "SELECT first,second FROM collision"));
        }
    }

    @Test
    public void queryCells_nullAndLiteralNullText_stayDistinct() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "cell-null.db");
        try (Connection connection = TestMigration.openConnection(file)) {
            connection.setAutoCommit(false);
            TestMigration.execute(connection, "CREATE TABLE nulls (value TEXT)");
            TestMigration.execute(connection, "INSERT INTO nulls (value) VALUES (?)", (Object) null);
            TestMigration.execute(connection, "INSERT INTO nulls (value) VALUES (?)", "<null>");
            TestMigration.execute(connection, "INSERT INTO nulls (value) VALUES (?)", "null");
            connection.commit();
            List<String> rows = queryCells(connection, "SELECT value FROM nulls");
            assertEquals(3, rows.size());
            assertNotEquals("SQL NULL and literal '<null>' must stay distinct",
                    rows.get(0), rows.get(1));
            assertNotEquals("SQL NULL and literal 'null' must stay distinct",
                    rows.get(0), rows.get(2));
            assertNotEquals("literal '<null>' and literal 'null' must stay distinct",
                    rows.get(1), rows.get(2));
        }
    }

    @Test
    public void fullSnapshot_schemaIncludesEverySqliteMasterColumn() throws Exception {
        File file = baseDatabase();
        Map<String, List<String>> snapshot = fullSnapshot(file);
        List<String> columns = sqliteMasterColumns(file);
        assertTrue("sqlite_master must expose its full column set, got " + columns,
                columns.containsAll(List.of("type", "name", "tbl_name", "rootpage", "sql")));
        List<String> schema = snapshot.get("schema");
        assertFalse("the schema snapshot must not be empty", schema.isEmpty());
        for (String row : schema) {
            assertEquals("every schema row must carry all " + columns.size() + " columns: " + row,
                    columns.size(), cellsOfRow(row).size());
        }
    }

    /** The sqlite_master column names as the database reports them. */
    static List<String> sqliteMasterColumns(File file) throws SQLException {
        try (Connection connection = TestMigration.openConnection(file);
             var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT * FROM sqlite_master WHERE 0")) {
            ResultSetMetaData meta = rs.getMetaData();
            List<String> out = new ArrayList<>();
            for (int i = 1; i <= meta.getColumnCount(); i++) out.add(meta.getColumnName(i));
            return out;
        }
    }

    /** Splits a row produced by the length-prefixed typed cell encoding back into its cells. */
    static List<String> cellsOfRow(String row) {
        List<String> cells = new ArrayList<>();
        int index = 0;
        while (index < row.length()) {
            int typeEnd = row.indexOf(':', index);
            int lengthEnd = row.indexOf(':', typeEnd + 1);
            int length = Integer.parseInt(row.substring(typeEnd + 1, lengthEnd));
            int end = lengthEnd + 1 + length;
            cells.add(row.substring(index, end));
            index = end;
        }
        return cells;
    }

    static void assertUnchangedSnapshot(File file, Map<String, List<String>> before)
            throws SQLException {
        assertEquals(MigrationManager.TARGET_DB_VERSION, TestMigration.readVersion(file));
        assertEquals(before, fullSnapshot(file));
        assertEquals(List.of(), backupFiles(file));
    }

    @Test
    public void databaseStampedAheadOfTarget_isNotDowngradedOrMerged() throws Exception {
        File file = baseDatabase();
        int stamped = MigrationManager.TARGET_DB_VERSION + 1;
        try (Connection connection = TestMigration.openConnection(file)) {
            connection.setAutoCommit(false);
            TestMigration.execute(connection,
                    "INSERT INTO auxprotect_version (time,version) VALUES (?,?)",
                    System.currentTimeMillis() + 60000, stamped);
            connection.commit();
        }
        Map<String, List<String>> before = snapshot(file);
        try (TestPlugin velocity = openVelocity(file)) {
            assertEquals(stamped, velocity.getSqlManager().getVersion());
            assertEquals(new LegacyMessageActors.ActorPair(LEGACY_ID, OWNER_ID),
                    resolve(velocity, "LegacyFox").orElse(null));
            assertEquals(3, lookup(velocity, userParameters(velocity, "legacyfox")).size());
            assertEquals(3, count(velocity, userParameters(velocity, "LegacyFox")));
        }
        assertEquals("no reverse migration is assumed", before, snapshot(file));
        assertEquals(stamped, TestMigration.readVersion(file));
        assertTrue("the stamped version must be ahead of the target",
                TestMigration.readVersion(file) > MigrationManager.TARGET_DB_VERSION);
        assertEquals(List.of(), backupFiles(file));
        try (Connection connection = TestMigration.openConnection(file)) {
            assertEquals(1, TestMigration.count(connection,
                    "SELECT COUNT(*) FROM auxprotect_uids WHERE value='legacyfox'"));
            assertEquals(1, TestMigration.count(connection,
                    "SELECT COUNT(*) FROM auxprotect_uids WHERE value='LegacyFox'"));
        }
    }

    static File modernOnlyDatabase() throws Exception {
        File file = schemaOnly();
        seed(file, connection -> {
            uid(connection, 91, "modernfox");
            uid(connection, 92, "ModernFox");
            uid(connection, OWNER_ID, OWNER_VALUE);
            mainRow(connection, OWNER_MSG_TIME, 91, EntryAction.MSG, 0, null);
            mainRow(connection, OWNER_SESSION_TIME, OWNER_ID, EntryAction.SESSION, 0, null);
            usernameLink(connection, OWNER_MSG_TIME + 1, OWNER_ID, 92);
        });
        return file;
    }

    /** The production SQL builder before the fix: no expansion, same hint, order and limit. */
    static List<DbEntry> baselineLookup(TestPlugin plugin, Parameters parameters) throws Exception {
        SQLManager sql = plugin.getSqlManager();
        String[] sqlstmts = parameters.toSQL(plugin);
        ArrayList<String> writeParams = new ArrayList<>(Arrays.asList(sqlstmts).subList(1, sqlstmts.length));
        String stmt = "SELECT * FROM " + parameters.getTable();
        if (!parameters.getActions().isEmpty() && plugin.getAPConfig().isIndexing()) {
            if (!parameters.getUsers().isEmpty()) {
                stmt += " " + sql.indexedBy(Table.Index.UID.getName(parameters.getTable()));
            } else if (parameters.getTable().hasLocation(plugin.getPlatform())
                    && !parameters.getRadius().isEmpty() && parameters.getWorldID() >= 0) {
                stmt += " " + sql.indexedBy(Table.Index.XZ.getName(parameters.getTable()));
            }
        }
        if (sqlstmts[0].length() > 1) {
            stmt += " WHERE " + sqlstmts[0];
        }
        stmt += " ORDER BY time DESC LIMIT " + (SQLManager.MAX_LOOKUP_SIZE + 1) + ";";
        return sql.getLookupManager().lookup(parameters.getTable(), stmt, writeParams);
    }

    static int baselineCount(TestPlugin plugin, Parameters parameters) throws Exception {
        SQLManager sql = plugin.getSqlManager();
        String[] sqlstmts = parameters.toSQL(plugin);
        String stmt = sql.getCountStmt() + parameters.getTable();
        if (sqlstmts[0].length() > 1) {
            stmt += " WHERE " + sqlstmts[0];
        }
        Object[] args = Arrays.copyOfRange(sqlstmts, 1, sqlstmts.length);
        return sql.query(stmt, rs -> rs.next() ? rs.getInt(1) : 0, 3000L, args);
    }

    static void assertGatedOut(TestPlugin plugin, Parameters parameters) {
        assertFalse("the gate must not widen this lookup",
                LookupManager.legacyExpansionEligible(parameters, plugin, false));
    }

    static void assertGatedOutAndBaseline(TestPlugin plugin, Parameters parameters) throws Exception {
        assertGatedOut(plugin, parameters);
        assertEquals(summary(baselineLookup(plugin, parameters)), summary(lookup(plugin, parameters)));
        assertEquals(baselineCount(plugin, parameters), count(plugin, parameters));
    }

    static void assertEligibleButBaseline(TestPlugin plugin, Parameters parameters) throws Exception {
        assertTrue("the gate may consider this lookup",
                LookupManager.legacyExpansionEligible(parameters, plugin, false));
        assertEquals(summary(baselineLookup(plugin, parameters)), summary(lookup(plugin, parameters)));
        assertEquals(baselineCount(plugin, parameters), count(plugin, parameters));
    }

    static List<DbEntry> flatten(List<DbEntry> rows) {
        List<DbEntry> out = new ArrayList<>();
        for (DbEntry row : rows) {
            if (row instanceof DbEntryGroup group) {
                out.addAll(group.getEntries());
            } else {
                out.add(row);
            }
        }
        return out;
    }

    /** Sorted sqlite_master plus every column of every row of the four legacy-relevant tables. */
    static Map<String, List<String>> fullSnapshot(File file) throws SQLException {
        try (Connection connection = TestMigration.openConnection(file)) {
            Map<String, List<String>> out = new LinkedHashMap<>();
            out.put("schema", queryCells(connection, "SELECT * FROM sqlite_master"));
            for (String table : List.of("auxprotect_uids", "auxprotect_longterm",
                    "auxprotect_version", "auxprotect_main")) {
                out.put(table, queryCells(connection, "SELECT * FROM " + table));
            }
            return out;
        }
    }

    static List<String> queryCells(Connection connection, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (var statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                StringBuilder row = new StringBuilder();
                for (int i = 1; i <= columns; i++) {
                    row.append(encodeCell(rs.getObject(i)));
                }
                out.add(row.toString());
            }
        }
        Collections.sort(out);
        return out;
    }

    /**
     * One cell as type, payload length and payload, so cell boundaries cannot be lost: the type and
     * length prefix make the concatenation of cells unambiguous and keep nulls and blobs distinct.
     */
    static String encodeCell(Object value) {
        if (value == null) return "null:0:";
        if (value instanceof byte[] bytes) {
            String hex = HexFormat.of().formatHex(bytes);
            return "[B:" + hex.length() + ":" + hex;
        }
        String text = value.toString();
        return value.getClass().getName() + ":" + text.length() + ":" + text;
    }

    static Map<String, List<String>> snapshot(File file) throws SQLException {
        try (Connection connection = TestMigration.openConnection(file)) {
            Map<String, List<String>> out = new LinkedHashMap<>();
            out.put("schema", queryRows(connection, "SELECT type,name,tbl_name,COALESCE(sql,'')"
                    + " FROM sqlite_master ORDER BY type,name"));
            out.put("uids", queryRows(connection,
                    "SELECT id,value FROM auxprotect_uids ORDER BY id"));
            out.put("longterm", queryRows(connection,
                    "SELECT time,uid,action_id,target_id FROM auxprotect_longterm ORDER BY time"));
            out.put("version", queryRows(connection,
                    "SELECT time,version FROM auxprotect_version ORDER BY time"));
            out.put("main", queryRows(connection,
                    "SELECT time,uid,action_id,target_id,data FROM auxprotect_main ORDER BY time"));
            return out;
        }
    }

    static List<String> backupFiles(File database) {
        List<String> out = new ArrayList<>();
        File[] files = database.getParentFile().listFiles();
        if (files == null) return out;
        for (File file : files) {
            if (file.getName().contains(".pre-v")) out.add(file.getName());
            if (file.getName().equals("backups") && file.isDirectory()) {
                String[] names = file.list();
                if (names != null) {
                    for (String name : names) out.add("backups/" + name);
                }
            }
        }
        Collections.sort(out);
        return out;
    }

    static File schemaOnly() throws Exception {
        File file = new File(MigrationFixtures.newDirectory(), "legacy.db");
        try (TestPlugin ignored = new TestPlugin(null, null, null, file, null, null)) {
        }
        seed(file, connection -> TestMigration.execute(connection,
                "INSERT INTO auxprotect_worlds (name,wid) VALUES (?,?)", "world", 0));
        return file;
    }

    static File baseDatabase() throws Exception {
        File file = schemaOnly();
        seed(file, TestLegacyMessageActors::baseRows);
        return file;
    }

    static void baseRows(Connection connection) throws SQLException {
        uid(connection, LEGACY_ID, "legacyfox");
        uid(connection, LABEL_ID, "LegacyFox");
        uid(connection, OWNER_ID, OWNER_VALUE);
        uid(connection, 88, "targetone");
        mainRow(connection, OLD_MSG_TIME, LEGACY_ID, EntryAction.MSG, 0, null);
        mainRow(connection, OWNER_MSG_TIME, OWNER_ID, EntryAction.MSG, 0, null);
        mainRow(connection, OWNER_SESSION_TIME, OWNER_ID, EntryAction.SESSION, 0, null);
        usernameLink(connection, LINK_TIME, OWNER_ID, LABEL_ID);
    }

    static void supplementalRows(Connection connection) throws SQLException {
        uid(connection, 93, "otherfox");
        uid(connection, 54560, "OtherFox");
        mainRow(connection, OLD_MSG_TIME + 50, 93, EntryAction.MSG, 0, null);
        usernameLink(connection, LINK_TIME + 11, OWNER_ID, 54560);
        mainRow(connection, SPEC_CUTOVER - 1, LEGACY_ID, EntryAction.MSG, 88, "hello");
    }

    static TestPlugin open(File file) throws Exception {
        return new TestPlugin(null, null, null, file, null, null);
    }

    static Optional<LegacyMessageActors.ActorPair> resolve(TestPlugin plugin, String label) throws Exception {
        SQLManager sql = plugin.getSqlManager();
        return sql.execute((ConnectionFunction<Optional<LegacyMessageActors.ActorPair>>) connection ->
                new LegacyMessageActors(connection, sql).resolve(label), 3000L);
    }

    static void seed(File file, Seed seed) throws Exception {
        try (Connection connection = TestMigration.openConnection(file)) {
            connection.setAutoCommit(false);
            seed.run(connection);
            connection.commit();
        }
    }

    interface Seed {
        void run(Connection connection) throws SQLException;
    }

    static void uid(Connection connection, int id, String value) throws SQLException {
        TestMigration.execute(connection,
                "INSERT INTO auxprotect_uids (id,value) VALUES (?,?)", id, value);
    }

    static void mainRow(Connection connection, long time, int uid, EntryAction action, int targetId,
                        String data) throws SQLException {
        TestMigration.execute(connection, "INSERT INTO auxprotect_main"
                        + " (time,uid,action_id,target_id,data) VALUES (?,?,?,?,?)",
                time, uid, action.id, targetId, data);
    }

    static void usernameLink(Connection connection, long time, int ownerId, int labelId) throws SQLException {
        TestMigration.execute(connection, "INSERT INTO auxprotect_longterm"
                        + " (time,uid,action_id,target_id) VALUES (?,?,?,?)",
                time, ownerId, EntryAction.USERNAME.id, labelId);
    }

    private static String rowSnapshot(Connection connection) throws SQLException {
        return queryRows(connection, "SELECT id,value FROM auxprotect_uids ORDER BY id")
                + "|" + queryRows(connection, "SELECT time,uid,action_id,target_id,data FROM auxprotect_main ORDER BY time")
                + "|" + queryRows(connection, "SELECT time,uid,action_id,target_id FROM auxprotect_longterm ORDER BY time");
    }

    static List<String> queryRows(Connection connection, String sql) throws SQLException {
        List<String> out = new ArrayList<>();
        try (var statement = connection.createStatement(); ResultSet rs = statement.executeQuery(sql)) {
            int columns = rs.getMetaData().getColumnCount();
            while (rs.next()) {
                StringBuilder row = new StringBuilder();
                for (int i = 1; i <= columns; i++) {
                    if (i > 1) row.append(',');
                    row.append(rs.getString(i));
                }
                out.add(row.toString());
            }
        }
        return out;
    }
}
