package com.holovin.vitia;

final class SupplyPolicy {
    private SupplyPolicy() {}

    static final int TRAVEL_NUTRITION = 75;

    // A verified, previously seen resource outweighs distance. Unknown
    // passages compete on travel cost rather than their maximum length.
    static int passageCost(int stair, int current, int length, boolean requestedOre) {
        return passageCost(stair,current,length,requestedOre,1,1);
    }

    static int passageCost(int stair, int current, int length, boolean requestedOre, int lengthWeight, int travelWeight) {
        // Keep verified requested ore ahead of unknown passages; policy only ranks travel.
        return Math.min(9999, Math.abs(stair-current)*travelWeight + length*lengthWeight) - (requestedOre ? 10000 : 0);
    }

    // Keep at least a deep-trip ration plus four loaves in the settlement.
    // An unsettled builder still needs access to starter timber and stone.
    static boolean travelStock(boolean pantry, int carried, int stored) {
        return !pantry || carried >= 30 && carried + stored >= TRAVEL_NUTRITION;
    }

    static boolean approachOre(double health, double hunger, int food, int branch, int limit) {
        return branch > 0 && branch < limit && health >= 16 && hunger >= 14 && food >= 30;
    }

    static boolean batchWheat(int wheat, int reserve, int target, double hunger, double health) {
        return wheat >= 3 && wheat < 9 && reserve >= 25 && hunger > 12 && health >= 14
                && reserve + (wheat / 3) * 5 < target;
    }

    // Failed trips lengthen the cooldown, not the travel budget below a useful minimum.
    static long forestHarvestWindow(int misses) {
        return Math.max(60000L,90000L/(1+Math.clamp(misses,0,3)));
    }

    // Lower ranks leave first. A farm reserve may live in storage during a trip.
    // Keep a physical floor and headroom; actual bedrock, fluids and route checks still apply.
    static int mineFloor(int worldMinHeight){return worldMinHeight+2;}
    static int expeditionStowRank(String item,int used,int free,int amount,int room,boolean reserved){
        if(reserved||used<=27-free||amount<=0||room<amount)return Integer.MAX_VALUE;
        return switch(item){
            case "BONE_MEAL" -> 0;
            case "WHEAT_SEEDS","BEETROOT_SEEDS","PUMPKIN_SEEDS","MELON_SEEDS" -> 1;
            case "DIRT" -> 2;
            case "RAIL","POWERED_RAIL","DETECTOR_RAIL","ACTIVATOR_RAIL","ENDER_PEARL","OAK_SAPLING","SPRUCE_SAPLING","BIRCH_SAPLING","JUNGLE_SAPLING","ACACIA_SAPLING","DARK_OAK_SAPLING","CHERRY_SAPLING","PALE_OAK_SAPLING" -> 4;
            default -> item.endsWith("_HOE")?3:Integer.MAX_VALUE;
        };
    }
    static boolean holdCompostCooldown(boolean batchAdvanced,boolean atStand,int seeds){
        return batchAdvanced&&atStand&&seeds>24;
    }

    static boolean compostFits(boolean preparing,int used){
        return !preparing||used<21;
    }

    static int packingFreeSlots(int free,int torches,int target,int fuel,boolean hasLog) {
        return fuelGoal(torches,target,fuel)>0&&fuel==0&&!hasLog?Math.min(26,free+1):free;
    }

    static boolean stopForestForWeather(boolean thunder) {return thunder;}

    // Repeated wet/grip exits without meaningful homeward progress are not success.
    static boolean shoreWatchExpired(boolean wet,long dryMillis){return !wet&&dryMillis>=30000;}
    static boolean shoreReturnStalled(long elapsed,int exits,double progress){
        return elapsed>=20000&&exits>=8&&progress<8;
    }
    static boolean shoreEscapeDestination(int dryTail,int separation,int visits){
        return dryTail>=4&&separation>=8&&visits<3;
    }
    static int shoreEscapeCost(boolean dry,boolean wet,int visits){
        return (dry?1:wet?6:9)+Math.min(24,Math.max(0,visits)*4);
    }

    static boolean continueTerrainLink(boolean curfew,boolean returning,boolean forest,boolean mineAccess) {
        return mineAccess?!curfew:curfew?returning:forest;
    }

    static boolean accessImproves(double current,double candidate) {
        return current-candidate>=2;
    }

