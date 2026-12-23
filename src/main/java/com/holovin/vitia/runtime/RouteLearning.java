package com.holovin.vitia.runtime;
import java.sql.SQLException;

public final class RouteLearning {
    private RouteLearning(){}
    public enum Status {WAITING,RECORDED,ALREADY_SEEN}
    public static Status consume(BridgeContract.Snapshot snapshot,long now,RouteStore store)throws SQLException{
        var evidence=PrivateRouteEvidence.read(snapshot,now);
        if(evidence.isEmpty())return Status.WAITING;
        return store.record(evidence.getFirst(),now,20000)?Status.RECORDED:Status.ALREADY_SEEN;
    }
}
