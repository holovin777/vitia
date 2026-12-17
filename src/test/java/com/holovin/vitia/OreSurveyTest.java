package com.holovin.vitia;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OreSurveyTest {
    @Test void inspectOnceAndOnlyForgetConfirmedAbsences(){
        var checked=new ArrayList<String>();
        var index=OreSurvey.check(List.of("iron","coal","iron","far","far","coal"),c->{
            checked.add(c);
            return switch(c){
                case "iron" -> OreSurvey.State.PRESENT;
                case "coal" -> OreSurvey.State.MISSING;
                default -> OreSurvey.State.UNLOADED;
            };
        });
        assertEquals(List.of("iron","coal","far"),checked);
        assertEquals(Set.of("iron"),index.present());
        assertEquals(Set.of("coal"),index.missing());
        assertEquals(1,index.unloaded());
    }

    @Test void inspectionBudgetNeverDiscardsUnexaminedSightings(){
        var index=OreSurvey.check(IntStream.range(0,800).boxed().toList(),c->OreSurvey.State.MISSING);
        assertEquals(OreSurvey.MEMORY_LIMIT,index.missing().size());
        assertFalse(index.missing().contains(799));
    }

    @Test void exposedFaceCanBeInReachWhenCentreIsOutside(){
        assertTrue(3*3+1.12*1.12>9);
        assertTrue(OreSurvey.inRange(3,-1.12,0,3));
        assertTrue(OreSurvey.REACH.contains(new OreSurvey.Offset(3,0,0)));
        assertTrue(OreSurvey.REACH.contains(new OreSurvey.Offset(0,4,0)));
        assertFalse(OreSurvey.inRange(3,-1.12,2,3));
        assertFalse(OreSurvey.inRange(3.5,0,0,3));
        assertFalse(OreSurvey.REACH.contains(new OreSurvey.Offset(0,-3,0)));
    }

    @Test void outOfReachTargetsCannotStarveTheWorkStandBatch(){
        var targets=List.of(1,2,3,4,5,6,7,8,9);
        assertEquals(List.of(9,8),OreSurvey.reachableBatch(targets,n->n>=7,java.util.Comparator.reverseOrder(),2));
        assertEquals(List.of(),OreSurvey.reachableBatch(targets,n->false,java.util.Comparator.naturalOrder(),6));
    }
    @Test void approachUsesVisitedJunctionAndKeepsReversibleExit(){
        var exit=new ArrayList<>(List.of("stairs","junction","wall"));
        var edges=Map.of("wall",List.of("junction"),"junction",List.of("wall","corner"),
                "corner",List.of("junction","stand"),"stand",List.of("corner"));
        var walk=OreSurvey.approach("wall",edges::get,c->c.equals("stand")?"iron":null);
        assertNotNull(walk);
        assertEquals(List.of("junction","corner","stand"),walk.steps());
        assertEquals("iron",walk.ore());
        for(String c:walk.steps())assertTrue(UndergroundSurveyPolicy.extendExit(exit,c,4));
        assertEquals(List.of("stairs","junction","corner","stand"),exit);
    }

    @Test void invalidStandAndMissingEdgeDoNotMakeAPlan(){
        var edges=Map.of(0,List.of(1),1,List.of(0),2,List.of(1));
        assertNull(OreSurvey.approach(0,edges::get,c->c==2?7:null));
        assertNull(OreSurvey.approach(0,edges::get,c->null));
        assertNull(OreSurvey.approach(0,edges::get,c->c==0?7:null));
    }

    @Test void walkHonoursBothSearchBounds(){
        var atLimit=OreSurvey.approach(0,c->List.of(c+1),c->c==OreSurvey.STEP_LIMIT?99:null);
        assertNotNull(atLimit);
        assertEquals(OreSurvey.STEP_LIMIT,atLimit.steps().size());
        assertNull(OreSurvey.approach(0,c->List.of(c+1),c->c>OreSurvey.STEP_LIMIT?99:null));
        var examined=new AtomicInteger();
        assertNull(OreSurvey.approach(0,c->IntStream.range(1,500).boxed().toList(),c->{
            examined.incrementAndGet();return null;
        }));
        assertEquals(OreSurvey.WALK_LIMIT-1,examined.get());
    }

    @Test void repeatedEmptyPreviewsStayHomeAndScoutingIsRateLimited(){
        var rest=new SurveyRest();
        for(int i=1;i<=338;i++)assertFalse(rest.canDepart(false,false,i));
        assertEquals(0,rest.breaks());
        assertTrue(rest.canDepart(false,true,1000));
        assertFalse(rest.canDepart(false,true,1001));
        assertTrue(rest.canDepart(true,false,1002));
        assertTrue(rest.canDepart(false,true,1000+SurveyRest.REST_MS));
    }

    @Test void actualMissesTriggerRestOnlyAfterSafeExitAndProgressResetsStreak(){
        var rest=new SurveyRest();
        assertFalse(rest.finished(false,true));
        assertFalse(rest.finished(false,true));
        assertFalse(rest.finished(true,true));
        assertFalse(rest.finished(false,true));
        assertFalse(rest.finished(false,true));
        assertTrue(rest.finished(false,true));
        assertFalse(rest.canDepart(true,false,500000));
        rest.arrived(500000);
        assertFalse(rest.canDepart(true,false,500000+SurveyRest.REST_MS-1));
        assertTrue(rest.canDepart(true,false,500000+SurveyRest.REST_MS));
        assertEquals(1,rest.breaks());
    }
}
