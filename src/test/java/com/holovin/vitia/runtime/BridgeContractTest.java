package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.runtime.BridgeContract.Admission.*;
class BridgeContractTest {
    private final UUID session=UUID.randomUUID(),id=UUID.randomUUID();
    private final ActionPlanner.Action skill=new ActionPlanner.Action("craft",Set.of("iron"),Set.of("pick"),Set.of("iron"),1);
    private final WorldModel world=WorldModel.empty("vitia").update(1,Map.of("iron",new WorldModel.Observation(WorldModel.Truth.PRESENT,0,100)));
    private BridgeContract.Snapshot snapshot(Set<String> allowed) { return new BridgeContract.Snapshot(1,session,world,allowed,0); }
    private BridgeContract.Request request(int version,UUID s,String character,long revision) {
        return new BridgeContract.Request(version,s,new ActionExecutor.Command(id,character,revision,"craft",50));
    }
    private BridgeContract.Request valid() { return request(1,session,"vitia",1); }
    private BridgeContract.Admission admit(BridgeContract.Request r,BridgeContract.Snapshot s,long now,Set<UUID> seen,boolean busy) {
        return BridgeContract.admit(r,s,now,100,Map.of("craft",skill),seen,busy);
    }
    @Test void acceptsOnlyCurrentAuthorizedCommand() {
        assertEquals(ACCEPT,admit(valid(),snapshot(Set.of("craft")),1,Set.of(),false));
        assertEquals(FORBIDDEN,admit(valid(),snapshot(Set.of()),1,Set.of(),false));
        assertEquals(STALE_REVISION,admit(request(1,session,"vitia",0),snapshot(Set.of("craft")),1,Set.of(),false));
    }
    @Test void isolatesSessionsAndCharacters() {
        var s=snapshot(Set.of("craft"));
        assertEquals(VERSION_MISMATCH,admit(request(2,session,"vitia",1),s,1,Set.of(),false));
        assertEquals(SESSION_MISMATCH,admit(request(1,UUID.randomUUID(),"vitia",1),s,1,Set.of(),false));
        assertEquals(CHARACTER_MISMATCH,admit(request(1,session,"mira",1),s,1,Set.of(),false));
    }
    @Test void rejectsDuplicateBusyAndExpired() {
        var s=snapshot(Set.of("craft"));
        assertEquals(DUPLICATE,admit(valid(),s,1,Set.of(id),false));
        assertEquals(BUSY,admit(valid(),s,1,Set.of(),true));
        assertEquals(EXPIRED,admit(valid(),s,50,Set.of(),false));
        assertEquals(STALE_SNAPSHOT,admit(valid(),s,100,Set.of(),false));
    }
    @Test void rejectsMissingFactsAndUnknownSkills() {
        var s=new BridgeContract.Snapshot(1,session,WorldModel.empty("vitia").update(1,Map.of()),Set.of("craft"),0);
        assertEquals(MISSING_FACT,admit(valid(),s,1,Set.of(),false));
        assertEquals(UNKNOWN_SKILL,BridgeContract.admit(valid(),snapshot(Set.of("craft")),1,100,Map.of(),Set.of(),false));
    }
}
