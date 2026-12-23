package com.holovin.vitia.runtime;

import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CraftFailureTest {
    @TempDir Path dir;

    @Test void onlyDefinitelyUnsentCommandsReleaseJournal() throws Exception {
        var request = new BridgeContract.Request(1, UUID.randomUUID(),
                new ActionExecutor.Command(UUID.randomUUID(), "vitia", 1, InventorySkills.CRAFT_BREAD, 2000));
        try (var journal = new CraftJournal(dir.resolve("craft.db"))) {
            assertTrue(journal.reserve(request, 100));
            assertFalse(journal.resolveUnsent(request, NavigationIpcClient.Result.DELIVERY_UNKNOWN));
            assertFalse(journal.resolveUnsent(request, NavigationIpcClient.Result.SENT_UNCONFIRMED));
            assertEquals(request, journal.pending("vitia").orElseThrow());
            assertTrue(journal.resolveUnsent(request, NavigationIpcClient.Result.UNAVAILABLE));
            assertTrue(journal.pending("vitia").isEmpty());
            assertFalse(journal.reserve(request, 101));
        }
    }

    @Test void staleRevisionRefusalCannotBeReplayed() {
        var session = UUID.randomUUID();
        var request = new BridgeContract.Request(1, session,
                new ActionExecutor.Command(UUID.randomUUID(), "vitia", 1, InventorySkills.CRAFT_BREAD, 2000));
        var live = new BridgeContract.Snapshot(1, session, new WorldModel("vitia", 2, Map.of()), Set.of(), 100);
        var executor = new CraftTickExecutor();
        var outcome = executor.execute(request, live, 101, 3000, Map.of(), false, null);
        assertEquals(BridgeContract.Admission.STALE_REVISION, outcome.admission());
        assertEquals(BreadExecution.Result.REFUSED, outcome.execution());
        var duplicate = executor.execute(request, live, 102, 3000, Map.of(), false, null);
        assertEquals(BridgeContract.Admission.DUPLICATE, duplicate.admission());
        assertNull(duplicate.execution());
    }
}
