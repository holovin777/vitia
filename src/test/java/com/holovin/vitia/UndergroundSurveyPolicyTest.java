package com.holovin.vitia;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UndergroundSurveyPolicyTest {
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
}
