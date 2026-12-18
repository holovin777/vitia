package com.holovin.vitia;

import java.util.ArrayList;
import java.util.function.IntFunction;
import java.util.function.Predicate;

/** Small, bounded jobs. A checked column is never permission to move or edit later. */
final class MineProspecting {
    static final int RESERVE=16, PREFERRED=48;
    static final int MAX_STEPS=3, MAX_LANE_CHECKS=24, HINT_LIMIT=8;
    static final long TOP_UP_MS=20_000, TOP_UP_RETRY_MS=60_000;

    static boolean topUp(int carried,int stored,int free,int minimumFree){
        return carried>=RESERVE&&carried<PREFERRED&&stored>0&&free>=minimumFree;
    }

    // Work from an adjacent column for a wall vein. For a floor or ceiling
    // vein the last work position is above or below the ore itself.
    record Lane(int dx,int dz,int steps){}
    static Lane vein(int x,int y,int z,int remaining){
        if(y< -1||y>2||Math.abs((long)x)>MAX_STEPS+1||Math.abs((long)z)>MAX_STEPS+1)return null;
        int ax=Math.abs(x),az=Math.abs(z);
        boolean wall=y==0||y==1;
        if(Math.min(ax,az)>(wall?1:0))return null;
        int steps=Math.max(ax,az)-(wall&&Math.min(ax,az)==0?1:0);
        if(steps<1||steps>MAX_STEPS||steps>remaining)return null;
        return ax>=az?new Lane(Integer.signum(x),0,steps):new Lane(0,Integer.signum(z),steps);
    }

    // Pin the chosen endpoint so a diagonal vein cannot turn a partly dug
    // passage through a different, unverified column on the next step.
    static Lane remaining(int x,int y,int z,int remaining){
        if(y!=0||(x==0)==(z==0))return null;
        long steps=Math.abs((long)x)+Math.abs((long)z);
        if(steps>MAX_STEPS||steps>remaining)return null;
        return new Lane(Integer.signum(x),Integer.signum(z),(int)steps);
    }

    enum Column { BLOCKED, OPEN, ROCK }

    // A directed approach must be valid all the way to the work position.
    // Plain open routes belong to the normal walking planner.
    static boolean clearable(Lane lane,IntFunction<Column> inspect){
        boolean rock=false;
        for(int i=1;i<=lane.steps();i++){
            Column c=inspect.apply(i);
            if(c==Column.BLOCKED)return false;
            if(c==Column.ROCK)rock=true;
        }
        return rock;
    }

    // A scout can sample a short natural face without a known vein. Stop
    // before an opening and let the normal survey inspect it from inside.
    static int sampleLength(int remaining,IntFunction<Column> inspect){
        int steps=0;
        while(steps<Math.min(remaining,MAX_STEPS)&&inspect.apply(steps+1)==Column.ROCK)steps++;
        return steps;
    }

    // Keep the most promising lit stands during a single breadth-first scan.
    // After empty shifts the departure preview also checks for actual work.
    static final class Lookouts<C> {
        private record Candidate<C>(C cell,int score){}
        private final ArrayList<Candidate<C>> candidates=new ArrayList<>(HINT_LIMIT);
        void offer(C cell,int score){
            if(score==Integer.MIN_VALUE)return;
            int at=0;
            while(at<candidates.size()&&candidates.get(at).score()>=score)at++;
            if(at>=HINT_LIMIT)return;
            if(candidates.size()==HINT_LIMIT)candidates.removeLast();
            candidates.add(at,new Candidate<>(cell,score));
        }
        boolean isEmpty(){return candidates.isEmpty();}
        C choose(Predicate<C> hasSafeFace,boolean allowFallback){
            for(var candidate:candidates)if(hasSafeFace.test(candidate.cell()))return candidate.cell();
            return !allowFallback||candidates.isEmpty()?null:candidates.getFirst().cell();
        }
    }

    static int scoutScore(int steps,int remaining,int distanceToHint,boolean lit,boolean natural){
        if(steps<1||remaining<1||!lit)return Integer.MIN_VALUE;
        int hint=distanceToHint<=10?600-40*distanceToHint:0;
        return hint+(natural?200:0)+steps;
    }
}