    // Only physical arrival at a verified earlier shaft cell or surface exit
    // can release a saved cave return. Height alone is not proof of escape.
    static boolean caveExitHandoff(boolean returning,boolean surfaceExit,int stair,int anchor,boolean verifiedStand){
        return verifiedStand&&(surfaceExit||returning&&stair>0&&stair<=anchor);
    }
    static long caveRetryDelay(int failures){
        return Math.min(30000L,3000L*(1L<<Math.clamp(failures-1,0,4)));
    }
    static boolean keepSurveyRoute(int oldSize,int oldDepth,int newSize,int newDepth){
        return oldSize==0||newDepth<oldDepth||(newDepth==oldDepth&&newSize>=oldSize);
    }
    static boolean restoreKnownAccess(int frontier,int targetStep,long now,long retryUntil){
        return targetStep>frontier&&now>=retryUntil;
    }
    static boolean productiveGalleryDue(int consecutiveEmpty,long now,long retryUntil){
        return consecutiveEmpty>=3&&now>=retryUntil;
    }
    static boolean preferFreshGallery(int emptyShifts,boolean packed,double health,double hunger){
        return emptyShifts>=3&&packed&&health>=18&&hunger>=16;
    }
    static boolean galleryWorkDue(int empty,int followups,long now,long retryUntil){
        return (empty>=3||followups>0)&&now>=retryUntil;
    }
    static boolean galleryWorkReady(int empty,int followups,boolean packed,double health,double hunger){
        return (empty>=3||followups>0)&&packed&&health>=18&&hunger>=16;
    }
    static boolean galleryNeedsReload(int followups,boolean onStair,boolean activeCave,boolean packed,double health,double hunger){
        return followups>0&&onStair&&!activeCave&&!galleryWorkReady(0,followups,packed,health,hunger);
    }
    static int galleryFollowupCredits(int remaining,boolean followup,boolean actualCuts){
        return !actualCuts?0:followup?Math.clamp(remaining,0,2):2;
    }
    // Deepest first, but include the whole verified stair above the shallow entrance.
    static int[] gallerySearchSteps(int frontier){
        return java.util.stream.IntStream.rangeClosed(12,frontier).map(i->frontier+12-i).toArray();
    }
    static boolean galleryExtensionAllowed(int existing,int max){return existing>=1&&existing<max;}
    static int galleryExtensionLimit(int existing,int increment,int max){return Math.min(max,existing+increment);}
    // A horizontal gallery cannot safely pursue an ore at another level.
    // Rank only already observed, still present ore in a short local radius.
    static int galleryOreDirectionScore(int dx,int dy,int dz,int stepX,int stepZ,int value){
        int distance=Math.abs(dx)+Math.abs(dz);
        if(dy<0||dy>1||distance<1||distance>8||Math.abs(stepX)+Math.abs(stepZ)!=1)return 0;
        int next=Math.abs(dx-stepX)+Math.abs(dz-stepZ);
        return next<distance?100-8*distance+Math.clamp(value,0,45):0;
    }
    static int[][] galleryDirections(int dx,int dz){
        if(Math.abs(dx)+Math.abs(dz)!=1)return new int[0][];
        return new int[][]{{dx,dz},{-dz,dx},{dz,-dx}};
    }
    static boolean retryTimberStand(boolean tried,double distanceSquared){
        return !tried&&distanceSquared>.12;
    }
    static long surveyRetry(boolean productive){return productive?120000L:600000L;}
    static boolean shortTimberKit(int pickLife,int sticks,int stone){return pickLife>=96&&sticks>=2&&stone>=3;}
    static boolean forestKit(int pickLife,boolean table,int sticks,int stone){
        return pickLife>=32&&table&&sticks>=2&&stone>=3;
    }
    // A durable tool and a real table allow a local trip even when no
    // replacement-pick sticks are available. Long expeditions still need the full kit.
    static boolean durableLocalTimberKit(int pickLife,boolean table,int stone){
        return pickLife>=256&&table&&stone>=8;
    }
    static int localTimberRadius(int radius,int misses,boolean fullKit){
        return Math.min(radius,!fullKit||misses>=2?40:128);
    }
    static long resourceRetry(boolean success,int misses){
        return success?1000:Math.min(300000L,15000L*(1L<<Math.clamp(misses-1,0,5)));
    }
    static boolean orchardFallback(int dx,int dz,int dy){
        int distance=dx*dx+dz*dz;return distance>=81&&distance<=24*24&&Math.abs(dy)<=3;
    }
    static boolean upperCoalProspect(int stair,int prospects,int torches,int food,double hunger,double health){
        return stair>=2&&stair<=12&&prospects<6&&torches>=5&&food>=40&&hunger>=14&&health>=18;
    }
    static boolean optionalFuelWork(int torches,int sticks,int logs,int fuel,int boards){
        return torches>=16||sticks>=4&&(fuel>0||logs>=2||boards>=4);
    }
    static final int HOME_TORCH_RESERVE=32;
    static boolean orchardPlot(int dx,int dz){int d=dx*dx+dz*dz;return d>=81&&d<=324&&Math.floorMod(dx,5)==0&&Math.floorMod(dz,5)==0;}
    static boolean reserveLogsForFuel(int logs,int torches,int fuel){return logs<=1&&torches<HOME_TORCH_RESERVE&&fuel==0;}
    static boolean torchReserveWork(int torches,int fuel,int sticks){return torches<HOME_TORCH_RESERVE&&fuel>0&&sticks>0;}
    static boolean surfaceFuelNeeded(int torches,int fuel){return torches<HOME_TORCH_RESERVE&&fuel<Math.max(1,(HOME_TORCH_RESERVE-torches+3)/4);}
    static int furnaceFuelUnits(String material){return material.equals("BAMBOO")?4:material.equals("STICK")?2:1;}
    static boolean repairLightKit(int torches,int frontier,int targetStep,int litCells,int minLight,boolean geometryKnown){
        return torches>=12&&frontier>=48&&targetStep>frontier&&targetStep-frontier<=8
                &&litCells>=frontier+1&&minLight>=8&&geometryKnown;
    }
    static boolean supplyFrontierAllowed(int torches,double food,double health,int reserve,int steps){
        return torches>5&&food>=14&&health>=16&&reserve>=40&&steps<12;
    }
    static boolean adjacentReturnStep(int dx,int dy,int dz){
        return Math.abs(dx)+Math.abs(dz)==1&&Math.abs(dy)<=1;
    }
    static boolean approachStone(String material){
        return switch(material){
            case "STONE","COBBLESTONE","COBBLED_DEEPSLATE","DEEPSLATE","ANDESITE","DIORITE","GRANITE","TUFF","SANDSTONE","RED_SANDSTONE" -> true;
            default -> false;
        };
    }
    static boolean approachCutMaterial(String material){
        return approachStone(material)||switch(material){
            case "DIRT","GRASS_BLOCK","COARSE_DIRT","ROOTED_DIRT","PODZOL","MOSS_BLOCK" -> true;
            default -> false;
        };
    }
    static boolean surveyCompleted(boolean reachedEnd,boolean budgetLimited,boolean uncertain){
        return reachedEnd&&!budgetLimited&&!uncertain;
    }

