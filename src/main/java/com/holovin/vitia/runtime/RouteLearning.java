package com.holovin.vitia.runtime;
import java.sql.SQLException;

public final class RouteLearning {
    private RouteLearning(){}
    public enum Status {WAITING,RECORDED,ALREADY_SEEN,REVALIDATED,TOPOLOGY_UPDATED}
    public static Status consume(BridgeContract.Snapshot snapshot,long now,RouteStore store)throws SQLException{
        var evidence=PrivateRouteEvidence.read(snapshot,now);
        var status=evidence.isEmpty()?Status.WAITING:store.record(evidence.getFirst(),now,20000)?Status.RECORDED:Status.ALREADY_SEEN;
        boolean released=false,learned=false;
        for(var clear:RouteRevalidation.read(snapshot,now)){
            released|=store.revalidate(clear,now);
            learned|=store.observeTopology(clear,now);
        }
        return released?Status.REVALIDATED:status!=Status.WAITING?status:learned?Status.TOPOLOGY_UPDATED:status;
    }
}
