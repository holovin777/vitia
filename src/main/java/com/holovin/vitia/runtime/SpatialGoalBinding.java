package com.holovin.vitia.runtime;
import java.util.*;

/** A semantic target is a verified work stand, not the resource block itself. */
public final class SpatialGoalBinding {
    private SpatialGoalBinding(){}
    public enum Place {WORKSHOP,STORAGE,MINE_ENTRANCE}
    public enum Status {NOT_SPATIAL,STALE,UNKNOWN,AMBIGUOUS,BOUND}
    public record Target(UUID session,String character,long revision,long cursor,long issued,
                         IntelligenceIntent.Goal goal,Place place,String world,String cell){
        public Target{
            Objects.requireNonNull(session);Objects.requireNonNull(character);Objects.requireNonNull(goal);Objects.requireNonNull(place);
            if(character.isBlank()||revision<0||cursor<1||issued<1||!id(world)||!id(cell))throw new IllegalArgumentException("target");
        }
    }
    public record Decision(Status status,Optional<Target> target){}
    private static boolean id(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    public static Optional<Place> place(IntelligenceIntent.Goal goal){
        return switch(goal){
            case CRAFT->Optional.of(Place.WORKSHOP);
            case STORE->Optional.of(Place.STORAGE);
            case MINE->Optional.of(Place.MINE_ENTRANCE);
            default->Optional.empty();
        };
    }
    public static Decision bind(BridgeContract.Snapshot snapshot,IntelligenceIntent intent,long now){
        if(!intent.fresh(now)||snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()
                ||now-snapshot.sampledAt()>=3000||snapshot.world().truth("body.alive",now)!=WorldModel.Truth.PRESENT)
            return new Decision(Status.STALE,Optional.empty());
        var place=place(intent.goal());
        if(place.isEmpty())return new Decision(Status.NOT_SPATIAL,Optional.empty());
        String prefix="private.place."+place.get().name()+".";
        var targets=new ArrayList<Target>();
        for(String fact:snapshot.world().facts(now)){
            if(!fact.startsWith(prefix))continue;
            var p=fact.split("\\.");
            if(p.length!=5||!id(p[3])||!id(p[4]))continue;
            targets.add(new Target(snapshot.session(),snapshot.world().character(),snapshot.world().revision(),intent.cursor(),intent.issued(),intent.goal(),place.get(),p[3],p[4]));
        }
        if(targets.size()!=1)return new Decision(targets.isEmpty()?Status.UNKNOWN:Status.AMBIGUOUS,Optional.empty());
        return new Decision(Status.BOUND,Optional.of(targets.getFirst()));
    }
}
