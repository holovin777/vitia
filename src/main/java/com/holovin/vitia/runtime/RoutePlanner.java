package com.holovin.vitia.runtime;
import java.util.*;

/** Pure shadow routing over verified edges. No world access or movement. */
public final class RoutePlanner {
    private RoutePlanner(){}
    public record Edge(String from,String to){
        public Edge {Objects.requireNonNull(from);Objects.requireNonNull(to);}
        public Edge reverse(){return new Edge(to,from);}
    }
    public enum Status {FOUND,UNREACHABLE,BUDGET_EXHAUSTED}
    public record Result(Status status,List<String> steps){
        public Result {steps=List.copyOf(steps);}
    }
    public static Result plan(String start,String target,Set<Edge> verified,Set<Edge> failed,int budget){
        Objects.requireNonNull(start);Objects.requireNonNull(target);
        if(budget<1||budget>10000||verified.size()>20000)throw new IllegalArgumentException("route budget");
        var graph=new HashMap<String,SortedSet<String>>();
        for(var e:verified)if(verified.contains(e.reverse())&&!failed.contains(e)&&!failed.contains(e.reverse()))
            graph.computeIfAbsent(e.from(),k->new TreeSet<>()).add(e.to());
        var queue=new ArrayDeque<String>();var parent=new HashMap<String,String>();
        queue.add(start);parent.put(start,null);
        int expanded=0;
        while(!queue.isEmpty()){
            if(expanded++>=budget)return new Result(Status.BUDGET_EXHAUSTED,List.of());
            String at=queue.removeFirst();
            if(at.equals(target)){
                var steps=new ArrayDeque<String>();
                for(String p=at;parent.get(p)!=null;p=parent.get(p))steps.addFirst(p);
                return new Result(Status.FOUND,List.copyOf(steps));
            }
            for(String next:graph.getOrDefault(at,Collections.emptySortedSet())){
                if(!parent.containsKey(next)){parent.put(next,at);queue.addLast(next);}
            }
        }
        return new Result(Status.UNREACHABLE,List.of());
    }
}
