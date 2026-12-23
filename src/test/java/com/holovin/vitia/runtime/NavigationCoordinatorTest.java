package com.holovin.vitia.runtime;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NavigationCoordinatorTest {
    private NavigationCommand command(){
        return new NavigationCommand(BridgeContract.VERSION,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,2,100,
                IntelligenceIntent.Goal.CRAFT,"a".repeat(64),"b".repeat(64),"c".repeat(64),2100);
    }
    @Test void uncertainDeliveryCannotTriggerAnotherCommand(){
        var n=new NavigationCoordinator();var c=command();
        assertTrue(n.begin(c,110));
        n.delivery(NavigationIpcClient.Result.DELIVERY_UNKNOWN);
        assertEquals(NavigationCoordinator.Status.RECONCILE,n.status());
        assertFalse(n.begin(command(),120));
        assertFalse(n.accept(NavigationFeedback.measure(command(),130,false,c.world(),c.to()),140));
        assertFalse(n.accept(NavigationFeedback.measure(c,105,false,c.world(),c.to()),140));
        assertTrue(n.accept(NavigationFeedback.measure(c,130,false,c.world(),c.to()),140));
        assertEquals(NavigationCoordinator.Status.IDLE,n.status());
    }
    @Test void timeoutRequiresExplicitReconciliation(){
        var n=new NavigationCoordinator();var c=command();
        assertTrue(n.begin(c,110));n.delivery(NavigationIpcClient.Result.SENT_UNCONFIRMED);
        n.tick(2100);assertEquals(NavigationCoordinator.Status.RECONCILE,n.status());
        assertFalse(n.reconciled(UUID.randomUUID()));assertTrue(n.reconciled(c.id()));
        assertEquals(NavigationCoordinator.Status.IDLE,n.status());
    }
}
