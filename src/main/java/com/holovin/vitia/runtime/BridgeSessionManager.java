package com.holovin.vitia.runtime;

import java.util.*;

/** Server-owned session state. Keep this instance across transport reconnects.
 * All admission and physical dispatch must additionally be serialized on the Paper thread.
 */
public final class BridgeSessionManager {
    public record Reservation(BridgeContract.Admission admission, Optional<ActionExecutor.Receipt> previous) {}
    private final String character;
    private final int capacity;
    private UUID session=UUID.randomUUID();
    private ActionExecutor.Command pending;
    private final Map<UUID,ActionExecutor.Receipt> completed=new HashMap<>();
    public BridgeSessionManager(String character,int capacity) {
        if(character==null||character.isBlank()||capacity<1||capacity>100000)throw new IllegalArgumentException("session configuration");
        this.character=character;this.capacity=capacity;
    }
    public synchronized UUID session(){return session;}
    public synchronized Optional<ActionExecutor.Command> pending(){return Optional.ofNullable(pending);}
    /** A reconnect does not cancel an in-flight physical action or erase its receipt. */
    public synchronized BridgeContract.Snapshot snapshot(WorldModel world,Set<String> permitted,long now){
        if(!character.equals(world.character()))throw new IllegalArgumentException("character mismatch");
        return new BridgeContract.Snapshot(BridgeContract.VERSION,session,world,permitted,now);
    }
    public synchronized Reservation reserve(BridgeContract.Request request,BridgeContract.Snapshot live,long now,long maxAge,
                                             Map<String,ActionPlanner.Action> trustedSkills){
        if(!session.equals(live.session())||!session.equals(request.session()))
            return new Reservation(BridgeContract.Admission.SESSION_MISMATCH,Optional.empty());
        if(!character.equals(live.world().character())||!character.equals(request.command().character()))
            return new Reservation(BridgeContract.Admission.CHARACTER_MISMATCH,Optional.empty());
        if(request.protocol()!=BridgeContract.VERSION||live.protocol()!=BridgeContract.VERSION)
            return new Reservation(BridgeContract.Admission.VERSION_MISMATCH,Optional.empty());
        var previous=completed.get(request.command().id());
        if(previous!=null)return new Reservation(BridgeContract.Admission.DUPLICATE,Optional.of(previous));
        var admission=BridgeContract.admit(request,live,now,maxAge,trustedSkills,completed.keySet(),pending!=null||completed.size()>=capacity);
        if(admission==BridgeContract.Admission.ACCEPT)pending=request.command();
        return new Reservation(admission,Optional.empty());
    }
    /** Called only by the authoritative adapter after physical completion or confirmed cancellation. */
    public synchronized boolean finish(ActionExecutor.Receipt receipt){
        if(pending==null||!pending.id().equals(receipt.id())||!character.equals(receipt.character())||receipt.outcome()==null)return false;
        completed.put(receipt.id(),receipt);pending=null;return true;
    }
    /** Rotate only when no physical action remains unresolved. Old requests become invalid. */
    public synchronized boolean rotate(){
        if(pending!=null)return false;
        session=UUID.randomUUID();completed.clear();return true;
    }
}
