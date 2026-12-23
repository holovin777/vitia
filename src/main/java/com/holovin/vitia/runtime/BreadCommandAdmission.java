package com.holovin.vitia.runtime;
import java.util.*;

/** Single server-thread owner. Never replay a command after an uncertain result. */
public final class BreadCommandAdmission {
    private final UUID session;
    private final Map<UUID,Long> seen=new HashMap<>();
    private static final Map<String,ActionPlanner.Action> SKILLS;
    static {
        var skills=new HashMap<String,ActionPlanner.Action>();
        for(var a:InventorySkills.catalog())
            if(a.id().equals(InventorySkills.CRAFT_BREAD)||a.id().equals(InventorySkills.PORTABLE_BREAD))skills.put(a.id(),a);
        SKILLS=Map.copyOf(skills);
    }
    public BreadCommandAdmission(UUID session){this.session=Objects.requireNonNull(session);}
    public BridgeContract.Admission reserve(BridgeContract.Request request,BridgeContract.Snapshot live,long now,boolean busy){
        if(!session.equals(live.session()))return BridgeContract.Admission.SESSION_MISMATCH;
        seen.entrySet().removeIf(e->e.getValue()<=now);
        if(request.command().deadline()>now+3000)return BridgeContract.Admission.EXPIRED;
        var result=BridgeContract.admit(request,live,now,3000,SKILLS,seen.keySet(),busy||seen.size()>=4096);
        if(result==BridgeContract.Admission.ACCEPT)seen.put(request.command().id(),request.command().deadline());
        return result;
    }
}
