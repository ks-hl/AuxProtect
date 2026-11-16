package dev.heliosares.auxprotect.utils;

import dev.heliosares.auxprotect.api.AuxProtectAPI;
import dev.heliosares.auxprotect.core.Parameters;
import dev.heliosares.auxprotect.database.DbEntry;
import dev.heliosares.auxprotect.database.EntryAction;
import dev.heliosares.auxprotect.database.Table;
import dev.heliosares.auxprotect.exceptions.AlreadyExistsException;
import dev.heliosares.auxprotect.exceptions.LookupException;
import dev.heliosares.auxprotect.exceptions.ParseException;
import dev.kshl.kshlib.exceptions.BusyException;
import org.junit.Test;

import java.io.IOException;
import java.sql.SQLException;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;

public class TestAPI {
    @Test
    public void testAPI() throws SQLException, BusyException, IOException, ClassNotFoundException, AlreadyExistsException, LookupException, ParseException {
        try (TestPlugin testPlugin = new TestPlugin(null, null, null, null, null, null)) {
            EntryAction testAction = AuxProtectAPI.createAction("test", "test_action", "test_action", null);
            assertNotNull(testAction);
            assertThrows(AlreadyExistsException.class, () -> AuxProtectAPI.createAction("test", "test_action", "test_action", null));

            DbEntry entry = new DbEntry("user", testAction, false, "target", "data");
            testPlugin.add(entry);
            testPlugin.drain();
            var lookup = testPlugin.getSqlManager().getLookupManager().lookup(new Parameters(Table.AUXPROTECT_API).addAction(null, testAction, 0));
            assertFalse(lookup.isEmpty());
        }
    }
}
