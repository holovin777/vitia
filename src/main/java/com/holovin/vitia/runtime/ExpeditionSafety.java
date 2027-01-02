package com.holovin.vitia.runtime;

import java.util.*;
import java.util.function.*;

/** Bounded route proof, not a promise that changing terrain will remain safe. */
public final class ExpeditionSafety {
    private ExpeditionSafety(){}
    public static final String POLICY="navigation.expedition.policy";
    public static final int MAX_RADIUS=24;
    public static final int MAX_STEPS=48, MAX_MINE_RETURN_STEPS=96;
    private static final int MAX_EXPANSIONS=384;
    private record Node<T>(T cell,int steps,int hint,long order){}
    public record Route<T>(List<T> steps,boolean reachesShelter){
        public Route {steps=List.copyOf(steps);}
    }
    public static String fact(String world,String from,String to){return "private.route.expedition."+world+"."+from+"."+to;}
    public static boolean allowed(WorldModel world,String w,String from,String to,long now){
        // Compatibility with a previous adapter; a stale advertised policy fails closed.
        return !world.observations().containsKey(POLICY)
            ||world.truth(POLICY,now)==WorldModel.Truth.PRESENT&&world.truth(fact(w,from,to),now)==WorldModel.Truth.PRESENT;
    }
    public static String mineOnlyFact(String w,String from,String to){return "private.route.mineOnly."+w+"."+from+"."+to;}
    public static boolean ordinaryEdgeAllowed(WorldModel world,String w,String from,String to,long now){
        // Presence of a restriction is fail-closed, even if its observation
        // is stale. Fresh snapshots replace all per-edge facts.
        return !world.observations().containsKey(mineOnlyFact(w,from,to));
    }
    public static boolean mineEdgeAllowed(WorldModel world,String w,String from,String to,long now){
        return !world.observations().containsKey(POLICY)
            ||world.truth("private.route.mine."+w+"."+from+"."+to,now)==WorldModel.Truth.PRESENT;
    }
    public static boolean mineKitReady(int durability,int nutrition,int torches,int freeSlots){
        return durability>=72&&nutrition>=55&&torches>5&&freeSlots>=6;
    }
    public static boolean mineReady(WorldModel world,long now){
        if(!world.observations().containsKey(POLICY))return true;
        return world.truth("inventory.pick.ready",now)==WorldModel.Truth.PRESENT
            &&world.truth("inventory.food.reserve55",now)==WorldModel.Truth.PRESENT
            &&world.truth("inventory.torch6",now)==WorldModel.Truth.PRESENT
            &&world.truth("inventory.free6",now)==WorldModel.Truth.PRESENT;
    }
    public static boolean daylightBudget(long time,int returnSteps){
        return daylightBudget(time,returnSteps,false);
    }
    public static boolean daylightBudget(long time,int returnSteps,boolean registeredMine){
        return daylightBudget(time,returnSteps,registeredMine,0);
    }
    /** Only the live, fully lit registered underground prefix receives the
     * calibrated 3-second-per-edge margin. Surface and ordinary edges keep 5 seconds. */
    public static boolean daylightBudget(long time,int returnSteps,boolean registeredMine,int litMineSteps){
        if(returnSteps<0||returnSteps>(registeredMine?MAX_MINE_RETURN_STEPS:MAX_STEPS)||time<0||time>=24000
                ||litMineSteps<0||litMineSteps>returnSteps||!registeredMine&&litMineSteps!=0)return false;
        long day=time>=23000?time-24000:time;
        // Allow one extra reversible edge plus a conservative planning/door margin.
        return day<12000&&day+100L*(returnSteps+1)-40L*litMineSteps+1000<12000;
    }
    /** Bound an entire proposed work approach plus its reverse, not merely
     * the first hop. Keep the existing maximum homeward route and daylight margin. */
    public static int outboundAllowance(long time,int returnSteps){
        return outboundAllowance(time,returnSteps,false);
    }
    public static int outboundAllowance(long time,int returnSteps,boolean registeredMine){
        return outboundAllowance(time,returnSteps,registeredMine,0);
    }
    public static int outboundAllowance(long time,int returnSteps,boolean registeredMine,int litMineSteps){
        if(!daylightBudget(time,returnSteps,registeredMine,litMineSteps))return 0;
        long day=time>=23000?time-24000:time;
        long remaining=12000-day-1000-100L*(returnSteps+1)+40L*litMineSteps-1;
        return (int)Math.max(0,Math.min((registeredMine?MAX_MINE_RETURN_STEPS:MAX_STEPS)-returnSteps,remaining/200));
    }
    /** Recheck a registered chain edge by edge, then prove the remaining
     * surface route within the original total bound. Never return partial proof. */
    public static <T> Route<T> viaVerifiedChain(T origin,Function<T,Optional<T>> previous,
            Function<T,List<T>> neighbors,Predicate<T> shelter,ToIntFunction<T> hint){
        return chain(origin,previous,(a,b)->neighbors.apply(a).contains(b),neighbors,shelter,hint,MAX_STEPS);
    }
    /** Extend only a registered chain; the unregistered surface search keeps its old bound.
     * The caller supplies live reciprocal geometry and lighting verification. */
    public static <T> Route<T> viaVerifiedMineChain(T origin,Function<T,Optional<T>> previous,
            BiPredicate<T,T> clear,Function<T,List<T>> surfaceNeighbors,Predicate<T> shelter,ToIntFunction<T> hint){
        return chain(origin,previous,clear,surfaceNeighbors,shelter,hint,MAX_MINE_RETURN_STEPS);
    }
    private static <T> Route<T> chain(T origin,Function<T,Optional<T>> previous,
            BiPredicate<T,T> clear,Function<T,List<T>> neighbors,Predicate<T> shelter,ToIntFunction<T> hint,int maxSteps){
        var chain=new ArrayList<T>();var seen=new HashSet<T>();T cell=origin;
        seen.add(cell);
        while(!shelter.test(cell)){
            var next=previous.apply(cell);
            if(next.isEmpty())break;
            if(chain.size()>=maxSteps||!seen.add(next.get())
                    ||!clear.test(cell,next.get())
                    ||!clear.test(next.get(),cell))return new Route<>(List.of(),false);
            cell=next.get();chain.add(cell);
        }
        var rest=search(cell,neighbors,shelter,hint,maxSteps-chain.size());
        if(!rest.reachesShelter())return new Route<>(List.of(),false);
        chain.addAll(rest.steps());
        return new Route<>(chain,true);
    }
    /** A new edge requires enough budget to reverse it and still return. */
    public static boolean outboundEdgeAllowed(long time,int returnSteps){
        return outboundAllowance(time,returnSteps)>=1;
    }
    /** Prefer a verified complete route and otherwise only a locally verified,
     * strictly closer first edge. Partial progress is never a departure proof. */
    public static <T> Route<T> search(T origin,Function<T,List<T>> neighbors,Predicate<T> shelter,ToIntFunction<T> hint){
        return search(origin,neighbors,shelter,hint,false,MAX_STEPS);
    }
    /** Retreat may take a detour to a strictly closer loaded waypoint. Never use as departure proof. */
    public static <T> Route<T> retreat(T origin,Function<T,List<T>> neighbors,Predicate<T> shelter,ToIntFunction<T> hint){
        return search(origin,neighbors,shelter,hint,true,MAX_STEPS);
    }
    public static <T> Route<T> search(T origin,Function<T,List<T>> neighbors,Predicate<T> shelter,ToIntFunction<T> hint,int maxSteps){
        return search(origin,neighbors,shelter,hint,false,Math.max(0,Math.min(MAX_STEPS,maxSteps)));
    }
    private static <T> Route<T> search(T origin,Function<T,List<T>> neighbors,Predicate<T> shelter,ToIntFunction<T> hint,boolean retreat,int maxSteps){
        var queue=new PriorityQueue<Node<T>>(Comparator.<Node<T>>comparingLong(n->n.steps()+2L*n.hint()).thenComparingLong(Node::order));
        var distance=new HashMap<T,Integer>();var parents=new HashMap<T,T>();
        int initial=Math.max(0,hint.applyAsInt(origin));long order=0;
        queue.add(new Node<>(origin,0,initial,order++));distance.put(origin,0);
        T best=origin;int bestHint=initial;
        for(int expanded=0;!queue.isEmpty()&&expanded<MAX_EXPANSIONS;){
            var n=queue.remove();
            if(n.steps()!=distance.getOrDefault(n.cell(),Integer.MAX_VALUE))continue;
            expanded++;
            if(shelter.test(n.cell()))return new Route<>(path(origin,n.cell(),parents),true);
            if(n.hint()<bestHint){
                var path=path(origin,n.cell(),parents);
                if(!path.isEmpty()&&(retreat||hint.applyAsInt(path.getFirst())<initial)){best=n.cell();bestHint=n.hint();}
            }
            if(n.steps()>=maxSteps)continue;
            for(var next:neighbors.apply(n.cell())){
                int d=n.steps()+1;
                if(d>=distance.getOrDefault(next,Integer.MAX_VALUE)||distance.size()>=1024&&!distance.containsKey(next))continue;
                distance.put(next,d);parents.put(next,n.cell());
                queue.add(new Node<>(next,d,Math.max(0,hint.applyAsInt(next)),order++));
            }
        }
        // Only one step of partial progress; re-observe before doing anything else.
        var partial=path(origin,best,parents);
        return new Route<>(retreat||partial.isEmpty()?partial:List.of(partial.getFirst()),false);
    }
    private static <T> List<T> path(T origin,T end,Map<T,T> parents){
        var path=new ArrayList<T>();
        for(T cell=end;!cell.equals(origin);cell=parents.get(cell))path.add(cell);
        Collections.reverse(path);return path;
    }
}
