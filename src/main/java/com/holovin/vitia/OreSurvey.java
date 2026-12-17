package com.holovin.vitia;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Work positions are independent of whether the walk to them is new to the map. */
final class OreSurvey {
    static final int MEMORY_LIMIT=512, WALK_LIMIT=96, STEP_LIMIT=6;
    enum State { PRESENT, MISSING, UNLOADED }
    record Index<C>(Set<C> present,Set<C> missing,int unloaded) {}

    // Only positive evidence from a loaded cell can invalidate a sighting.
    static <C> Index<C> check(Iterable<C> sightings,Function<C,State> inspect){
        Set<C> seen=new LinkedHashSet<>(),present=new LinkedHashSet<>(),missing=new LinkedHashSet<>();
        int unloaded=0;
        for(C cell:sightings){
            if(seen.size()>=MEMORY_LIMIT)break;
            if(!seen.add(cell))continue;
            switch(inspect.apply(cell)){
                case PRESENT -> present.add(cell);
                case MISSING -> missing.add(cell);
                case UNLOADED -> unloaded++;
            }
        }
        return new Index<>(present,missing,unloaded);
    }

    // Only a broad phase. The chosen centre or exposed face still needs an exact ray hit.
    static boolean inRange(double dx,double dy,double dz,double range){
        double centre=dx*dx+dy*dy+dz*dz;
        double longest=Math.max(Math.abs(dx),Math.max(Math.abs(dy),Math.abs(dz)));
        return centre<=range*range||centre-.98*longest+.49*.49<=range*range;
    }
    record Offset(int x,int y,int z) {}
    static final List<Offset> REACH=reach();
    private static List<Offset> reach(){
        var offsets=new ArrayList<Offset>();
        for(int x=-3;x<=3;x++)for(int z=-3;z<=3;z++)for(int y=-2;y<=4;y++)
            if(inRange(x,y+.5-1.62,z,3))offsets.add(new Offset(x,y,z));
        return List.copyOf(offsets);
    }

    static <T> List<T> reachableBatch(List<T> targets,java.util.function.Predicate<T> inReach,
                                      java.util.Comparator<T> priority,int limit){
        return targets.stream().filter(inReach).sorted(priority).limit(Math.max(0,limit)).toList();
    }
    record Walk<C>(List<C> steps,C ore) {}
    private record Node<C>(C cell,int depth) {}
    static <C> Walk<C> approach(C start,Function<C,Iterable<C>> edges,Function<C,C> target){
        var parent=new HashMap<C,C>();
        var queue=new ArrayDeque<Node<C>>();
        parent.put(start,start);
        queue.add(new Node<>(start,0));
        while(!queue.isEmpty()){
            Node<C> n=queue.removeFirst();
            if(n.depth()>0){
                C ore=target.apply(n.cell());
                if(ore!=null){
                    var steps=new ArrayList<C>();
                    for(C c=n.cell();!c.equals(start);c=parent.get(c))steps.add(c);
                    Collections.reverse(steps);
                    return new Walk<>(List.copyOf(steps),ore);
                }
            }
            if(n.depth()>=STEP_LIMIT||parent.size()>=WALK_LIMIT)continue;
            for(C next:edges.apply(n.cell())){
                if(parent.putIfAbsent(next,n.cell())==null)queue.addLast(new Node<>(next,n.depth()+1));
                if(parent.size()>=WALK_LIMIT)break;
            }
        }
        return null;
    }
}
