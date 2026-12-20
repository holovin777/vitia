package com.holovin.vitia;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SupplyPolicyTest {
    @Test void unsuccessfulCompostProbeCannotHoldTheNextTick(){
        assertFalse(SupplyPolicy.holdCompostCooldown(false,true,33));
        assertTrue(SupplyPolicy.holdCompostCooldown(true,true,33));
        assertFalse(SupplyPolicy.holdCompostCooldown(true,false,33));
        assertFalse(SupplyPolicy.holdCompostCooldown(true,true,24));
    }

    @Test void gallerySearchIncludesTheWholeVerifiedStair(){
        int[] steps=SupplyPolicy.gallerySearchSteps(71);
        assertEquals(60,steps.length);
        assertEquals(71,steps[0]);
        assertEquals(12,steps[steps.length-1]);
        assertEquals(0,SupplyPolicy.gallerySearchSteps(11).length);
        assertEquals(200,SupplyPolicy.gallerySearchSteps(200)[0]);
    }
    @Test void timberDoesNotRepeatAnUnproductiveStandWithinACommitment(){
        assertFalse(SupplyPolicy.retryTimberStand(true,4));
        assertFalse(SupplyPolicy.retryTimberStand(false,.1));
        assertTrue(SupplyPolicy.retryTimberStand(false,4));
    }
    @Test void failedTimberTripsRetainUsefulTravelTime() {
        assertEquals(90000L,SupplyPolicy.forestHarvestWindow(0));
        assertEquals(60000L,SupplyPolicy.forestHarvestWindow(1));
        assertEquals(60000L,SupplyPolicy.forestHarvestWindow(3));
        assertTrue(SupplyPolicy.forestCooldown(3)>SupplyPolicy.forestCooldown(0));
    }

    @Test void torchIngredientsGetTemporaryPackingHeadroom() {
        assertEquals(7,SupplyPolicy.packingFreeSlots(6,11,16,0,false));
        assertEquals(6,SupplyPolicy.packingFreeSlots(6,11,16,0,true));
        assertEquals(6,SupplyPolicy.packingFreeSlots(6,11,16,1,false));
        assertEquals(6,SupplyPolicy.packingFreeSlots(6,16,16,0,false));
    }

    @Test void daylightMineLinksSurviveTheNextTickButNotCurfew() {
        assertTrue(SupplyPolicy.continueTerrainLink(false,false,false,true));
        assertFalse(SupplyPolicy.continueTerrainLink(true,false,false,true));
        assertTrue(SupplyPolicy.continueTerrainLink(false,false,true,false));
        assertFalse(SupplyPolicy.continueTerrainLink(false,false,false,false));
        assertTrue(SupplyPolicy.continueTerrainLink(true,true,false,false));
    }

    @Test void directedAccessRequiresMeaningfulProgress() {
        assertTrue(SupplyPolicy.accessImproves(15,13));
        assertFalse(SupplyPolicy.accessImproves(15,14));
        assertFalse(SupplyPolicy.accessImproves(15,16));
        assertFalse(SupplyPolicy.stopForestForWeather(false));
        assertTrue(SupplyPolicy.stopForestForWeather(true));
    }

    @Test void caveReturnHandoffRequiresPhysicalVerifiedExit() {
        assertTrue(SupplyPolicy.caveExitHandoff(true,true,0,65,true));
        assertTrue(SupplyPolicy.caveExitHandoff(true,false,64,65,true));
        assertTrue(SupplyPolicy.caveExitHandoff(true,false,65,65,true));
        assertFalse(SupplyPolicy.caveExitHandoff(true,false,66,65,true));
        assertFalse(SupplyPolicy.caveExitHandoff(true,false,0,65,true));
        assertFalse(SupplyPolicy.caveExitHandoff(false,false,65,65,true));
        assertFalse(SupplyPolicy.caveExitHandoff(true,true,0,65,false));
    }
    @Test void blockedReturnRetriesAreBoundedAndBackOff() {
        assertEquals(3000L,SupplyPolicy.caveRetryDelay(1));
        assertEquals(6000L,SupplyPolicy.caveRetryDelay(2));
        assertEquals(12000L,SupplyPolicy.caveRetryDelay(3));
        assertEquals(30000L,SupplyPolicy.caveRetryDelay(100));
    }
    @Test void emptySurveyShiftWaitsLongerAndShorterRouteDoesNotReplaceOld() {
        assertEquals(600000L,SupplyPolicy.surveyRetry(false));
        assertEquals(120000L,SupplyPolicy.surveyRetry(true));
        assertFalse(SupplyPolicy.keepSurveyRoute(80,-17,30,-10));
        assertTrue(SupplyPolicy.keepSurveyRoute(80,-17,30,-20));
        assertTrue(SupplyPolicy.keepSurveyRoute(80,-17,81,-17));
        assertFalse(SupplyPolicy.keepSurveyRoute(140,-54,160,-10));
        assertTrue(SupplyPolicy.keepSurveyRoute(160,-10,140,-54));
        assertFalse(SupplyPolicy.keepSurveyRoute(160,-54,100,-54));
        assertTrue(SupplyPolicy.keepSurveyRoute(0,Integer.MAX_VALUE,2,-5));
        assertTrue(SupplyPolicy.shortTimberKit(96,2,3));
        assertFalse(SupplyPolicy.shortTimberKit(95,2,3));
    }
    @Test void longForestTripRequiresRealEmergencyKit() {
        assertTrue(SupplyPolicy.forestKit(32,true,2,3));
        assertFalse(SupplyPolicy.forestKit(31,true,2,3));
        assertFalse(SupplyPolicy.forestKit(100,false,2,3));
        assertFalse(SupplyPolicy.forestKit(100,true,1,3));
        assertFalse(SupplyPolicy.forestKit(100,true,2,2));
    }
    @Test void bambooFuelRequiresFourRealItems() {
        assertEquals(4,SupplyPolicy.furnaceFuelUnits("BAMBOO"));
        assertEquals(1,SupplyPolicy.furnaceFuelUnits("JUNGLE_PLANKS"));
        assertEquals(1,SupplyPolicy.furnaceFuelUnits("COAL"));
    }
    @Test void shortSupplyFrontierPreservesReturnReserve() {
        assertTrue(SupplyPolicy.supplyFrontierAllowed(11,17,20,68,0));
        assertFalse(SupplyPolicy.supplyFrontierAllowed(5,17,20,68,0));
        assertFalse(SupplyPolicy.supplyFrontierAllowed(11,13,20,68,0));
        assertFalse(SupplyPolicy.supplyFrontierAllowed(11,17,20,39,0));
        assertFalse(SupplyPolicy.supplyFrontierAllowed(11,17,20,68,12));
    }
    @Test void verifiedReturnOnlyAllowsAdjacentReversibleSteps() {
        assertTrue(SupplyPolicy.adjacentReturnStep(-1,1,0));
        assertTrue(SupplyPolicy.adjacentReturnStep(0,-1,1));
        assertFalse(SupplyPolicy.adjacentReturnStep(1,2,0));
        assertFalse(SupplyPolicy.adjacentReturnStep(1,0,1));
        assertFalse(SupplyPolicy.adjacentReturnStep(0,1,0));
    }
    @Test void entranceApproachAllowsOrdinaryStoneButPreservesStructuresAndUnstableBlocks() {
        assertTrue(SupplyPolicy.approachStone("COBBLED_DEEPSLATE"));
        assertTrue(SupplyPolicy.approachCutMaterial("DIRT"));
        assertFalse(SupplyPolicy.approachCutMaterial("FARMLAND"));
        assertFalse(SupplyPolicy.approachCutMaterial("CHEST"));
        assertFalse(SupplyPolicy.approachCutMaterial("SAND"));
        assertFalse(SupplyPolicy.approachCutMaterial("WATER"));
    }
    @Test void expeditionBudgetNeverMeansSurveyComplete() {
        assertTrue(SupplyPolicy.surveyCompleted(true,false,false));
        assertFalse(SupplyPolicy.surveyCompleted(true,true,false));
        assertFalse(SupplyPolicy.surveyCompleted(true,false,true));
        assertFalse(SupplyPolicy.surveyCompleted(false,false,false));
    }

    @Test void reopeningNeverCutsUnverifiedOldStoneOrStructures() {
        assertTrue(SupplyPolicy.reopeningMaterial("DIRT",true));
        assertFalse(SupplyPolicy.reopeningMaterial("STONE",true));
        assertTrue(SupplyPolicy.reopeningMaterial("COBBLESTONE",false));
        assertFalse(SupplyPolicy.reopeningMaterial("CHEST",false));
        assertFalse(SupplyPolicy.reopeningMaterial("SAND",false));
        assertFalse(SupplyPolicy.reopeningMaterial("WATER",true));
    }

    @Test void storageExpansionStartsBeforeAllSlotsAreUsed() {
        assertFalse(SupplyPolicy.storagePressure(69,108));
        assertTrue(SupplyPolicy.storagePressure(87,108));
        assertTrue(SupplyPolicy.storagePressure(96,108));
        assertTrue(SupplyPolicy.storagePressure(70,81));
        assertFalse(SupplyPolicy.storagePressure(87,162));
        assertFalse(SupplyPolicy.storagePressure(0,0));
    }

    @Test void onlyMissingBucketIron() {
        assertEquals(3, SupplyPolicy.ironGoal(0,0,false));
        assertEquals(2, SupplyPolicy.ironGoal(1,1,false));
        assertEquals(1, SupplyPolicy.ironGoal(1,2,false));
        assertEquals(0, SupplyPolicy.ironGoal(0,0,true));
        assertEquals(0, SupplyPolicy.ironGoal(0,3,false));
    }

    @Test void timberForBoardsOrCharcoal() {
        assertTrue(SupplyPolicy.needsLogs(0,16,5,12,0));
        assertFalse(SupplyPolicy.needsLogs(0,16,5,12,1));
        assertFalse(SupplyPolicy.needsLogs(2,0,0,12,0));
        assertTrue(SupplyPolicy.needsLogs(0,4,12,12,1));
    }

    @Test void movedScansAreStillRateLimited() {
        assertFalse(SupplyPolicy.retryScan(5999,31000,1000,100));
        assertFalse(SupplyPolicy.retryScan(6000,31000,1000,63));
        assertTrue(SupplyPolicy.retryScan(6000,31000,1000,64));
        assertTrue(SupplyPolicy.retryScan(31000,31000,1000,0));
    }

    @Test void fuelCoversOnlyMissingFourTorchBatches() {
        assertEquals(3, SupplyPolicy.fuelGoal(6,16,0));
        assertEquals(1, SupplyPolicy.fuelGoal(6,16,2));
        assertEquals(4, SupplyPolicy.fuelGoal(0,16,0));
        assertEquals(0, SupplyPolicy.fuelGoal(15,16,1));
        assertEquals(0, SupplyPolicy.fuelGoal(20,16,1));
    }

    @Test void homeKeepsEmergencyBread() {
        assertEquals(1, SupplyPolicy.breadToPack(23,true,60,65));
        assertEquals(0, SupplyPolicy.breadToPack(2,true,40,65));
        assertEquals(2, SupplyPolicy.breadToPack(2,false,40,65));
        assertEquals(0, SupplyPolicy.breadToPack(12,true,70,65));
    }

    @Test void exitReserveScalesWithRouteAndPreservesStarterException() {
        assertFalse(SupplyPolicy.lowReserve(17,40,25,false,true));
        assertTrue(SupplyPolicy.lowReserve(17,40,25.1,false,true));
        assertTrue(SupplyPolicy.lowReserve(17,24,1,false,true));
        assertFalse(SupplyPolicy.lowReserve(18,5,3,true,false));
        assertTrue(SupplyPolicy.lowReserve(10,4,1,true,false));
    }

    @Test void onlyRealInventoryGainsWithinTheDeficitCount() {
        assertEquals(0, SupplyPolicy.gain(1,1,2));
        assertEquals(0, SupplyPolicy.gain(1,0,2));
        assertEquals(1, SupplyPolicy.gain(1,4,2));
        assertEquals(0, SupplyPolicy.gain(3,4,2));
    }

    @Test void secondaryProspectingRequiresAnEarlierMissAndStopsAtTheBudgetOrYield() {
        var run = new SupplyRun();
        run.start();
        assertFalse(run.tryBay(16,0));
        run.finish(1000);
        run.start();
        assertFalse(run.tryBay(8,0));
        assertFalse(run.tryBay(17,0));
        assertTrue(run.tryBay(24,3));
        assertFalse(run.tryBay(24,4));
        run.oreCut(1);
        assertFalse(run.tryBay(24,1));
    }

    @Test void emptyExitIsAccountedOnceEvenWhenRetreatRepeats() {
        var run = new SupplyRun();
        run.start();
        run.finish(1000);
        run.finish(9000);
        assertFalse(run.active());
        assertEquals(1, run.empty());
        assertEquals(172000, run.remaining(9000));
        assertEquals(0, run.remaining(181000));
    }

    @Test void unrelatedOreStillBacksOffAndRequestedDropsResetTheStreak() {
        var run = new SupplyRun();
        long now = 1;
        for (long delay : new long[]{180000,360000,600000,600000}) {
            run.start();
            run.oreCut(0);
            run.finish(now);
            assertEquals(delay, run.remaining(now));
            now += delay;
        }
        run.start();
        assertEquals(0, run.cuts());
        run.oreCut(1);
        run.finish(now);
        assertEquals(60000, run.remaining(now));
        assertEquals(0, run.empty());
        assertEquals(5, run.sessionCuts());
        assertEquals(1, run.cuts());
    }
    @Test void knownAccessRepairHonorsVerifiedPrefixAndCooldown(){
        assertTrue(SupplyPolicy.restoreKnownAccess(65,67,1000,0));
        assertFalse(SupplyPolicy.restoreKnownAccess(65,67,1000,2000));
        assertFalse(SupplyPolicy.restoreKnownAccess(67,67,1000,0));
        assertFalse(SupplyPolicy.restoreKnownAccess(65,-1,1000,0));
    }
    @Test void shortRepairRequiresLitKnownPrefixAndNearbyTarget(){
        assertTrue(SupplyPolicy.repairLightKit(13,65,67,66,10,true));
        assertFalse(SupplyPolicy.repairLightKit(11,65,67,66,10,true));
        assertFalse(SupplyPolicy.repairLightKit(13,65,67,65,10,true));
        assertFalse(SupplyPolicy.repairLightKit(13,65,67,66,7,true));
        assertFalse(SupplyPolicy.repairLightKit(13,65,74,66,10,true));
        assertFalse(SupplyPolicy.repairLightKit(13,65,67,66,10,false));
        assertFalse(SupplyPolicy.repairLightKit(13,65,65,66,10,true));
        assertEquals(2,SupplyPolicy.furnaceFuelUnits("STICK"));
        assertEquals(4,SupplyPolicy.furnaceFuelUnits("BAMBOO"));
    }
    @Test void productiveGalleryEarnsOnlyTwoFollowupsWithoutSkippingSafety(){
        assertEquals(2,SupplyPolicy.galleryFollowupCredits(0,false,true));
        assertTrue(SupplyPolicy.galleryNeedsReload(2,true,false,false,20,18));
        assertTrue(SupplyPolicy.galleryNeedsReload(2,true,false,true,17,18));
        assertFalse(SupplyPolicy.galleryNeedsReload(2,true,false,true,20,18));
        assertFalse(SupplyPolicy.galleryNeedsReload(0,true,false,false,20,18));
        assertFalse(SupplyPolicy.galleryNeedsReload(2,false,false,false,20,18));
        assertFalse(SupplyPolicy.galleryNeedsReload(2,true,true,false,20,18));
        assertEquals(1,SupplyPolicy.galleryFollowupCredits(1,true,true));
        assertEquals(0,SupplyPolicy.galleryFollowupCredits(0,true,true));
        assertEquals(0,SupplyPolicy.galleryFollowupCredits(1,true,false));
        assertTrue(SupplyPolicy.galleryWorkDue(0,1,1000,1000));
        assertFalse(SupplyPolicy.galleryWorkDue(0,0,1000,1000));
        assertFalse(SupplyPolicy.galleryWorkDue(0,1,999,1000));
        assertTrue(SupplyPolicy.galleryWorkReady(0,1,true,18,16));
        assertFalse(SupplyPolicy.galleryWorkReady(0,1,false,20,20));
        assertFalse(SupplyPolicy.galleryWorkReady(0,1,true,17,20));
        assertFalse(SupplyPolicy.galleryWorkReady(0,1,true,20,15));
    }
    @Test void matureGalleriesCanExtendButNeverExceedTheirTotalBudget(){
        assertFalse(SupplyPolicy.galleryExtensionAllowed(0,32));
        assertTrue(SupplyPolicy.galleryExtensionAllowed(6,32));
        assertTrue(SupplyPolicy.galleryExtensionAllowed(31,32));
        assertFalse(SupplyPolicy.galleryExtensionAllowed(32,32));
        assertEquals(12,SupplyPolicy.galleryExtensionLimit(6,6,32));
        assertEquals(32,SupplyPolicy.galleryExtensionLimit(29,6,32));
    }
    @Test void boundedGalleryCanTurnWithoutCuttingBackIntoItsExit(){
        int[][] directions=SupplyPolicy.galleryDirections(1,0);
        assertArrayEquals(new int[]{1,0},directions[0]);
        assertArrayEquals(new int[]{0,1},directions[1]);
        assertArrayEquals(new int[]{0,-1},directions[2]);
        assertEquals(0,SupplyPolicy.galleryDirections(0,0).length);
    }
    @Test void shortDryLandingsDoNotResetTheSurfaceShoreWatch(){
        assertFalse(SupplyPolicy.shoreWatchExpired(false,1000));
        assertFalse(SupplyPolicy.shoreWatchExpired(false,29999));
        assertFalse(SupplyPolicy.shoreWatchExpired(true,60000));
        assertTrue(SupplyPolicy.shoreWatchExpired(false,30000));
        assertTrue(SupplyPolicy.shoreReturnStalled(25000,12,2));
    }
    @Test void shoreLoopDetectionRequiresRepeatedExitsAndNoProgress(){
        assertTrue(SupplyPolicy.shoreReturnStalled(20000,8,1));
        assertFalse(SupplyPolicy.shoreReturnStalled(19999,8,1));
        assertFalse(SupplyPolicy.shoreReturnStalled(20000,7,1));
        assertFalse(SupplyPolicy.shoreReturnStalled(20000,20,8));
    }
    @Test void alternateShoreRequiresConnectedDryGroundAndPenalizesRepeatedVisits(){
        assertTrue(SupplyPolicy.shoreEscapeDestination(4,8,0));
        assertFalse(SupplyPolicy.shoreEscapeDestination(1,8,0));
        assertFalse(SupplyPolicy.shoreEscapeDestination(4,7,0));
        assertFalse(SupplyPolicy.shoreEscapeDestination(4,8,3));
        assertTrue(SupplyPolicy.shoreEscapeCost(true,false,0)<SupplyPolicy.shoreEscapeCost(false,true,0));
        assertTrue(SupplyPolicy.shoreEscapeCost(true,false,3)>SupplyPolicy.shoreEscapeCost(true,false,0));
    }
    @Test void renewableEconomyKeepsARealFuelReserve(){
        assertTrue(SupplyPolicy.orchardPlot(10,0));
        assertTrue(SupplyPolicy.orchardPlot(-10,5));
        assertFalse(SupplyPolicy.orchardPlot(5,0));
        assertFalse(SupplyPolicy.orchardPlot(20,0));
        assertFalse(SupplyPolicy.orchardPlot(11,0));
        assertTrue(SupplyPolicy.reserveLogsForFuel(1,13,0));
        assertFalse(SupplyPolicy.reserveLogsForFuel(2,13,0));
        assertFalse(SupplyPolicy.reserveLogsForFuel(1,13,1));
        assertTrue(SupplyPolicy.torchReserveWork(13,1,1));
        assertFalse(SupplyPolicy.torchReserveWork(32,1,1));
        assertFalse(SupplyPolicy.torchReserveWork(13,1,0));
        assertTrue(SupplyPolicy.surfaceFuelNeeded(13,0));
        assertFalse(SupplyPolicy.surfaceFuelNeeded(32,0));
    }
    @Test void boundedRecoveryAlternativesPreserveTheFullExpeditionKit(){
        assertTrue(SupplyPolicy.durableLocalTimberKit(1501,true,37));
        assertFalse(SupplyPolicy.durableLocalTimberKit(255,true,37));
        assertFalse(SupplyPolicy.durableLocalTimberKit(1501,false,37));
        assertFalse(SupplyPolicy.durableLocalTimberKit(1501,true,7));
        assertEquals(40,SupplyPolicy.localTimberRadius(87,0,false));
        assertEquals(40,SupplyPolicy.localTimberRadius(87,2,true));
        assertEquals(87,SupplyPolicy.localTimberRadius(87,0,true));
        assertEquals(25,SupplyPolicy.localTimberRadius(25,3,false));
        assertEquals(15000L,SupplyPolicy.resourceRetry(false,1));
        assertEquals(60000L,SupplyPolicy.resourceRetry(false,3));
        assertEquals(300000L,SupplyPolicy.resourceRetry(false,6));
        assertEquals(1000L,SupplyPolicy.resourceRetry(true,6));
        assertTrue(SupplyPolicy.orchardFallback(11,2,2));
        assertFalse(SupplyPolicy.orchardFallback(5,0,0));
        assertTrue(SupplyPolicy.orchardFallback(25,0,0));
        assertTrue(SupplyPolicy.orchardFallback(32,0,5));
        assertFalse(SupplyPolicy.orchardFallback(33,0,0));
        assertTrue(SupplyPolicy.orchardFallback(10,0,4));
        assertFalse(SupplyPolicy.orchardFallback(10,0,6));
        assertTrue(SupplyPolicy.upperCoalProspect(3,0,6,67,16.4,20));
        assertFalse(SupplyPolicy.upperCoalProspect(3,6,6,67,16.4,20));
        assertFalse(SupplyPolicy.upperCoalProspect(3,0,4,67,16.4,20));
        assertFalse(SupplyPolicy.upperCoalProspect(13,0,6,67,16.4,20));
        assertFalse(SupplyPolicy.upperCoalProspect(3,0,6,39,16.4,20));
        assertFalse(SupplyPolicy.optionalFuelWork(6,0,0,0,0));
        assertTrue(SupplyPolicy.optionalFuelWork(16,0,0,0,0));
        assertTrue(SupplyPolicy.optionalFuelWork(6,4,2,0,0));
    }
    @Test void saturatedHomeCanRequireStorageBeforeGlobalEightyPercent(){
        assertTrue(SupplyPolicy.settlementStoragePressure(85,108,27));
        assertFalse(SupplyPolicy.settlementStoragePressure(85,108,18));
        assertFalse(SupplyPolicy.settlementStoragePressure(20,108,20));
        assertTrue(SupplyPolicy.settlementStoragePressure(90,108,20));
        assertFalse(SupplyPolicy.settlementStoragePressure(0,0,27));
    }
    @Test void seedRecyclingRetainsStockAndRespondsToRealPressure(){
        assertTrue(SupplyPolicy.prioritizeSeedRecycling(700,27,22));
        assertTrue(SupplyPolicy.prioritizeSeedRecycling(200,20,22));
        assertFalse(SupplyPolicy.prioritizeSeedRecycling(128,27,27));
        assertFalse(SupplyPolicy.prioritizeSeedRecycling(700,20,18));
    }
    @Test void deepTripCanStowTheLastPlantingStackBeforeTheOnlyHoe(){
        int seeds=SupplyPolicy.expeditionStowRank("WHEAT_SEEDS",22,6,24,24,false);
        int hoe=SupplyPolicy.expeditionStowRank("IRON_HOE",22,6,1,1,false);
        assertTrue(seeds<hoe);
        assertTrue(hoe<Integer.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE,SupplyPolicy.expeditionStowRank("WHEAT_SEEDS",21,6,24,24,false));
    }
    @Test void rejectInsufficientRoomAndReservedFarmItems(){
        assertEquals(Integer.MAX_VALUE,SupplyPolicy.expeditionStowRank("WHEAT_SEEDS",22,6,24,23,false));
        assertEquals(Integer.MAX_VALUE,SupplyPolicy.expeditionStowRank("IRON_HOE",22,6,1,1,true));
        assertTrue(SupplyPolicy.expeditionStowRank("DIRT",22,6,6,64,false)<Integer.MAX_VALUE);
    }
    @Test void farmFallbackNeverStowsExpeditionEquipment(){
        for(String item:new String[]{"DIAMOND_PICKAXE","IRON_AXE","TORCH","COBBLESTONE","COBBLED_DEEPSLATE",
                "WATER_BUCKET","BREAD","COAL","STICK","CHEST","OAK_PLANKS","SHIELD","CRAFTING_TABLE"})
            assertEquals(Integer.MAX_VALUE,SupplyPolicy.expeditionStowRank(item,22,6,1,64,false),item);
    }
    @Test void compostCannotRefillTheSixthReservedSlot(){
        assertFalse(SupplyPolicy.compostFits(true,21));
        assertFalse(SupplyPolicy.compostFits(true,22));
        assertTrue(SupplyPolicy.compostFits(true,20));
        assertTrue(SupplyPolicy.compostFits(false,21));
    }
    @Test void freshGalleryGetsATurnOnlyAfterEmptyShiftsAndSafePacking(){
        assertFalse(SupplyPolicy.preferFreshGallery(2,true,20,20));
        assertFalse(SupplyPolicy.preferFreshGallery(8,false,20,20));
        assertFalse(SupplyPolicy.preferFreshGallery(8,true,17,20));
        assertFalse(SupplyPolicy.preferFreshGallery(8,true,20,15));
        assertTrue(SupplyPolicy.preferFreshGallery(3,true,18,16));
        assertTrue(SupplyPolicy.preferFreshGallery(8,true,20,18.1));
    }
    @Test void galleryGuidanceOnlyFavorsNearbyOreOnTheSameLevel(){
        assertTrue(SupplyPolicy.galleryOreDirectionScore(3,0,1,1,0,18)>0);
        assertEquals(0,SupplyPolicy.galleryOreDirectionScore(3,0,1,-1,0,18));
        assertEquals(0,SupplyPolicy.galleryOreDirectionScore(3,2,1,1,0,18));
        assertEquals(0,SupplyPolicy.galleryOreDirectionScore(9,0,0,1,0,18));
        assertEquals(0,SupplyPolicy.galleryOreDirectionScore(3,0,1,1,1,18));
        assertTrue(SupplyPolicy.galleryOreDirectionScore(3,1,1,1,0,45)>SupplyPolicy.galleryOreDirectionScore(3,1,1,1,0,9));
    }
}
