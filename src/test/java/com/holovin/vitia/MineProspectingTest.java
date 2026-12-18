package com.holovin.vitia;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static com.holovin.vitia.MineProspecting.Column.*;
import static org.junit.jupiter.api.Assertions.*;

class MineProspectingTest {
    @Test void stockCanTurnAMinimalLoadoutIntoAWorkingBridgeKit(){
        int carried=16,stored=355;
        assertTrue(MineProspecting.topUp(carried,stored,6,6));
        assertEquals(48,MineProspecting.PREFERRED);
        assertFalse(UndergroundSurveyPolicy.supportHeight(0,carried));
        int spent=0;
        for(int n=MineProspecting.PREFERRED;UndergroundSurveyPolicy.supportHeight(0,n);n--)spent++;
        assertEquals(32,spent);
        assertEquals(16,MineProspecting.PREFERRED-spent);
    }

    @Test void optionalTopUpDoesNotReplaceRequiredPackingOrUseTheLastLootSlot(){
        assertFalse(MineProspecting.topUp(15,355,6,6));
        assertFalse(MineProspecting.topUp(16,0,6,6));
        assertFalse(MineProspecting.topUp(16,355,5,6));
        assertFalse(MineProspecting.topUp(48,355,6,6));
        assertTrue(MineProspecting.topUp(47,1,6,6));
    }

    @Test void aLoadedLookoutSharesItsTimerWithUnloadedScouting(){
        var rest=new SurveyRest();
        long first=30_000;
        for(int i=0;i<20;i++)assertTrue(rest.scoutReady(first));
        assertFalse(rest.canDepart(false,false,first));
        assertTrue(rest.canDepart(false,true,first));
        assertFalse(rest.scoutReady(first+1));
        assertFalse(rest.canDepart(false,true,first+1));
        assertTrue(rest.canDepart(true,false,first+1));
        assertTrue(rest.scoutReady(first+SurveyRest.REST_MS));
    }

    @Test void noScoutingDuringExitOrSettlementBreak(){
        var rest=new SurveyRest();
        for(int i=0;i<3;i++)rest.finished(false,true);
        assertFalse(rest.scoutReady(60_000));
        rest.arrived(70_000);
        assertFalse(rest.canDepart(false,true,70_001));
        assertTrue(rest.canDepart(false,true,70_000+SurveyRest.REST_MS));
    }

    @Test void preferUsefulLitLookoutAndLeaveRoomForTheReturnRoute(){
        int fallback=MineProspecting.scoutScore(90,70,100,true,true);
        assertTrue(MineProspecting.scoutScore(30,130,2,true,true)>fallback);
        assertEquals(Integer.MIN_VALUE,MineProspecting.scoutScore(0,160,1,true,true));
        assertEquals(Integer.MIN_VALUE,MineProspecting.scoutScore(90,70,1,false,true));
        assertEquals(Integer.MIN_VALUE,MineProspecting.scoutScore(160,0,1,true,true));
    }

    @Test void loadedLookoutWithASafeFaceWinsOverAProtectedDeadEnd(){
        var candidates=new MineProspecting.Lookouts<String>();
        assertNull(candidates.choose(c->true,true));
        candidates.offer("dark",Integer.MIN_VALUE);
        candidates.offer("protected",110);
        candidates.offer("natural",82);
        candidates.offer("distant",55);
        assertEquals("natural",candidates.choose("natural"::equals,true));
        // Loss of the face does not disable a non-destructive resurvey.
        assertEquals("protected",candidates.choose(c->false,true));
    }

    @Test void detailedLookoutChecksAreBoundedAndRetainTheHighestScores(){
        var candidates=new MineProspecting.Lookouts<Integer>();
        for(int i=1;i<=1536;i++)candidates.offer(i,i);
        var checked=new ArrayList<Integer>();
        assertEquals(1536,candidates.choose(c->{checked.add(c);return false;},true).intValue());
        assertEquals(MineProspecting.HINT_LIMIT,checked.size());
        assertEquals(1536,checked.getFirst().intValue());
        assertEquals(1537-MineProspecting.HINT_LIMIT,checked.getLast().intValue());
    }

    @Test void wallWorkStopsBeforeTheOreAndNeverDigsTheFloorOrCeiling(){
        assertEquals(new MineProspecting.Lane(1,0,3),MineProspecting.vein(4,1,0,3));
        assertEquals(new MineProspecting.Lane(0,-1,2),MineProspecting.vein(0,0,-3,8));
        assertEquals(new MineProspecting.Lane(0,1,3),MineProspecting.vein(0,-1,3,8));
        assertEquals(new MineProspecting.Lane(-1,0,2),MineProspecting.vein(-2,2,0,8));
        assertNull(MineProspecting.vein(1,0,0,8));
        assertNull(MineProspecting.vein(0,-1,0,8));
        assertNull(MineProspecting.vein(0,2,0,8));
    }

