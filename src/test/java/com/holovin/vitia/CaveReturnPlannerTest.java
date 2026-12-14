package com.holovin.vitia;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CaveReturnPlannerTest {
    @Test void bypassRejoinsEarlierIndexThroughUnmappedCells(){
        List<String> saved=List.of("anchor","early","blocked","here","later");
        Map<String,List<String>> graph=Map.of("here",List.of("later","a"),"later",List.of("here"),
                "a",List.of("here","b"),"b",List.of("a","early"),"early",List.of("b"));
        assertEquals(List.of("a","b","early"),CaveReturnPlanner.find("here",3,saved::indexOf,
                c->graph.getOrDefault(c,List.of())));
    }
    @Test void preferEarlierReachablePointOverNearestLaterPoint(){
        List<String> saved=List.of("anchor","early","near","here");
        Map<String,List<String>> graph=Map.of("here",List.of("near","a"),"near",List.of("here"),
                "a",List.of("here","early"),"early",List.of("a","anchor"));
        assertEquals(List.of("a","early","anchor"),CaveReturnPlanner.find("here",3,saved::indexOf,
                c->graph.getOrDefault(c,List.of())));
    }
    @Test void noProgressWhenOnlyCurrentOrLaterCellsAreReachable(){
        List<String> saved=List.of("anchor","here","later");
        assertTrue(CaveReturnPlanner.find("here",1,saved::indexOf,
                c->c.equals("here")?List.of("later"):List.of("here")).isEmpty());
    }
    @Test void displacedBodyCanRejoinEarlierCellWithoutOscillatingToNearest(){
        List<String> saved=List.of("anchor","early","old");
        Map<String,List<String>> graph=Map.of("off",List.of("old","a"),"old",List.of("off"),
                "a",List.of("off","early"));
        assertEquals(List.of("a","early"),CaveReturnPlanner.find("off",2,saved::indexOf,
                c->graph.getOrDefault(c,List.of())));
    }
    @Test void alternateVerifiedShaftCanBeReachedWhenOldAnchorIsBlocked(){
        List<String> old=List.of("blocked-anchor","blocked-edge","here");
        Map<String,List<String>> graph=Map.of("here",List.of("junction"),"junction",List.of("here","shaft-12"),"shaft-12",List.of("junction","shaft-11"));
        assertTrue(CaveReturnPlanner.find("here",2,old::indexOf,c->graph.getOrDefault(c,List.of())).isEmpty());
        assertEquals(List.of("junction","shaft-12","shaft-11"),
                CaveReturnPlanner.find("here",66,c->c.equals("shaft-11")?11:c.equals("shaft-12")?12:-1,
                        c->graph.getOrDefault(c,List.of())));
    }
    @Test void searchIsBoundedEvenForUnlimitedGraph(){
        AtomicInteger calls=new AtomicInteger();
        assertTrue(CaveReturnPlanner.find(0,1,c->-1,c->{calls.incrementAndGet();return List.of(c*3+1,c*3+2,c*3+3);}).isEmpty());
        assertTrue(calls.get()<=CaveReturnPlanner.MAX_NODES);
    }
}
