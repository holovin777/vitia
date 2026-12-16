package com.holovin.vitia;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UndergroundSurveyPolicyTest {
    @Test void darkPassagesWinAtEqualDistanceButDoNotDisplaceNearbyOre(){
        assertTrue(UndergroundSurveyPolicy.score(3,false,false)>UndergroundSurveyPolicy.score(3,true,false));
        assertTrue(SpatialTargets.score(1,8,false,0)>SpatialTargets.score(1,8,true,0));
        assertTrue(SpatialTargets.score(2,8,true,1)>SpatialTargets.score(1,8,false,0)+80);
    }
    @Test void limitSupportWorkToSingleStepsAndPreserveReserve(){
        assertTrue(UndergroundSurveyPolicy.supportHeight(-1,17));
        assertTrue(UndergroundSurveyPolicy.supportHeight(0,17));
        assertFalse(UndergroundSurveyPolicy.supportHeight(-2,64));
        assertFalse(UndergroundSurveyPolicy.supportHeight(1,64));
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
    @Test void wallLightingCoversHeadroomAndNearbySlotsOnly(){
        assertTrue(UndergroundSurveyPolicy.lightReach(0,1,0));
        assertTrue(UndergroundSurveyPolicy.lightReach(1,-1,0));
        assertTrue(UndergroundSurveyPolicy.lightReach(-2,0,0));
        assertFalse(UndergroundSurveyPolicy.lightReach(1,1,1));
        assertFalse(UndergroundSurveyPolicy.lightReach(0,2,0));
    }
}
