package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BurialRecoveryTest {
    @Test void onlyAirOrOrdinaryFloorTorchIsReplaceable(){
        assertTrue(BurialRecovery.replaceableFeet(true,false));
        assertTrue(BurialRecovery.replaceableFeet(false,true));
        assertFalse(BurialRecovery.replaceableFeet(false,false));
    }
    @Test void stalledRescueYieldsAndProgressResetsFailures(){
        BurialRecovery<String> r=new BurialRecovery<>();r.start("origin");
        assertFalse(r.failedSurvey());assertFalse(r.failedSurvey());
        r.arrived("step");
        assertFalse(r.failedSurvey());assertFalse(r.failedSurvey());assertTrue(r.failedSurvey());
        assertEquals(15_000L,BurialRecovery.RETRY_MS);
    }
    @Test void speculativeStepsDoNotRepeatAndSupportsAreProtected(){
        BurialRecovery<String> r=new BurialRecovery<>();r.start("origin");
        assertFalse(r.unvisited("origin"));assertTrue(r.unvisited("step"));
        r.support("origin");r.arrived("step");
        assertTrue(r.isSupport("origin"));assertFalse(r.unvisited("step"));
        r.start("new");assertFalse(r.isSupport("origin"));assertTrue(r.unvisited("step"));
    }
    @Test void completedWorkHasFiniteBudgetEvenWithNoFailedSurveys(){
        BurialRecovery<Integer> r=new BurialRecovery<>();r.start(0);
        for(int i=1;i<BurialRecovery.MAX_ACTIONS;i++){r.arrived(i);assertFalse(r.exhausted());}
        r.progress();assertTrue(r.exhausted());r.reset();assertFalse(r.exhausted());
    }
}
