package com.holovin.vitia.runtime;
import java.util.*;

/** Directional shadow diagnostics, never a target or physical authorization. */
public final class ObstacleDiagnostics {
    private ObstacleDiagnostics(){}
    public enum Direction {NORTH,EAST,SOUTH,WEST}
    public static ObstacleModel.Assessment read(WorldModel world,Direction direction,long now){
        String prefix="obstacle."+direction.name().toLowerCase(Locale.ROOT)+".";
        var causes=EnumSet.noneOf(ObstacleModel.Cause.class);
        for(var cause:ObstacleModel.Cause.values())
            if(world.truth(prefix+cause.name(),now)==WorldModel.Truth.PRESENT)causes.add(cause);
        boolean clear=world.truth(prefix+"CLEAR",now)==WorldModel.Truth.PRESENT;
        if(causes.contains(ObstacleModel.Cause.UNKNOWN)||(clear&&!causes.isEmpty())||(!clear&&causes.isEmpty()))
            return new ObstacleModel.Assessment(Set.of(ObstacleModel.Cause.UNKNOWN));
        return new ObstacleModel.Assessment(causes);
    }
    public static String describe(BridgeContract.Snapshot snapshot,long now){
        if(snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()||now-snapshot.sampledAt()>=3000
            ||snapshot.world().truth("body.alive",now)!=WorldModel.Truth.PRESENT)return "unavailable";
        var world=snapshot.world();
        var result=new StringJoiner(";");
        for(var direction:Direction.values()){
            var obstacle=read(world,direction,now);
            if(obstacle.causes().contains(ObstacleModel.Cause.PROTECTED)){
                result.add(direction.name()+":POLICY_EXCLUDED:NO_AUTHORIZED_ROUTE");continue;
            }
            // Generic observations are not direction-bound permissions. Do not reuse them here.
            var decision=EngineeringRanker.choose(obstacle,Set.of(),new EngineeringRanker.Policy(2,5,1,3));
            String candidate=decision.alternatives().isEmpty()?"none":decision.alternatives().getFirst().candidate().strategy().name();
            result.add(direction.name()+":"+new TreeSet<>(obstacle.causes())+":"+decision.status()+":"+candidate);
        }
        return result.toString();
    }
}
