package com.holovin.vitia.runtime;
import java.util.*;
import java.sql.SQLException;

/** Remembered landmarks are navigation hypotheses, never current work authorization. */
public final class LandmarkMemory {
    private LandmarkMemory(){}
    public record Entry(String character,String world,SpatialGoalBinding.Place place,String cell,long observedAt){
        public Entry{
            Objects.requireNonNull(character);Objects.requireNonNull(place);
            if(character.isBlank()||!id(world)||!id(cell)||observedAt<0)throw new IllegalArgumentException("landmark");
        }
    }
    private static boolean id(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    public static int consume(BridgeContract.Snapshot snapshot,long now,RouteStore store)throws SQLException{
        if(snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()||now-snapshot.sampledAt()>=3000
                ||snapshot.world().truth("body.alive",now)!=WorldModel.Truth.PRESENT)return 0;
        var entries=new EnumMap<SpatialGoalBinding.Place,List<Entry>>(SpatialGoalBinding.Place.class);
        for(String fact:snapshot.world().facts(now)){
            if(!fact.startsWith("private.place."))continue;
            var p=fact.split("\\.");
            if(p.length!=5||!id(p[3])||!id(p[4]))continue;
            try{
                var place=SpatialGoalBinding.Place.valueOf(p[2]);
                entries.computeIfAbsent(place,k->new ArrayList<>()).add(new Entry(snapshot.world().character(),p[3],place,p[4],snapshot.sampledAt()));
            }catch(IllegalArgumentException ignored){}
        }
        int changed=0;
        for(var list:entries.values())if(list.size()==1&&store.rememberLandmark(list.getFirst()))changed++;
        return changed;
    }
}
