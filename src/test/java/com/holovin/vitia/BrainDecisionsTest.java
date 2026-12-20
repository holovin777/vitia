package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class BrainDecisionsTest {
    @Test void preservesDefaultOrderAndRotatesEveryProject() {
        var policy = BrainDecisions.DEFAULT;
        for(int i=0;i<6;i++)assertEquals(i,policy.projectAfter(-1,i));
        assertEquals(0,policy.projectAfter(5,0));
        var custom = new BrainDecisions(Map.of(), List.of("MINE_ACCESS","GARDEN","PEN","UPPER_FLOOR","TREE_CLEANUP","HOMESTEAD"));
        assertEquals(2,custom.projectAfter(-1,0));
        assertEquals(3,custom.projectAfter(0,0));
        assertEquals(2,custom.projectAfter(5,0));
        assertEquals(Set.of(0,1,2,3,4,5),java.util.stream.IntStream.range(0,6).mapToObj(i->custom.projectAfter(2,i)).collect(java.util.stream.Collectors.toSet()));
    }

    @Test void rejectsInvalidOrderAndUnsafeThresholds() {
        assertThrows(IllegalArgumentException.class,()->new BrainDecisions(Map.of("COAST_RESERVE",29),List.of()));
        assertThrows(IllegalArgumentException.class,()->new BrainDecisions(Map.of("DEEP_MINE_RESERVE",54),List.of()));
        assertThrows(IllegalArgumentException.class,()->new BrainDecisions(Map.of("RAIL_RESERVE",86),List.of()));
        assertThrows(IllegalArgumentException.class,()->new BrainDecisions(Map.of("MINE_SUPPLY_RETRY_TICKS",0),List.of()));
        assertThrows(IllegalArgumentException.class,()->new BrainDecisions(Map.of("PVP_OVERRIDE",1),List.of()));
        assertThrows(IllegalArgumentException.class,()->new BrainDecisions(Map.of(),List.of("GARDEN")));
        assertThrows(IllegalArgumentException.class,()->new BrainDecisions(Map.of(),List.of("GARDEN","GARDEN","PEN","UPPER_FLOOR","TREE_CLEANUP","HOMESTEAD")));
    }

    @Test void defensivePursuitIsOptionalAndDefaultsAreUnchanged() {
        assertTrue(BrainDecisions.DEFAULT.allowPursuit(10,8));
        var cautious = new BrainDecisions(Map.of("PURSUIT_HEALTH",16,"PURSUIT_FOOD",13),List.of());
        assertFalse(cautious.allowPursuit(15,20));
        assertFalse(cautious.allowPursuit(20,12));
        assertTrue(cautious.allowPursuit(16,13));
    }
}
