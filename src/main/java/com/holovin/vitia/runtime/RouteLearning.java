package com.holovin.vitia.runtime;
import java.sql.SQLException;

public final class RouteLearning {
    private RouteLearning(){}
    public enum Status {WAITING,RECORDED,ALREADY_SEEN,REVALIDATED}
    public static Status consume(BridgeContract.Snapshot snapshot,long now,RouteStore store)throws SQLException{
        var evidence=PrivateRouteEvidence.read(snapshot,now);
        var status=evidence.isEmpty()?Status.WAITING:store.record(evidence.getFirst(),now,20000)?Status.RECORDED:Status.ALREADY_SEEN;
        boolean released=false;
        for(var clear:RouteRevalidation.read(snapshot,now))released|=store.revalidate(clear,now);
        return released?Status.REVALIDATED:status;
    }
}
