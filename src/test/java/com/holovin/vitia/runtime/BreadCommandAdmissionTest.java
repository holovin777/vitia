package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class BreadCommandAdmissionTest {
    @Test void admitsOnceAndRejectsDuplicate(){
        UUID session=UUID.randomUUID();
        var facts=new HashMap<String,WorldModel.Observation>();
        for(String key:List.of("inventory.wheat3","inventory.bread_room","workbench.access"))
            facts.put(key,new WorldModel.Observation(WorldModel.Truth.PRESENT,100,3000));
        var live=new BridgeContract.Snapshot(1,session,new WorldModel("vitia",1,facts),Set.of(InventorySkills.CRAFT_BREAD),100);
        var command=new ActionExecutor.Command(UUID.randomUUID(),"vitia",1,InventorySkills.CRAFT_BREAD,2000);
        var request=new BridgeContract.Request(1,session,command);
        var gate=new BreadCommandAdmission(session);
        assertEquals(BridgeContract.Admission.ACCEPT,gate.reserve(request,live,101,false));
        assertEquals(BridgeContract.Admission.DUPLICATE,gate.reserve(request,live,102,false));
        assertEquals(BridgeContract.Admission.SESSION_MISMATCH,new BreadCommandAdmission(UUID.randomUUID()).reserve(request,live,102,false));
        assertEquals(BridgeContract.Admission.EXPIRED,gate.reserve(request,live,2000,false));
    }
}
