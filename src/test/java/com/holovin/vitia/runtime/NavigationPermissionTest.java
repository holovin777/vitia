package com.holovin.vitia.runtime;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class NavigationPermissionTest {
    @Test void missingContextNeverGrantsPermission(){
        assertTrue(NavigationPermission.evaluate(true,true,true,null,1000).isEmpty());
    }
    @Test void missingEvidenceNeverGrantsPermission(){
        var snapshot=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),
            new WorldModel("vitia",1,Map.of()),Set.of(),1000);
        assertTrue(NavigationPermission.evaluate(true,true,true,snapshot,1000).isEmpty());
    }
}
