package com.holovin.vitia.runtime;
import java.util.*;

/** Server-owned, tick-thread-confined arbitration. A lease is not permission to move. */
public final class MovementOwnership {
    public enum Owner {LEGACY,EXTERNAL,SAFETY}
    private NavigationCommand active;
    private boolean safety;
    private UUID session;
    private final Map<UUID,Long> seen=new HashMap<>();
    public Owner owner(){return safety?Owner.SAFETY:active!=null?Owner.EXTERNAL:Owner.LEGACY;}
    public Optional<NavigationCommand> active(){return Optional.ofNullable(active);}
    public NavigationCommand.Admission acquire(NavigationCommand command,BridgeContract.Snapshot live,
                                                IntelligenceIntent intent,long now,boolean legacyBusy){
        Objects.requireNonNull(command);
        if(!Objects.equals(session,live.session())){
            if(active!=null)return NavigationCommand.Admission.BUSY;
            session=live.session();seen.clear();
        }
        seen.entrySet().removeIf(e->e.getValue()<=now);
        var admission=command.admit(live,intent,now,seen.keySet(),safety||legacyBusy||active!=null||seen.size()>=4096);
        if(admission==NavigationCommand.Admission.ACCEPT){
            active=command;seen.put(command.id(),command.deadline());
        }
        return admission;
    }
    /** Safety takes priority, cancels external ownership and never resumes an old command. */
    public Optional<NavigationCommand> safety(boolean required){
        safety=required;
        return required?cancel():Optional.empty();
    }
    public Optional<NavigationCommand> expire(long now){
        return active!=null&&now>=active.deadline()?cancel():Optional.empty();
    }
    public Optional<NavigationCommand> cancel(){
        var old=active;active=null;return Optional.ofNullable(old);
    }
    public boolean finish(UUID id){
        if(active==null||!active.id().equals(id))return false;
        active=null;return true;
    }
}
