package com.holovin.vitia.runtime;
import java.util.*;

/** A route producer must explicitly identify the blocked next edge. Never infer it from nearby obstacles. */
public final class MissionObstacle {
    private MissionObstacle(){}
    public record Binding(UUID session,String character,long revision,long cursor,long issued,
                          IntelligenceIntent.Goal goal,ObstacleDiagnostics.Direction direction){
        public Binding {Objects.requireNonNull(session);Objects.requireNonNull(character);Objects.requireNonNull(goal);Objects.requireNonNull(direction);}
    }
    public enum Status {UNBOUND,STALE,UNKNOWN,CLEAR,BLOCKED}
    public record Assessment(Status status,Optional<ObstacleDiagnostics.Direction> direction,
                             List<EngineeringComposer.Plan> hypotheses){
        public Assessment {hypotheses=List.copyOf(hypotheses);}
    }
    public static Optional<Binding> readBinding(BridgeContract.Snapshot snapshot,IntelligenceIntent intent,long now){
        if(!intent.fresh(now)||intent.goal()!=IntelligenceIntent.Goal.EXPLORE)return Optional.empty();
        String prefix="mission.edge."+intent.goal().name()+"."+intent.cursor()+"."+intent.issued()+".";
        var directions=Arrays.stream(ObstacleDiagnostics.Direction.values())
            .filter(d->snapshot.world().truth(prefix+d.name().toLowerCase(Locale.ROOT),now)==WorldModel.Truth.PRESENT).toList();
        if(directions.size()!=1)return Optional.empty();
        return Optional.of(new Binding(snapshot.session(),snapshot.world().character(),snapshot.world().revision(),intent.cursor(),intent.issued(),intent.goal(),directions.getFirst()));
    }
    public static Assessment assess(BridgeContract.Snapshot snapshot,IntelligenceIntent intent,
                                    Optional<Binding> binding,long now,EngineeringRanker.Policy policy){
        if(snapshot.protocol()!=BridgeContract.VERSION||now<snapshot.sampledAt()||now-snapshot.sampledAt()>=3000
                ||!intent.fresh(now)||snapshot.world().truth("body.alive",now)!=WorldModel.Truth.PRESENT)
            return empty(Status.STALE);
        if(binding.isEmpty())return empty(Status.UNBOUND);
        var b=binding.get();
        if(!b.session().equals(snapshot.session())||!b.character().equals(snapshot.world().character())
                ||b.revision()!=snapshot.world().revision()||b.cursor()!=intent.cursor()||b.issued()!=intent.issued()||b.goal()!=intent.goal())
            return empty(Status.STALE);
        var obstacle=ObstacleDiagnostics.read(snapshot.world(),b.direction(),now);
        var direction=Optional.of(b.direction());
        if(obstacle.causes().contains(ObstacleModel.Cause.UNKNOWN))return new Assessment(Status.UNKNOWN,direction,List.of());
        if(obstacle.clear())return new Assessment(Status.CLEAR,direction,List.of());
        // No global facts can establish permissions for this specific edge.
        return new Assessment(Status.BLOCKED,direction,EngineeringComposer.compose(obstacle,Set.of(),policy));
    }
    private static Assessment empty(Status status){return new Assessment(status,Optional.empty(),List.of());}
}
