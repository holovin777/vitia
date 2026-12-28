package com.holovin.vitia;

import java.nio.file.Path;
import java.util.logging.Logger;

/** Physical capability reporting, Intelligence request authorization and durable activity statistics. */
final class LifePlanner {
    enum Goal { FOOD, HUNT, COOK, FARM, BUILD, WOOD, RENEW, MEMORY, REST, EXPLORE, EVADE, SUPPLY, REPAIR, LANDSCAPE, WORKSHOP, STORAGE, MINE, PEN, EXPAND, HERD, ESTATE }
    private final ExperienceStore experience;
    private Goal active=Goal.EXPLORE;
    private final IntelligenceGateway gateway=new IntelligenceGateway();
    IntelligenceGateway gateway(){return gateway;}
    void attachGoalInbox(GoalInbox inbox){gateway.attachGoalInbox(inbox);}
    void blocked(PhysicalCapabilities.Reason reason){gateway.blocked(reason);}
    void beginTick(){gateway.beginTick();}
    GoalInbox.Request physicalOrder(PhysicalCapabilities sample,double food,double health){return gateway.physicalOrder(sample,food,health);}
    void endTick(){gateway.endTick();}
    boolean directorEnabled(){return gateway.directorEnabled();}
    GoalInbox.Request explorationOffer(boolean available,double food,double health){return gateway.explorationOffer(available,food,health);}
    boolean explorationPending(GoalInbox.Request request){return gateway.explorationPending(request);}
    void explorationResult(GoalInbox.Request request,boolean arrived){gateway.explorationResult(request,arrived);}
    boolean authorized(GoalInbox.Request request){return gateway.authorized(request);}
    void completeMaintenance(GoalInbox.Request request,boolean changed){gateway.completeMaintenance(request,changed);}
    void completeWork(GoalInbox.Request request,int units){gateway.completeWork(request,units);}
    void completeMine(GoalInbox.Request request,int mined){gateway.completeMine(request,mined);}
    void completeOrder(GoalInbox.Request request,boolean handled,double food,int reserve,int logs){gateway.completeOrder(request,handled,food,reserve,logs);}
    private String phase="unknown";
    void observeWorldTime(long time){phase=time<0?"unknown":time>=12000&&time<23000?"night":"day";}

    LifePlanner(Path file,Logger logger){
        experience=new ExperienceStore(file,logger);
    }

    Goal active(){return active;}
    void resetSession(){active=Goal.EXPLORE;}

    void observe(Goal goal,boolean handled,long inventoryChanges){
        experience.observe(goal,handled,inventoryChanges);
        if(handled)active=goal;
    }

    String describe(){
        StringBuilder s=new StringBuilder("Plan: ").append(active).append(" | ").append(phase);
        gateway.describeInto(s);
        experience.describeInto(s);
        return s.toString();
    }

    String describeCore(GoalInbox inbox,long worldTime){
        var intent=inbox==null?java.util.Optional.<com.holovin.vitia.runtime.IntelligenceIntent>empty():inbox.navigationIntent(System.currentTimeMillis());
        StringBuilder s=new StringBuilder("Plan: ").append(intent.map(i->i.goal().name()).orElse("NO_ACTIVE_MAILBOX_REQUEST"))
            .append(" | ").append(worldTime<0?"unknown":worldTime>=12000&&worldTime<23000?"night":"day")
            .append(" | Core exclusive; mailbox=").append(inbox==null?"DISABLED":inbox.status());
        gateway.describeInto(s);
        experience.describeInto(s);
        return s.toString();
    }

    void save(){experience.save();}

}
