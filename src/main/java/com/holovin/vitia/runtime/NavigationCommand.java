package com.holovin.vitia.runtime;
import java.util.*;

/** One reversible step, never a remote coordinate or an entire executable path. */
public record NavigationCommand(int protocol,UUID id,UUID session,String character,long revision,
                                long cursor,long issued,IntelligenceIntent.Goal goal,
                                String world,String from,String to,long deadline){
    public static final String SKILL="navigation.step";
    public NavigationCommand{
        Objects.requireNonNull(id);Objects.requireNonNull(session);Objects.requireNonNull(character);Objects.requireNonNull(goal);
        if(character.isBlank()||revision<0||cursor<1||issued<1||deadline<0||!valid(world)||!valid(from)||!valid(to)||from.equals(to))
            throw new IllegalArgumentException("navigation command");
    }
    private static boolean valid(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    public enum Admission {ACCEPT,STALE,WRONG_SCOPE,WRONG_INTENT,FORBIDDEN,BUSY,DUPLICATE,UNVERIFIED}
    /** Authoritative server snapshot and current intent required. ACCEPT still requires live movement checks. */
    public Admission admit(BridgeContract.Snapshot live,IntelligenceIntent intent,long now,Set<UUID> seen,boolean busy){
        if(protocol!=BridgeContract.VERSION||live.protocol()!=protocol||now<live.sampledAt()||now-live.sampledAt()>=3000
                ||now>=deadline||deadline-now>3000||revision!=live.world().revision())return Admission.STALE;
        if(!session.equals(live.session())||!character.equals(live.world().character()))return Admission.WRONG_SCOPE;
        if(!intent.fresh(now)||cursor!=intent.cursor()||issued!=intent.issued()||goal!=intent.goal())return Admission.WRONG_INTENT;
        if(seen.contains(id))return Admission.DUPLICATE;
        if(busy)return Admission.BUSY;
        if((cursor==HomeReturn.CURSOR?!HomeReturn.edgeAllowed(live,this,now):!live.permitted().contains(SKILL))||live.world().truth("body.alive",now)!=WorldModel.Truth.PRESENT
                ||(goal!=IntelligenceIntent.Goal.EAT&&(live.world().truth("body.health.ready",now)!=WorldModel.Truth.PRESENT
                ||live.world().truth("body.food.ready",now)!=WorldModel.Truth.PRESENT)))return Admission.FORBIDDEN;
        if(cursor!=HomeReturn.CURSOR&&goal!=IntelligenceIntent.Goal.MINE
                &&!ExpeditionSafety.ordinaryEdgeAllowed(live.world(),world,from,to,now))return Admission.FORBIDDEN;
        if(goal==IntelligenceIntent.Goal.MINE&&(!ExpeditionSafety.mineReady(live.world(),now)||!ExpeditionSafety.mineEdgeAllowed(live.world(),world,from,to,now)))return Admission.FORBIDDEN;
        if(goal==IntelligenceIntent.Goal.CRAFT&&live.world().truth("inventory.food.reserve30",now)==WorldModel.Truth.ABSENT
                &&!PreparationAccess.edgeAllowed(live.world(),world,from,to,now))return Admission.FORBIDDEN;
        if(cursor!=HomeReturn.CURSOR&&goal!=IntelligenceIntent.Goal.EAT&&!ExpeditionSafety.allowed(live.world(),world,from,to,now))return Admission.FORBIDDEN;
        return RouteRevalidation.read(live,now).stream().anyMatch(e->world.equals(e.world())&&from.equals(e.edge().from())&&to.equals(e.edge().to()))
                ?Admission.ACCEPT:Admission.UNVERIFIED;
    }
    public static Optional<NavigationCommand> propose(BridgeContract.Snapshot snapshot,IntelligenceIntent intent,
                                                      SpatialMissionPlanner.Decision plan,long now){
        if(plan.status()!=SpatialMissionPlanner.Status.ROUTE_HYPOTHESIS||plan.steps().isEmpty()||!intent.fresh(now))return Optional.empty();
        var clear=RouteRevalidation.read(snapshot,now);
        if(clear.isEmpty())return Optional.empty();
        var first=clear.getFirst();
        if(clear.stream().anyMatch(e->!first.world().equals(e.world())||!first.edge().from().equals(e.edge().from())))return Optional.empty();
        return clear.stream().filter(e->e.edge().to().equals(plan.steps().getFirst())).findFirst().map(e->
                new NavigationCommand(BridgeContract.VERSION,UUID.randomUUID(),snapshot.session(),snapshot.world().character(),
                        snapshot.world().revision(),intent.cursor(),intent.issued(),intent.goal(),e.world(),e.edge().from(),e.edge().to(),Math.addExact(now,2000)));
    }
}

