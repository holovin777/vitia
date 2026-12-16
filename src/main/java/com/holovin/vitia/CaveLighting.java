package com.holovin.vitia;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.function.Function;

/** Short light paths from a dark cell. The caller separately verifies sight from the eye. */
final class CaveLighting {
    enum Space { BLOCKED, PASSAGE, AIR, COVER }
    record Offset(int x,int y,int z) {}
    private record Visit(Offset offset,int distance) {}
    static final Offset ORIGIN=new Offset(0,0,0);
    private static final int[][] FACES={{1,0,0},{-1,0,0},{0,0,1},{0,0,-1},{0,1,0},{0,-1,0}};
    private static final int RANGE=3;

    // A passable cell (e.g. a rail) can transmit light without being ours to replace.
    static Space space(String material,boolean air,boolean dry,boolean passable,boolean replaceable){
        if(!dry||!passable)return Space.BLOCKED;
        if(air)return Space.AIR;
        if(!replaceable)return Space.PASSAGE;
        return switch(material){
            case "SCULK_VEIN","GLOW_LICHEN","SHORT_GRASS","SHORT_DRY_GRASS","FERN","DEAD_BUSH" -> Space.COVER;
            default -> Space.PASSAGE;
        };
    }

    // At most 63 cells in a radius-three octahedron. Evaluate each candidate once.
    // Prefer a supported empty slot over displacing even replaceable surface cover.
    static <T> T find(Function<Offset,Space> space,Function<Offset,T> mount){
        var seen=new HashSet<Offset>();
        var pending=new ArrayDeque<Visit>();
        var cover=new ArrayList<Offset>();
        seen.add(ORIGIN);
        pending.add(new Visit(ORIGIN,0));
        while(!pending.isEmpty()){
            Visit v=pending.removeFirst();
            Offset o=v.offset();
            Space kind=space.apply(o);
            if(kind==Space.BLOCKED)continue;
            if(kind==Space.AIR){
                T result=mount.apply(o);
                if(result!=null)return result;
            }else if(kind==Space.COVER)cover.add(o);
            if(v.distance()==RANGE)continue;
            for(int[] d:FACES){
                Offset next=new Offset(o.x()+d[0],o.y()+d[1],o.z()+d[2]);
                if(seen.add(next))pending.addLast(new Visit(next,v.distance()+1));
            }
        }
        for(Offset o:cover){
            T result=mount.apply(o);
            if(result!=null)return result;
        }
        return null;
    }

    static boolean canSpend(int torches,boolean optional){
        return torches>(optional?5:0);
    }
}
