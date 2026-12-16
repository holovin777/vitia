package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import org.bukkit.util.BoundingBox;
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
    @Test void cooldownPreservesVisitedCellsAndSupports(){
        BurialRecovery<String> r=new BurialRecovery<>();r.start("low");r.arrived("high");r.support("step");
        for(int i=0;i<3;i++)r.failedSurvey();
        r.retry();assertTrue(r.cooling());assertFalse(r.unvisited("low"));assertFalse(r.unvisited("high"));
        assertTrue(r.isSupport("step"));assertFalse(r.exhausted());r.resume();assertFalse(r.cooling());
        assertFalse(r.failedSurvey());
    }
    @Test void speculativeDescentIsRejectedButVerifiedEscapeAndDangerAreAllowed(){
        assertFalse(BurialRecovery.allowsStep(61,60,false,false));
        assertTrue(BurialRecovery.allowsStep(61,61,false,false));
        assertTrue(BurialRecovery.allowsStep(61,62,false,false));
        assertTrue(BurialRecovery.allowsStep(61,60,true,false));
        assertTrue(BurialRecovery.allowsStep(61,60,false,true));
    }
    @Test void lowGroundNeedsHeightNotHorizontalMovement(){
        assertFalse(BurialRecovery.reached(59,63,12,true));
        assertTrue(BurialRecovery.reached(63,63,0,true));
        assertTrue(BurialRecovery.reached(59,63,8,false));
    }
    @Test void handExcavationIsLimitedToOrdinaryStone(){
        assertTrue(BurialRecovery.handBreakableStone("STONE"));
        assertTrue(BurialRecovery.handBreakableStone("SANDSTONE"));
        assertFalse(BurialRecovery.handBreakableStone("IRON_ORE"));
        assertFalse(BurialRecovery.handBreakableStone("DIAMOND_ORE"));
        assertFalse(BurialRecovery.handBreakableStone("BEDROCK"));
        assertFalse(BurialRecovery.handBreakableStone("CHEST"));
        assertTrue(BurialRecovery.HAND_STONE_WORK>=150);
    }
    @Test void completedWorkHasFiniteBudgetEvenWithNoFailedSurveys(){
        BurialRecovery<Integer> r=new BurialRecovery<>();r.start(0);
        for(int i=1;i<BurialRecovery.MAX_ACTIONS;i++){r.arrived(i);assertFalse(r.exhausted());}
        r.progress();assertTrue(r.exhausted());r.reset();assertFalse(r.exhausted());
    }
    @Test void pillarRiseNeedsActualLateralLandingAndReserve(){
        assertFalse(BurialRecovery.allowPillar(0,37,false));
        assertTrue(BurialRecovery.allowPillar(0,37,true));
        assertFalse(BurialRecovery.allowPillar(3,37,true));
        assertFalse(BurialRecovery.allowPillar(1,4,true));
        assertTrue(BurialRecovery.allowPillar(2,5,true));
    }
    @Test void isolatedLegacyColumnIsNotAnOrdinaryStructure(){
        assertTrue(BurialRecovery.legacyPillar(true,3,39,false));
        assertFalse(BurialRecovery.legacyPillar(false,3,39,false));
        assertFalse(BurialRecovery.legacyPillar(true,2,39,false));
        assertFalse(BurialRecovery.legacyPillar(true,3,3,false));
        assertFalse(BurialRecovery.legacyPillar(true,3,39,true));
    }
    @Test void descentCannotRemoveTheLastSupportOrProtectedBlock(){
        assertTrue(BurialRecovery.safePillarDescent(true,true,false,true,true,false));
        assertFalse(BurialRecovery.safePillarDescent(true,true,false,false,true,false));
        assertFalse(BurialRecovery.safePillarDescent(true,true,true,true,true,false));
        assertFalse(BurialRecovery.safePillarDescent(false,true,false,true,true,false));
        assertFalse(BurialRecovery.safePillarDescent(true,false,false,true,true,false));
        assertFalse(BurialRecovery.safePillarDescent(true,true,false,true,false,false));
        assertFalse(BurialRecovery.safePillarDescent(true,true,false,true,true,true));
    }
    @Test void stalledLandingMayOnlyCorrectOneClearSupportedBlock(){
        assertTrue(BurialRecovery.adjacentPillarLanding(1,true,true,true,false));
        assertTrue(BurialRecovery.adjacentPillarLanding(.4,true,true,true,false));
        assertFalse(BurialRecovery.adjacentPillarLanding(2,true,true,true,false));
        assertFalse(BurialRecovery.adjacentPillarLanding(-.1,true,true,true,false));
        assertFalse(BurialRecovery.adjacentPillarLanding(1,false,true,true,false));
        assertFalse(BurialRecovery.adjacentPillarLanding(1,true,false,true,false));
        assertFalse(BurialRecovery.adjacentPillarLanding(1,true,true,false,false));
        assertFalse(BurialRecovery.adjacentPillarLanding(1,true,true,true,true));
        assertFalse(BurialRecovery.adjacentPillarLanding(Double.NaN,true,true,true,false));
        assertFalse(BurialRecovery.pillarLandingTimedOut(1999));
        assertTrue(BurialRecovery.pillarLandingTimedOut(2000));
    }
    @Test void diagonalLandingKeepsTheWholeFootprintOnTheBlock(){
        double x=BurialRecovery.edgeCoordinate(-.4,-2,.30);
        double z=BurialRecovery.edgeCoordinate(.4,1,.30);
        assertTrue(x+.30 < -1 && z-.30 > 1);
        assertTrue(BurialRecovery.edgeLanding(x+.4,z-.4,0));
        assertEquals(.5,BurialRecovery.edgeCoordinate(.5,0,.3));
    }
    @Test void diagonalIgnoresUnusedCornerButKeepsContinuousCollisionChecks(){
        var corner=new BoundingBox(0,1,1,1,3,2);
        var middle=new BoundingBox(1.05,1,.75,1.1,2,.8);
        for(boolean reverse:new boolean[]{false,true}){
            double a=reverse ? 1.7 : 1.05,b=reverse ? 1.05 : .2;
            var boxes=BurialRecovery.edgeSweep(a,1,b,reverse ? 1.05 : 1.7,1,reverse ? .2 : 1.05,.3,1.8);
            assertTrue(boxes.stream().noneMatch(corner::overlaps));
            assertTrue(boxes.stream().anyMatch(middle::overlaps));
            for(int i=1;i<boxes.size();i++)assertTrue(boxes.get(i-1).overlaps(boxes.get(i)));
        }
    }
    @Test void descendingClearsLipButChecksLandingAndHeadroom(){
        var boxes=BurialRecovery.edgeSweep(1.1,2,.5,1.5,1,.5,.3,1.8);
        var lip=new BoundingBox(0,1,0,1,2,1);
        assertEquals(2,boxes.size());
        assertTrue(boxes.stream().noneMatch(lip::overlaps));
        assertTrue(boxes.getLast().overlaps(new BoundingBox(1,1,0,2,2,1)));
        assertTrue(boxes.getFirst().overlaps(new BoundingBox(1,3,0,2,4,1)));
    }
    @Test void upwardStepChecksCeilingBeforeMovingOverObstacle(){
        var boxes=BurialRecovery.edgeSweep(.5,1,.5,1.5,2,.5,.3,1.8);
        assertTrue(boxes.getFirst().overlaps(new BoundingBox(0,3,0,1,4,1)));
        assertTrue(boxes.stream().noneMatch(new BoundingBox(1,1,0,2,2,1)::overlaps));
        assertTrue(boxes.getLast().overlaps(new BoundingBox(1,2,0,2,3,1)));
    }
    @Test void partialHeightAndSingleStepAreBounded(){
        assertTrue(BurialRecovery.edgeStep(.6,0,.5));
        assertTrue(BurialRecovery.edgeStep(.6,.4,1));
        assertFalse(BurialRecovery.edgeStep(.6,0,1.25));
        assertFalse(BurialRecovery.edgeStep(.6,0,-1.25));
        assertFalse(BurialRecovery.edgeStep(1.5,0,0));
        assertFalse(BurialRecovery.edgeStep(0,0,Double.NaN));
        assertEquals(1,BurialRecovery.edgeSweep(.5,1,.5,1.5,1,.5,.3,1.8).size());
    }
    @Test void edgeRecoveryStaysWithinOneCellAndNeverClimbs(){
        assertTrue(BurialRecovery.edgeLanding(1,-1,0));
        assertTrue(BurialRecovery.edgeLanding(.4,0,1));
        assertFalse(BurialRecovery.edgeLanding(1.5,0,0));
        assertFalse(BurialRecovery.edgeLanding(0,0,1.5));
        assertFalse(BurialRecovery.edgeLanding(0,1,-1));
        assertFalse(BurialRecovery.edgeLanding(Double.NaN,0,0));
    }
}
