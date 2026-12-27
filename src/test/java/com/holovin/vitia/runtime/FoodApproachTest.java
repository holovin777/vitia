package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FoodApproachTest {
    @Test void goesAroundDeadEndToReachActualFood(){
        var graph=Map.of("start",List.of("dead","path"),"dead",List.of("start"),
            "path",List.of("start","wheat"),"wheat",List.of("path"));
        assertEquals(Optional.of("path"),FoodApproach.firstHop("start",c->graph.getOrDefault(c,List.of()),"wheat"::equals));
        assertTrue(FoodApproach.firstHop("start",c->graph.getOrDefault(c,List.of()),"unreachable"::equals).isEmpty());
    }
    @Test void searchIsBoundedAndNeverClaimsOriginAsStep(){
        assertTrue(FoodApproach.firstHop(0,n->List.of(n+1),n->n==13).isEmpty());
        assertTrue(FoodApproach.firstHop(0,n->List.of(n+1),n->n==0).isEmpty());
        assertEquals(Optional.of(1),FoodApproach.firstHop(0,n->List.of(n+1),n->n==12));
        var visited=new HashSet<Integer>();
        FoodApproach.firstHop(1,n->List.of(n*2,n*2+1),n->{visited.add(n);return false;});
        assertTrue(visited.size()<=127);
    }
}
