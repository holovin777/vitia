package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExpeditionTest {
    @Test void requestedOreBeatsDistanceAndEmptyRoutesPreferLessWalking() {
        int near = SupplyPolicy.passageCost(12, 10, 4, false);
        assertTrue(near < SupplyPolicy.passageCost(12, 10, 40, false));
        assertTrue(near < SupplyPolicy.passageCost(4, 10, 4, false));
        assertTrue(SupplyPolicy.passageCost(31, 0, 160, true) < near);
    }

    @Test void domainTravelWeightsRankOnlyEligiblePassagesAndKeepOreAhead() {
        assertTrue(SupplyPolicy.passageCost(10, 10, 30, true, 3, 3)
                < SupplyPolicy.passageCost(10, 10, 1, false, 1, 1));
        assertTrue(SupplyPolicy.passageCost(10, 10, 10, false, 1, 3)
                < SupplyPolicy.passageCost(15, 10, 1, false, 1, 3));
        assertTrue(SupplyPolicy.passageCost(10, 10, 10, false, 3, 1)
                > SupplyPolicy.passageCost(15, 10, 1, false, 3, 1));
    }

    @Test void branchCreditExcludesEarlierGainsAndIncidentalOre() {
        var run = new SupplyRun();
        run.start();
        run.oreCut(1);
        run.beginBranch();
        run.oreCut(0);
        assertEquals(3_600_000L, run.branchDelay(true));
        assertTrue(run.seekAnotherBranch());
        run.beginBranch();
        run.oreCut(1);
        assertEquals(600_000L, run.branchDelay(true));
        run.beginBranch();
        assertEquals(3_600_000L, run.branchDelay(true));
        assertFalse(run.seekAnotherBranch());
        assertTrue(run.describe(0).contains("Supply branches without requested items: 2"));
    }

    @Test void aMissReducesTheNextSurveyBudgetUntilRequestedDropsArrive() {
        var run = new SupplyRun();
        run.start();
        run.finish(0);
        run.start();
        assertTrue(run.tryBay(12, 0));
        assertTrue(run.tryBay(20, 3));
        assertFalse(run.tryBay(20, 4));
        run.branchDelay(true);
        assertFalse(run.seekAnotherBranch());
        run.finish(200_000);
        run.start();
        run.oreCut(1);
        run.finish(700_000);
        run.start();
        run.branchDelay(true);
        assertTrue(run.seekAnotherBranch());
        assertFalse(run.tryBay(12, 0));
    }

    @Test void shaftRestWaitsForAnUnproductiveFollowUpSurvey() {
        var run = new SupplyRun();
        run.start();
        assertFalse(run.exhaustedShaft(0));
        run.finish(1000);
        run.start();
        assertTrue(run.exhaustedShaft(0));
        assertFalse(run.exhaustedShaft(1));
        run.oreCut(0);
        assertFalse(run.exhaustedShaft(0));
    }

    @Test void interruptedInspectionDoesNotDepleteAPassage() {
        var run = new SupplyRun();
        run.start();
        run.finish(0);
        run.start();
        assertEquals(600_000L,run.branchDelay(false));
        assertTrue(run.seekAnotherBranch());
        assertTrue(run.describe(0).contains("Supply branches without requested items: 0"));
    }

    @Test void noDetourOnTheShaftAtThePathLimitOrWhileVulnerable() {
        assertTrue(SupplyPolicy.approachOre(16,14,30,1,160));
        assertFalse(SupplyPolicy.approachOre(16,14,30,0,160));
        assertFalse(SupplyPolicy.approachOre(16,14,30,160,160));
        assertFalse(SupplyPolicy.approachOre(15,14,30,1,160));
        assertFalse(SupplyPolicy.approachOre(16,13,30,1,160));
        assertFalse(SupplyPolicy.approachOre(16,14,29,1,160));
    }

    @Test void onlyOneReversibleOreApproachPerBranch() {
        var run = new SupplyRun();
        assertFalse(run.canApproach());
        run.start();
        assertTrue(run.canApproach());
        run.reachedSideStand();
        assertTrue(run.onSideStand());
        assertFalse(run.canApproach());
        run.backOnRoute();
        assertFalse(run.onSideStand());
        assertFalse(run.canApproach());
        run.beginBranch();
        assertTrue(run.canApproach());
        run.finish(0);
        assertFalse(run.canApproach());
        assertTrue(run.describe(0).contains("Supply ore approach steps: 1"));
    }

    @Test void travelRequiresBothPersonalAndSettlementReservesAfterSettlement() {
        assertFalse(SupplyPolicy.travelStock(true,45,5));
        assertFalse(SupplyPolicy.travelStock(true,65,9));
        assertFalse(SupplyPolicy.travelStock(true,29,120));
        assertTrue(SupplyPolicy.travelStock(true,55,20));
        assertTrue(SupplyPolicy.travelStock(true,65,10));
        assertTrue(SupplyPolicy.travelStock(false,12,0));
    }

    @Test void batchOnlyWhenFedHealthyAndMoreBreadIsNeeded() {
        assertTrue(SupplyPolicy.batchWheat(3,30,70,16,20));
        assertTrue(SupplyPolicy.batchWheat(8,30,70,16,20));
        assertFalse(SupplyPolicy.batchWheat(9,30,70,16,20));
        assertFalse(SupplyPolicy.batchWheat(3,24,70,16,20));
        assertFalse(SupplyPolicy.batchWheat(3,30,70,12,20));
        assertFalse(SupplyPolicy.batchWheat(3,30,70,16,13));
        assertFalse(SupplyPolicy.batchWheat(6,60,70,16,20));
    }

    @Test void forestCooldownIsBounded() {
        assertEquals(600,SupplyPolicy.forestCooldown(0));
        assertEquals(1200,SupplyPolicy.forestCooldown(1));
        assertEquals(4800,SupplyPolicy.forestCooldown(3));
        assertEquals(4800,SupplyPolicy.forestCooldown(100));
    }
}
