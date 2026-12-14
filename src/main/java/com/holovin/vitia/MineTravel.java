package com.holovin.vitia;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.function.Function;

/** Actual completed navigation transitions, separate from planner counters.
 * Bounded session diagnostics; no world reads or disk writes on movement. */
final class MineTravel<C> {
    enum Phase { SHAFT, SURVEY, RETURN }
    private record Edge<C>(C from,C to,Phase phase){}
    static final int UNIQUE_LIMIT=32768, WINDOW=64, TRACE_LIMIT=48;
    private static final long LOOP_MS=45000;
    private final Set<C> known=new HashSet<>(), session=new HashSet<>();
    private final ArrayDeque<Edge<C>> recent=new ArrayDeque<>(), trace=new ArrayDeque<>();
    private Edge<C> previousSurvey;
    private long all,shaft,survey,returns,repeated,novel,reversals,loopRetreats;
    private long legMoves,legNovel,legRepeat,legStarted,lastProgress,lastYield;
    private int sinceYield;
    private int workToken,repeatRun,maxEdgeCount;
    private boolean knownCapped,sessionCapped,active;
    private String lastLeg="none";
    void seed(C cell){
        if(known.contains(cell))return;
        if(known.size()<UNIQUE_LIMIT)known.add(cell);else knownCapped=true;
    }
    void begin(C anchor,long now,int work){
        active=true;legStarted=now;lastProgress=now;lastYield=now;sinceYield=0;workToken=work;
        legMoves=legNovel=legRepeat=0;repeatRun=maxEdgeCount=0;recent.clear();previousSurvey=null;
        seed(anchor);
        if(session.size()<UNIQUE_LIMIT)session.add(anchor);else if(!session.contains(anchor))sessionCapped=true;
    }
    void work(long now,int token){
        if(active&&token!=workToken){workToken=token;lastProgress=now;lastYield=now;sinceYield=0;repeatRun=maxEdgeCount=0;recent.clear();}
    }
    void move(C from,C to,Phase phase,long now){
        if(from.equals(to))return;
        all++;
        Edge<C> edge=new Edge<>(from,to,phase);
        if(trace.size()>=TRACE_LIMIT)trace.removeFirst();
        trace.addLast(edge);
        if(phase==Phase.SHAFT){shaft++;previousSurvey=null;return;}
        if(phase==Phase.RETURN)returns++;else survey++;
        boolean seen=session.contains(to),firstKnown=!known.contains(to);
        seed(from);seed(to);
        if(seen){repeated++;if(active)legRepeat++;}
        else if(session.size()<UNIQUE_LIMIT){session.add(to);if(active){lastProgress=now;repeatRun=maxEdgeCount=0;recent.clear();}}
        else sessionCapped=true;
        if(firstKnown&&!knownCapped){novel++;if(active){legNovel++;lastYield=now;sinceYield=0;}}
        else if(active&&phase==Phase.SURVEY&&sinceYield<Integer.MAX_VALUE)sinceYield++;
        if(active)legMoves++;
        if(phase!=Phase.SURVEY||!active){recent.clear();repeatRun=maxEdgeCount=0;previousSurvey=null;return;}
        if(previousSurvey!=null&&previousSurvey.from().equals(to)&&previousSurvey.to().equals(from))reversals++;
        previousSurvey=edge;
        if(!seen)return;
        repeatRun++;
        if(recent.size()>=WINDOW)recent.removeFirst();
        recent.addLast(edge);
        Map<Edge<C>,Integer> freq=new HashMap<>();
        maxEdgeCount=0;
        for(Edge<C> e:recent)maxEdgeCount=Math.max(maxEdgeCount,freq.merge(e,1,Integer::sum));
    }
    boolean looping(long now){
        return active&&!sessionCapped&&repeatRun>=32&&maxEdgeCount>=8&&now-lastProgress>=LOOP_MS;
    }
    void loopRetreat(){loopRetreats++;}
    void finish(long now,int oreCuts,int edits){
        if(!active)return;
        lastLeg="moves="+legMoves+", new-to-map="+legNovel+", repeat="+legRepeat+", ore cuts="+oreCuts+", block edits="+edits+", seconds="+Math.max(0,(now-legStarted)/1000);
        active=false;recent.clear();repeatRun=maxEdgeCount=0;previousSurvey=null;
    }
    boolean known(C cell){return known.contains(cell);}
    boolean lowYield(long now){return active&&!knownCapped&&sinceYield>=240&&now-lastYield>=90000;}
    long novel(){return novel;}
    String describe(long now,Function<C,String> encode){
        return " | Actual mine transitions total/shaft/survey/return: "+all+"/"+shaft+"/"+survey+"/"+returns
                +" | Cave session unique/revisited/new-to-map: "+session.size()+"/"+repeated+"/"+novel
                +" | Survey immediate reversals: "+reversals+" | Survey repeat window/max directed edge: "+recent.size()+"/"+maxEdgeCount
                +" | Survey seconds without new session cell or work: "+(active?Math.max(0,(now-lastProgress)/1000):0)
                +" | Survey moves without map/work gain: "+sinceYield+" | Survey loop retreats: "+loopRetreats+" | Travel memory capped known/session: "+knownCapped+"/"+sessionCapped
                +" | Current branch moves/new-to-map/revisited: "+legMoves+"/"+legNovel+"/"+legRepeat
                +" | Last completed branch: "+lastLeg
                +" | Last actual mine edges: "+trace.stream().map(e->e.phase().name()+":"+encode.apply(e.from())+">"+encode.apply(e.to())).toList();
    }
}
