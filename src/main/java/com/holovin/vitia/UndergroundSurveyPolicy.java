package com.holovin.vitia;

import java.util.List;

/** Local exploration scores and bounded, loop-erased exit routes. */
final class UndergroundSurveyPolicy {
    static final int SEARCH_STEPS=24, SEARCH_CELLS=512;
    static int score(int steps,boolean lit,boolean landmark){
        return 1000-steps*35+(lit?12:0)+(landmark?24:0);
    }
    static <T> boolean extendExit(List<T> path,T next,int maxCells){
        int at=path.indexOf(next);
        if(at>=0){while(path.size()>at+1)path.removeLast();return true;}
        if(path.size()>=maxCells)return false;
        path.add(next);return true;
    }
}
