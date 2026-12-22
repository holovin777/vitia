package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.runtime.BridgeContract.Admission.*;
class BridgeSessionManagerTest {
    private final BridgeSessionManager manager=new BridgeSessionManager("vitia",1);
    private final WorldModel world=WorldModel.empty("vitia");
    private final ActionPlanner.Action skill=new ActionPlanner.Action("observe",Set.of(),Set.of("seen"),Set.of(),1);
    private BridgeContract.Snapshot snapshot(){return manager.snapshot(world,Set.of("observe"),1);}
    private BridgeContract.Request request(){return new BridgeContract.Request(1,manager.session(),new ActionExecutor.Command(UUID.randomUUID(),"vitia",0,"observe",100));}
    private BridgeSessionManager.Reservation reserve(BridgeContract.Request r){return manager.reserve(r,snapshot(),2,20,Map.of("observe",skill));}
    private ActionExecutor.Receipt receipt(BridgeContract.Request r){return new ActionExecutor.Receipt(r.command().id(),"vitia",SkillLibrary.Outcome.VERIFIED_SUCCESS);}
    @Test void reconnectDoesNotForgetPending(){
        var r=request();assertEquals(ACCEPT,reserve(r).admission());
        assertEquals(BUSY,reserve(request()).admission());
        assertFalse(manager.rotate());assertEquals(r.command(),manager.pending().orElseThrow());
    }
    @Test void replaysReceiptWithoutExecutingAgain(){
        var r=request();reserve(r);var result=receipt(r);
        assertTrue(manager.finish(result));assertFalse(manager.finish(result));
        var replay=reserve(r);assertEquals(DUPLICATE,replay.admission());assertEquals(result,replay.previous().orElseThrow());
    }
    @Test void capacityRequiresSafeRotation(){
        var r=request();reserve(r);manager.finish(receipt(r));
        assertEquals(BUSY,reserve(request()).admission());
        assertTrue(manager.rotate());assertEquals(SESSION_MISMATCH,reserve(r).admission());
        assertEquals(ACCEPT,reserve(request()).admission());
    }
    @Test void wrongReceiptCannotReleaseReservation(){
        var r=request();reserve(r);
        assertFalse(manager.finish(receipt(request())));
        assertFalse(manager.finish(new ActionExecutor.Receipt(r.command().id(),"mira",SkillLibrary.Outcome.VERIFIED_FAILURE)));
        assertTrue(manager.pending().isPresent());
    }
}
