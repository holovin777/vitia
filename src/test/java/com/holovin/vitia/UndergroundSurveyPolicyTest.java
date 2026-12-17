package com.holovin.vitia;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UndergroundSurveyPolicyTest {
    @Test void sideEntranceMayBeAboveOrBelowTheStair(){
        assertEquals("up",UndergroundSurveyPolicy.firstOpening(dy->dy==1?"up":null));
        assertEquals("down",UndergroundSurveyPolicy.firstOpening(dy->dy==-1?"down":null));
        assertEquals("level",UndergroundSurveyPolicy.firstOpening(dy->dy==0?"level":"other"));
    }
    @Test void noJumpOrDropToASecondLevel(){
        var checked=new ArrayList<Integer>();
        assertNull(UndergroundSurveyPolicy.<String>firstOpening(dy->{
            checked.add(dy);
            return Math.abs(dy)>1?"too far":null;
        }));
        assertEquals(List.of(0,-1,1),checked);
    }
    @Test void twoDarkStepsRequireALitAnchor(){
        assertTrue(UndergroundSurveyPolicy.allowDark(0,6,true,false));
        assertTrue(UndergroundSurveyPolicy.allowDark(1,6,true,false));
        assertFalse(UndergroundSurveyPolicy.allowDark(2,32,true,false));
        assertFalse(UndergroundSurveyPolicy.allowDark(-1,32,true,false));
    }
    @Test void darkSurveyPreservesExitSafetyAndTorchReserve(){
        assertFalse(UndergroundSurveyPolicy.allowDark(0,5,true,false));
        assertFalse(UndergroundSurveyPolicy.allowDark(1,32,false,false));
        assertFalse(UndergroundSurveyPolicy.allowDark(0,32,true,true));
    }
    @Test void darkPassagesWinAtEqualDistanceButDoNotDisplaceNearbyOre(){
        assertTrue(UndergroundSurveyPolicy.score(3,false,false)>UndergroundSurveyPolicy.score(3,true,false));
        assertTrue(SpatialTargets.score(1,8,false,0)>SpatialTargets.score(1,8,true,0));
        assertTrue(SpatialTargets.score(2,8,true,1)>SpatialTargets.score(1,8,false,0)+80);
    }
    @Test void limitSupportWorkToSingleStepsAndPreserveReserve(){
        assertTrue(UndergroundSurveyPolicy.supportHeight(-1,17));
        assertTrue(UndergroundSurveyPolicy.supportHeight(0,17));
        assertFalse(UndergroundSurveyPolicy.supportHeight(-2,64));
        assertTrue(UndergroundSurveyPolicy.supportHeight(1,17));
        assertFalse(UndergroundSurveyPolicy.supportHeight(1,16));
        assertFalse(UndergroundSurveyPolicy.supportHeight(2,64));
        assertFalse(UndergroundSurveyPolicy.supportHeight(-1,16));
    }
    @Test void sightingsAreBoundedAndDuplicateRoutesDoNotReplaceTheFirstApproach(){
        var leads=new java.util.LinkedHashMap<Integer,String>();
        assertTrue(UndergroundSurveyPolicy.remember(leads,0,"west"));
        assertFalse(UndergroundSurveyPolicy.remember(leads,0,"north"));
        assertEquals("west",leads.get(0));
        for(int i=1;i<=UndergroundSurveyPolicy.LEAD_LIMIT;i++)UndergroundSurveyPolicy.remember(leads,i,"south");
        assertEquals(UndergroundSurveyPolicy.LEAD_LIMIT,leads.size());
        assertFalse(leads.containsKey(0));
        assertEquals("south",leads.get(1));
    }
    @Test void repeatedSearchCanReachLaterStandsWithoutUnboundedScans(){
        var stands=java.util.stream.IntStream.range(0,37).boxed().toList();
        var seen=new java.util.HashSet<Integer>();
        for(int offset:new int[]{0,16,32}){
            var batch=UndergroundSurveyPolicy.cacheBatch(stands,offset);
            assertEquals(16,batch.size());
            seen.addAll(batch);
        }
        assertEquals(37,seen.size());
        assertTrue(UndergroundSurveyPolicy.cacheBatch(List.of(),16).isEmpty());
        assertEquals(List.of(2,1),UndergroundSurveyPolicy.cacheBatch(List.of(1,2),33));
    }
    @Test void cacheSearchUsesThreeDimensionalRadius(){
        assertTrue(UndergroundSurveyPolicy.inCacheRange(-8,0,0));
        assertTrue(UndergroundSurveyPolicy.inCacheRange(3,-4,6));
        assertFalse(UndergroundSurveyPolicy.inCacheRange(8,1,0));
        assertFalse(UndergroundSurveyPolicy.inCacheRange(6,0,6));
        assertFalse(UndergroundSurveyPolicy.inCacheRange(Integer.MIN_VALUE,0,0));
    }
    @Test void widenOnlyOneObstructionOnCardinalSingleSteps(){
        assertTrue(UndergroundSurveyPolicy.throat(-1,1,0,true,false));
        assertTrue(UndergroundSurveyPolicy.throat(0,-1,1,false,true));
        assertFalse(UndergroundSurveyPolicy.throat(0,0,1,false,false));
        assertFalse(UndergroundSurveyPolicy.throat(1,0,0,true,true));
        assertFalse(UndergroundSurveyPolicy.throat(1,0,1,false,true));
        assertFalse(UndergroundSurveyPolicy.throat(1,-2,0,false,true));
    }
    @Test void repeatedMissesPrioritizeFartherDarkLeadUntilProgress(){
        int nearby=UndergroundSurveyPolicy.frontierScore(3,false,false,false);
        for(int misses:new int[]{0,2,3,100,0}){
            int dark=UndergroundSurveyPolicy.frontierScore(60,true,true,UndergroundSurveyPolicy.adapt(misses));
            assertEquals(misses>=3,dark>nearby);
        }
    }
    @Test void nearFrontierWinsOverLongKnownRoute(){
        assertTrue(UndergroundSurveyPolicy.score(2,false,false)>UndergroundSurveyPolicy.score(4,true,true));
    }
    @Test void preferStructureAtSimilarDistance(){
        assertTrue(UndergroundSurveyPolicy.score(3,true,true)>UndergroundSurveyPolicy.score(3,true,false));
    }
    @Test void keepsReturnPathWithoutDuplicates(){
        var path=new ArrayList<>(List.of("shaft","a","b","c"));
        assertTrue(UndergroundSurveyPolicy.extendExit(path,"a",4));
        assertEquals(List.of("shaft","a"),path);
        assertTrue(UndergroundSurveyPolicy.extendExit(path,"d",4));
        assertEquals(List.of("shaft","a","d"),path);
    }
    @Test void boundsExitPathButAllowsBacktrack(){
        var path=new ArrayList<>(List.of(1,2,3));
        assertFalse(UndergroundSurveyPolicy.extendExit(path,4,3));
        assertEquals(List.of(1,2,3),path);
        assertTrue(UndergroundSurveyPolicy.extendExit(path,2,3));
        assertEquals(List.of(1,2),path);
    }
    @Test void successfulGalleryClearsEarlierEmptyTrips(){
        var rest=new SurveyRest();
        assertFalse(rest.finished(false,true));
        assertFalse(rest.finished(false,true));
        assertFalse(rest.finished(true,false));
        assertFalse(rest.finished(false,true));
        assertFalse(rest.finished(false,true));
        assertTrue(rest.finished(false,true));
        assertTrue(rest.cooling(1000));
        rest.arrived(1000);
        assertFalse(rest.cooling(1000+SurveyRest.REST_MS));
    }
    @Test void rememberedOrePortalRotationTriesSmallerUnvisitedPortals(){
        var rotation=new VeinRoute.Rotation<String>();
        var values=java.util.Map.of("large",20,"small",2,"medium",8);
        var order=rotation.priority(values::get);
        var portals=values.keySet();
        assertEquals("large",portals.stream().min(order).orElseThrow());
        rotation.attempted("large");
        assertEquals("medium",portals.stream().min(order).orElseThrow());
        rotation.attempted("medium");
        assertEquals("small",portals.stream().min(order).orElseThrow());
        rotation.attempted("small");
        assertEquals("large",portals.stream().min(order).orElseThrow());
    }
}
