package com.holovin.vitia;

import java.util.List;

/** Local exploration scores and bounded, loop-erased exit routes. */
final class UndergroundSurveyPolicy {
    static final int SEARCH_STEPS=24, SEARCH_CELLS=512;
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
    static boolean cacheSupplies(int chests,int food,int torches){
        return chests>0&&food>=45&&torches>=12;
    }
    static boolean lightReach(int dx,int dy,int dz){
        int distance=Math.abs(dx)+Math.abs(dy)+Math.abs(dz);
        return distance<=2&&Math.abs(dy)<=1;
    }
    static boolean supportHeight(int delta,int supports){
        return supports>16&&(delta==0||delta==-1);
    }
    static <T> boolean extendExit(List<T> path,T next,int maxCells){
        int at=path.indexOf(next);
        if(at>=0){while(path.size()>at+1)path.removeLast();return true;}
        if(path.size()>=maxCells)return false;
        path.add(next);return true;
    }
}
