package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.runtime.WorldModel.Truth.*;
class WorldModelTest {
    private WorldModel.Observation seen(WorldModel.Truth truth,long time) {
        return new WorldModel.Observation(truth,time,100);
    }
    @Test void expiresAndRejectsFutureObservations() {
        var m=WorldModel.empty("vitia").update(1,Map.of("chest",seen(PRESENT,100)));
        assertEquals(UNKNOWN,m.truth("chest",99));
        assertEquals(PRESENT,m.truth("chest",199));
        assertEquals(UNKNOWN,m.truth("chest",200));
        assertEquals(UNKNOWN,m.truth("missing",150));
    }
    @Test void rejectsOldUpdates() {
        var m=WorldModel.empty("vitia").update(2,Map.of("chest",seen(PRESENT,100)));
        assertThrows(IllegalArgumentException.class,()->m.update(2,Map.of()));
        assertThrows(IllegalArgumentException.class,()->m.update(3,Map.of("chest",seen(ABSENT,99))));
    }
    @Test void isolatesCharactersAndSnapshots() {
        var old=WorldModel.empty("vitia");
        var next=old.update(1,Map.of("iron",seen(PRESENT,100)));
        assertTrue(old.facts(100).isEmpty());
        assertTrue(WorldModel.empty("mira").facts(100).isEmpty());
        assertEquals(Set.of("iron"),next.facts(100));
        assertTrue(next.update(2,Map.of("iron",seen(ABSENT,101))).facts(101).isEmpty());
    }
    @Test void plannerUsesOnlyFreshPositiveFacts() {
        var m=WorldModel.empty("vitia").update(1,Map.of("iron",seen(PRESENT,100)));
        var craft=new ActionPlanner.Action("craft",Set.of("iron"),Set.of("pick"),Set.of("iron"),1);
        assertEquals(ActionPlanner.Status.FOUND,m.plan(150,Set.of("pick"),List.of(craft),20).status());
        assertEquals(ActionPlanner.Status.UNREACHABLE,m.plan(200,Set.of("pick"),List.of(craft),20).status());
    }
}
