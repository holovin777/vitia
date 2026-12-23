package com.holovin.vitia.runtime;
import java.util.*;

/** Runtime-side state machine. No automatic replay, no Paper dependencies. */
public final class NavigationCoordinator {
    public enum Status {IDLE,WAITING,RECONCILE}
    private NavigationCommand pending;
    private long sentAt;
    private boolean reconcile;
    public Status status(){return reconcile?Status.RECONCILE:pending==null?Status.IDLE:Status.WAITING;}
    public Optional<NavigationCommand> pending(){return Optional.ofNullable(pending);}
    public boolean begin(NavigationCommand command,long now){
        Objects.requireNonNull(command);
        if(status()!=Status.IDLE||now<command.issued()||now>=command.deadline())return false;
        pending=command;sentAt=now;return true;
    }
    public void delivery(NavigationIpcClient.Result result){
        if(pending==null)return;
        if(result==NavigationIpcClient.Result.UNAVAILABLE||result==NavigationIpcClient.Result.EXPIRED)pending=null;
        else if(result==NavigationIpcClient.Result.DELIVERY_UNKNOWN)reconcile=true;
    }
    public void tick(long now){
        if(pending!=null&&now>=pending.deadline())reconcile=true;
    }
    public boolean accept(NavigationFeedback feedback,long now){
        if(pending==null||!feedback.matches(pending)||feedback.observedAt()<sentAt||feedback.observedAt()>now)return false;
        pending=null;reconcile=false;return true;
    }
    /** Caller must independently establish that the previous command cannot still execute. */
    public boolean reconciled(UUID commandId){
        if(!reconcile||pending==null||!pending.id().equals(commandId))return false;
        pending=null;reconcile=false;return true;
    }
}
