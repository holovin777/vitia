package com.holovin.vitia;

import java.util.List;

/** Local exploration scores and bounded, loop-erased exit routes. */
final class UndergroundSurveyPolicy {
    static final int SEARCH_STEPS=24, SEARCH_CELLS=512;
    static final int DARK_LIMIT=2;

    // A lateral opening can start one normal walking step above or below
    // the stair. A missing candidate never authorizes a jump or excavation.
    static <T> T firstOpening(java.util.function.IntFunction<T> check){
        T level=check.apply(0);
        if(level!=null)return level;
        T down=check.apply(-1);
        return down!=null?down:check.apply(1);
    }
    static boolean allowDark(int distanceToLight,int torches,boolean reversible,boolean danger){
        return distanceToLight>=0&&distanceToLight<DARK_LIMIT&&torches>5&&reversible&&!danger;
    }
    static int score(int steps,boolean lit,boolean landmark){
        return 1000-steps*35+(lit?0:18)+(landmark?24:0);
    }
    static final int LEAD_LIMIT=512;
    static <K,P> boolean remember(java.util.LinkedHashMap<K,P> leads,K cell,P portal){
        if(leads.containsKey(cell))return false;
        if(leads.size()>=LEAD_LIMIT)leads.remove(leads.keySet().iterator().next());
        leads.put(cell,portal);
        return true;
    }
    static boolean adapt(int emptyAttempts){return emptyAttempts>=3;}
    static int frontierScore(int steps,boolean dark,boolean pending,boolean adaptive){
        return SpatialTargets.score(1,steps,!dark,0)+(pending?80:0)+(adaptive&&dark?500:0);
    }
    static <T> List<T> cacheBatch(List<T> stands,int offset){
        int count=Math.min(16,stands.size());
        var batch=new java.util.ArrayList<T>(count);
        for(int i=0;i<count;i++)batch.add(stands.get((offset+i)%stands.size()));
        return batch;
    }
    static boolean inCacheRange(int x,int y,int z){
        return Math.abs((long)x)<=8&&Math.abs((long)y)<=8&&Math.abs((long)z)<=8&&x*x+y*y+z*z<=64;
    }
    static boolean throat(int dx,int dy,int dz,boolean feetAir,boolean headAir){
        return Math.abs(dx)+Math.abs(dz)==1&&Math.abs(dy)<=1&&feetAir!=headAir;
    }
    static boolean cacheSupplies(int chests,int food,int torches){
        return chests>0&&food>=45&&torches>=12;
    }
    static boolean supportHeight(int delta,int supports){
        return supports>MineProspecting.RESERVE&&delta>=-1&&delta<=1;
    }
    static <T> boolean extendExit(List<T> path,T next,int maxCells){
        int at=path.indexOf(next);
        if(at>=0){while(path.size()>at+1)path.removeLast();return true;}
        if(path.size()>=maxCells)return false;
        path.add(next);return true;
    }
}
