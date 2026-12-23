package com.holovin.vitia.runtime;
import java.util.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
class PrivateRouteEvidenceTest {
    @TempDir Path root;
    @Test void decodeAndPersistOnce()throws Exception{
        var event=new BlockedEdgeEvent(1,100,"north",200);
        String world="a".repeat(64),a="b".repeat(64),b="c".repeat(64);
        var present=new WorldModel.Observation(WorldModel.Truth.PRESENT,200,3000);
        var w=new WorldModel("vitia",1,Map.of(event.fact(),present,"private."+event.fact()+"."+world+"."+a+"."+b,present));
        var s=new BridgeContract.Snapshot(BridgeContract.VERSION,UUID.randomUUID(),w,Set.of(),200);
        var evidence=PrivateRouteEvidence.read(s,201).getFirst();
        Path db=root.resolve("routes.db");
        try(var store=new RouteStore(db)){assertTrue(store.record(evidence,201,10));}
        try(var store=new RouteStore(db)){
            assertFalse(store.record(evidence,202,10));
            assertEquals(1,store.load("vitia",world,10).snapshot().getFirst().count());
        }
        assertTrue(PrivateRouteEvidence.read(s,5200).isEmpty());
    }
}
