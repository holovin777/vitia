package com.holovin.vitia;

import java.util.List;
import java.util.function.BiPredicate;

/** The caller supplies dry stands in ascending walking cost and real, recorded logs. */
final class TimberAccess {
    private TimberAccess() {}
    static final int LOG_LIMIT=12, STAND_LIMIT=800, SIGHT_LIMIT=32;
    record Choice<L,S>(L log,S stand){}

    // Limit expensive checks independently from the cheap distance filter.
    // A blocked lower log must not hide a reachable log higher in the tree.
    static <L,S> Choice<L,S> choose(List<L> logs,List<S> stands,
                                    BiPredicate<L,S> inRange,BiPredicate<L,S> visible){
        int probes=0;
        for(int i=0;i<Math.min(stands.size(),STAND_LIMIT);i++){
            S stand=stands.get(i);
            for(int j=0;j<Math.min(logs.size(),LOG_LIMIT);j++){
                L log=logs.get(j);
                if(!inRange.test(log,stand))continue;
                if(++probes>SIGHT_LIMIT)return null;
                if(visible.test(log,stand))return new Choice<>(log,stand);
            }
        }
        return null;
    }

    static boolean withinReach(int dx,int dy,int dz){
        // Horizontal separation avoids standing on or directly under the trunk.
        double height=dy+0.5-1.62;
        return (dx!=0||dz!=0)&&(double)dx*dx+height*height+(double)dz*dz<=3.1*3.1;
    }
}