    static boolean reopeningMaterial(String material,boolean recordedCap) {
        if(recordedCap)return material.equals("DIRT");
        return switch(material){
            case "DIRT","COBBLESTONE","COBBLED_DEEPSLATE","SANDSTONE","STONE" -> true;
            default -> false;
        };
    }

    static boolean settlementStoragePressure(int used,int capacity,int homeUsed){
        return storagePressure(used,capacity)||capacity>0&&homeUsed>=26&&used*100L>=capacity*70L;
    }
    static boolean prioritizeSeedRecycling(int storedSeeds,int homeUsed,int bagSlots){
        return storedSeeds>128&&(homeUsed>=25||bagSlots>=22);
    }
    static boolean storagePressure(int used,int capacity) {
        return capacity>0&&(used*100L>=capacity*80L||capacity-used<=12);
    }

    static int forestCooldown(int misses) {
        return 600 << Math.clamp(misses, 0, 3);
    }

    static int ironGoal(int carried, int stored, boolean bucket) {
        return bucket ? carried : Math.max(carried, 3 - stored);
    }

    static int fuelGoal(int torches, int target, int storedFuel) {
        return Math.max(0, (target - torches + 3) / 4 - storedFuel);
    }

    static int gain(int before, int after, int goal) {
        return Math.max(0, Math.min(after, goal) - before);
    }

    static boolean lowReserve(double hunger, int food, double exitCost, boolean starter, boolean deep) {
        return hunger <= 10 && food < 5 || hunger + food < exitCost + 12
                || !starter && food < (deep ? Math.max(25, Math.ceil(exitCost + 15)) : 10);
    }

    static int breadToPack(int available, boolean home, int food, int goal) {
        int surplus = Math.max(0, available - (home ? 2 : 0));
        return Math.min(surplus, Math.max(0, (goal - food + 4) / 5));
    }

    static boolean needsLogs(int logs, int boards, int torches, int target, int fuel) {
        return logs < 2 && (boards < 16 || (torches < target && fuel == 0));
    }

    static boolean retryScan(long now, long deadline, long lastScan, double distanceSquared) {
        return now >= deadline || (now - lastScan >= 5000 && distanceSquared >= 64);
    }
}
