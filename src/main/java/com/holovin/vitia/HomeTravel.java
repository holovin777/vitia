package com.holovin.vitia;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/** Bounded settlement movement diagnostics. No path searches or world edits. */
final class HomeTravel<C> {
    static final int CELL_LIMIT=4096, TRACE_LIMIT=48, BLOCK_LIMIT=128;
    private record Edge<C>(C from,C to,String action){}
    private record Obstacle<C>(C from,C to,String reason){}
    private final Map<C,Integer> visits=new LinkedHashMap<>();
    private final Map<Obstacle<C>,Integer> blocked=new LinkedHashMap<>();
    private final ArrayDeque<Edge<C>> trace=new ArrayDeque<>();
    private Edge<C> previous;
    private long moves,revisits,reversals,rejections;
    private boolean capped;
    private void visit(C cell){
        if(visits.containsKey(cell))visits.computeIfPresent(cell,(k,v)->v==Integer.MAX_VALUE?v:v+1);
        else if(visits.size()<CELL_LIMIT)visits.put(cell,1);
        else capped=true;
    }
    void move(C from,C to,String action){
        if(from.equals(to))return;
        if(!visits.containsKey(from))visit(from);
        if(visits.containsKey(to))revisits++;
        visit(to);moves++;
        if(previous!=null&&previous.from().equals(to)&&previous.to().equals(from))reversals++;
        previous=new Edge<>(from,to,action);
        if(trace.size()>=TRACE_LIMIT)trace.removeFirst();
        trace.addLast(previous);
    }
    void leave(){previous=null;}
    void reject(C from,C to,String reason){
        if(from.equals(to))return;
        rejections++;Obstacle<C> key=new Obstacle<>(from,to,reason);
        if(!blocked.containsKey(key)&&blocked.size()>=BLOCK_LIMIT)blocked.remove(blocked.keySet().iterator().next());
        blocked.merge(key,1,(a,b)->a==Integer.MAX_VALUE?a:a+1);
    }
    String describe(Function<C,String> encode){
        return "Home travel (32 horizontal, 8 vertical): moves/unique/revisited/reversals: "+moves+"/"+visits.size()+"/"+revisits+"/"+reversals
                +" | Home movement rejections: "+rejections+" | Home travel memory capped: "+capped
                +" | Home frequent cells: "+visits.entrySet().stream().sorted(Map.Entry.<C,Integer>comparingByValue().reversed()).limit(8).map(e->encode.apply(e.getKey())+"="+e.getValue()).toList()
                +" | Home rejected edges (recent bounded hotspots): "+blocked.entrySet().stream().sorted(Map.Entry.<Obstacle<C>,Integer>comparingByValue().reversed()).limit(12).map(e->encode.apply(e.getKey().from())+">"+encode.apply(e.getKey().to())+" "+e.getKey().reason()+" x"+e.getValue()).toList()
                +" | Last actual home edges: "+trace.stream().map(e->encode.apply(e.from())+">"+encode.apply(e.to())+" "+e.action()).toList();
    }
}