    @Test void unreachableVeinsDoNotAuthorizeBlindCuts(){
        assertNull(MineProspecting.vein(2,0,2,9));
        assertNull(MineProspecting.vein(0,-2,2,9));
        assertNull(MineProspecting.vein(0,3,2,9));
        assertNull(MineProspecting.vein(5,0,0,5));
        assertNull(MineProspecting.vein(4,1,0,2));
        assertNull(MineProspecting.vein(Integer.MIN_VALUE,1,0,9));
    }

    @Test void fixedEndpointCannotTurnOrExceedTheExitBudget(){
        var lane=MineProspecting.vein(1,1,-3,10);
        assertEquals(new MineProspecting.Lane(0,-1,3),lane);
        assertEquals(new MineProspecting.Lane(0,-1,1),MineProspecting.remaining(0,0,-1,1));
        assertNull(MineProspecting.remaining(1,0,-1,4));
        assertNull(MineProspecting.remaining(0,1,-2,4));
        assertNull(MineProspecting.remaining(0,0,0,1));
        assertNull(MineProspecting.remaining(3,0,0,2));
        assertNull(MineProspecting.remaining(4,0,0,10));
    }

    @Test void entireOreLaneMustBeClearableEvenIfTheFirstCutIsSafe(){
        var lane=MineProspecting.vein(4,1,0,3);
        assertTrue(MineProspecting.clearable(lane,i->i==2?OPEN:ROCK));
        assertFalse(MineProspecting.clearable(lane,i->OPEN));
        for(int at=1;at<=3;at++){
            int blocked=at;
            var checked=new ArrayList<Integer>();
            assertFalse(MineProspecting.clearable(lane,i->{
                checked.add(i);return i==blocked?BLOCKED:ROCK;
            }));
            assertEquals(blocked,checked.size());
        }
    }

    @Test void aSampleStopsBeforeAnOpeningAndNeverCrossesAnUnsafeColumn(){
        var checked=new ArrayList<Integer>();
        assertEquals(1,MineProspecting.sampleLength(12,i->{
            checked.add(i);return i==2?OPEN:ROCK;
        }));
        assertEquals(List.of(1,2),checked);
        assertEquals(0,MineProspecting.sampleLength(12,i->BLOCKED));
        assertEquals(2,MineProspecting.sampleLength(12,i->i==3?BLOCKED:ROCK));
        assertEquals(3,MineProspecting.sampleLength(160,i->ROCK));
        assertEquals(1,MineProspecting.sampleLength(1,i->ROCK));
        assertEquals(0,MineProspecting.sampleLength(0,i->fail("no exit space")));
    }

    @Test void strictLookoutsNeedARealFaceButOccasionalScoutingRemainsPossible(){
        var rest=new SurveyRest();
        var lookouts=new MineProspecting.Lookouts<String>();
        assertTrue(lookouts.isEmpty());
        lookouts.offer("blocked",100);
        lookouts.offer("rock",90);
        long now=1_000;
        assertTrue(rest.allowBlindLookout(true,now));
        rest.lookoutArrived(now);
        assertTrue(rest.allowBlindLookout(false,now));
        assertFalse(rest.allowBlindLookout(true,now+SurveyRest.REST_MS));
        assertNull(lookouts.choose(c->false,rest.allowBlindLookout(true,now+1)));
        assertEquals("rock",lookouts.choose("rock"::equals,false));
        assertEquals("blocked",lookouts.choose(c->false,rest.allowBlindLookout(true,now+SpatialTargets.RETRY_MS)));
    }

    @Test void failedLookoutBatchLeavesRoomForADifferentStand(){
        var failed=new SpatialTargets<Integer>();
        for(int batch=0;batch<2;batch++){
            var choices=new MineProspecting.Lookouts<Integer>();
            for(int i=1;i<=9;i++)if(failed.ready(i,1000))choices.offer(i,100-i);
            Integer result=choices.choose(i->{
                if(i==9)return true;
                failed.defer(i,1000);return false;
            },false);
            if(batch==0)assertNull(result);else assertEquals(9,result.intValue());
        }
        assertTrue(failed.ready(1,1000+SpatialTargets.RETRY_MS));
    }
}
