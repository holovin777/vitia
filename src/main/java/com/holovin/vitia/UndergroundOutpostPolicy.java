package com.holovin.vitia;

/** Small, optional outpost; never spend the expedition's return kit. */
final class UndergroundOutpostPolicy {
    static boolean canBuild(int light,int exits,int niches,boolean danger){
        return !danger&&light>=8&&exits>=1&&niches>=1;
    }
    static boolean canSpendStone(int count,int recipe){return recipe>0&&count-recipe>=16;}
    static boolean canCacheFood(int reserve,int nutrition){return nutrition>0&&reserve-nutrition>=65;}
    static boolean canTakeFood(int reserve,int nutrition){return nutrition>0&&reserve<55;}
}
