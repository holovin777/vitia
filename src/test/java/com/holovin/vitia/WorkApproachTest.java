package com.holovin.vitia;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkApproachTest {
    @Test void alternatingCellsDoNotRenewApproach(){
        var a=new WorkApproach();
        assertTrue(a.allowed("compost",9,0));
        assertTrue(a.allowed("compost",4,1000));
        assertTrue(a.allowed("compost",9,4000));
        assertTrue(a.allowed("compost",4,8000));
        assertFalse(a.allowed("compost",9,9000));
    }
    @Test void absoluteDeadlineAndNewStand(){
        var a=new WorkApproach();
        for(int i=0;i<30;i++)assertTrue(a.allowed("first",100-i,i*1000L));
        assertFalse(a.allowed("first",70,30000));
        a.reset();assertTrue(a.allowed("second",10,30001));
    }
    @Test void threeEmptySurveysRequireRestAfterActualReturn(){
        var r=new SurveyRest();
        assertFalse(r.finished(false,true));
        assertFalse(r.finished(false,false));
        assertFalse(r.finished(false,true));
        assertTrue(r.finished(false,true));
        assertTrue(r.cooling(100000));
        r.arrived(200000);
        assertTrue(r.cooling(499999));
        assertFalse(r.cooling(500000));
        assertEquals(1,r.breaks());
    }
    @Test void productiveSurveyResetsEmptyStreak(){
        var r=new SurveyRest();
        assertFalse(r.finished(false,true));
        assertFalse(r.finished(false,true));
        assertFalse(r.finished(true,true));
        assertFalse(r.finished(false,true));
    }
}
