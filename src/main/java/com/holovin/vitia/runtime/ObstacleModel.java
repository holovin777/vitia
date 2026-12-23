package com.holovin.vitia.runtime;
import java.util.*;

/** Pure interpretation of adapter observations, not a movement authorization. */
public final class ObstacleModel {
    private ObstacleModel(){}
    public enum Cause {UNKNOWN,PROTECTED,LAVA,WATER,CLOSED_DOOR,SOLID_BLOCK,UNSUPPORTED_FLOOR,STEEP_DROP,STEEP_ASCENT,NO_RETURN}
    public record Sample(boolean complete,boolean protectedArea,boolean lava,boolean water,
                         boolean closedDoor,boolean solidBlock,boolean supported,
                         int heightDelta,boolean reversible,long observedAt){
        public Sample {if(observedAt<0)throw new IllegalArgumentException("time");}
    }
    public record Assessment(Set<Cause> causes){
        public Assessment {causes=Set.copyOf(causes);}
        public boolean clear(){return causes.isEmpty();}
    }
    public static Assessment assess(Sample s,long now,long ttl){
        Objects.requireNonNull(s);
        if(ttl<=0||now<s.observedAt()||now-s.observedAt()>=ttl||!s.complete())
            return new Assessment(Set.of(Cause.UNKNOWN));
        var causes=EnumSet.noneOf(Cause.class);
        if(s.protectedArea())causes.add(Cause.PROTECTED);
        if(s.lava())causes.add(Cause.LAVA);
        if(s.water())causes.add(Cause.WATER);
        if(s.closedDoor())causes.add(Cause.CLOSED_DOOR);
        if(s.solidBlock())causes.add(Cause.SOLID_BLOCK);
        if(!s.supported())causes.add(Cause.UNSUPPORTED_FLOOR);
        if(s.heightDelta() < -1)causes.add(Cause.STEEP_DROP);
        if(s.heightDelta()>1)causes.add(Cause.STEEP_ASCENT);
        if(!s.reversible())causes.add(Cause.NO_RETURN);
        return new Assessment(causes);
    }
}
