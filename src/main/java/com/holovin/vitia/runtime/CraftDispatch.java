package com.holovin.vitia.runtime;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.*;

/** Reserve before sending; never replay an uncertain command. */
public final class CraftDispatch {
    private final CraftJournal journal;
    private final CraftFeedbackMailbox mailbox;
    private final Path socket;
    public CraftDispatch(CraftJournal journal,CraftFeedbackMailbox mailbox,Path socket){
        this.journal=journal;this.mailbox=mailbox;this.socket=socket;
    }
    public SkillLibrary learnedSkills(String character)throws SQLException,IOException{
        return journal.learnedSkills(character);
    }
    public String reconcile(BridgeContract.Snapshot snapshot,long now)throws SQLException,IOException{
        var pending=journal.pending(snapshot.world().character());
        if(pending.isEmpty())return "IDLE";
        var request=pending.get();
        var receipt=mailbox.read(request);
        if(receipt.isPresent()&&journal.resolve(receipt.get(),now)){
            mailbox.acknowledge(request,receipt.get());return receipt.get().result().name();
        }
        if(journal.reconcileSession(snapshot,now))return request.session().equals(snapshot.session())?"DELIVERY_UNKNOWN":"SESSION_LOST_UNKNOWN";
        return now>=request.command().deadline()?"RECONCILE":"WAITING";
    }
    public String dispatch(BridgeContract.Snapshot snapshot,ShadowRuntime.Assessment plan,long now)throws SQLException,IOException{
        if(!reconcile(snapshot,now).equals("IDLE"))return "WAITING";
        if(!Set.of("FOOD_DOOR","FOOD_READY","FOOD_HARVEST","FOOD_STORAGE","FOOD_PROVISION","CAPACITY_PREPARATION","READY","INTENT_READY").contains(plan.status())||plan.hypotheticalSteps().isEmpty())return "IDLE";
        String skill=plan.hypotheticalSteps().getFirst();
        var skills=new HashMap<String,ActionPlanner.Action>();
        for(var a:InventorySkills.catalog())if(InventorySkills.executableSkills().contains(a.id()))skills.put(a.id(),a);
        if(!skills.containsKey(skill))return "IDLE";
        var command=new ActionExecutor.Command(UUID.randomUUID(),snapshot.world().character(),snapshot.world().revision(),skill,now+InventorySkills.executionWindow(skill));
        var request=new BridgeContract.Request(BridgeContract.VERSION,snapshot.session(),command);
        if(BridgeContract.admit(request,snapshot,now,3000,skills,Set.of(),false)!=BridgeContract.Admission.ACCEPT)return "FORBIDDEN";
        if(!journal.reserve(request,now))return "WAITING";
        var result=NavigationIpcClient.send(socket,request,1000);
        journal.resolveUnsent(request,result);
        return result.name();
    }
}

