package com.holovin.vitia;

/** Mailbox authorization and physical feedback only. */
final class IntelligenceGateway {
    private GoalInbox goalInbox;
    void attachGoalInbox(GoalInbox inbox){goalInbox=inbox;}
    private java.util.Set<GoalInbox.Intent> tickOffers;
    private int directorSurveyArrivals,directorSurveyFailures;
    private PhysicalCapabilities physical=new PhysicalCapabilities(PhysicalCapabilities.Reason.CONTROLLER_BUSY);
    void blocked(PhysicalCapabilities.Reason reason){
        physical=new PhysicalCapabilities(reason);
        if(tickOffers!=null)tickOffers=java.util.Set.of();
    }
    void beginTick(){
        tickOffers=java.util.Set.of();
        blocked(PhysicalCapabilities.Reason.SAFETY);
    }
    GoalInbox.Request physicalOrder(PhysicalCapabilities sample,double food,double health){
        if(!directorEnabled()){blocked(PhysicalCapabilities.Reason.MAILBOX_OFF);return null;}
        physical=sample;
        var choices=sample.offers();
        offer(choices);
        return goalInbox.eligiblePhysical(choices,food,health);
    }
    void endTick(){
        if(goalInbox!=null&&tickOffers!=null)goalInbox.capabilities(tickOffers,physical);
        tickOffers=null;
    }
    private void offer(java.util.Set<GoalInbox.Intent> choices){
        if(tickOffers!=null)tickOffers=java.util.Set.copyOf(choices);
        else if(goalInbox!=null)goalInbox.capabilities(choices);
    }
    boolean directorEnabled(){return goalInbox!=null&&goalInbox.directorEnabled();}
    GoalInbox.Request explorationOffer(boolean available,double food,double health){
        // This is a separate, verified idle/standby opportunity, not a rank hint.
        offer(available&&directorEnabled()?java.util.Set.of(GoalInbox.Intent.EXPLORE):java.util.Set.of());
        if(!available||!directorEnabled())return null;
        var r=goalInbox.eligible(true,false,food,health,false);
        return r!=null&&r.intent()==GoalInbox.Intent.EXPLORE?r:null;
    }
    boolean explorationPending(GoalInbox.Request request){
        return directorEnabled()&&goalInbox.isPending(request);
    }
    void explorationResult(GoalInbox.Request request,boolean arrived){
        if(!explorationPending(request))return;
        goalInbox.finish(request,arrived?"HANDLED":"PROBED",0,0);
        if(arrived)directorSurveyArrivals++;else directorSurveyFailures++;
    }
    boolean authorized(GoalInbox.Request request){
        return directorEnabled()&&goalInbox.isPending(request);
    }
    void completeMaintenance(GoalInbox.Request request,boolean changed){if(authorized(request))goalInbox.finishMaintenance(request,changed);}
    void completeWork(GoalInbox.Request request,int units){if(authorized(request))goalInbox.finishWork(request,units);}
    void completeMine(GoalInbox.Request request,int mined){if(authorized(request))goalInbox.finishMine(request,mined);}
    void completeOrder(GoalInbox.Request request,boolean handled,double food,int reserve,int logs){
        goalInbox.finish(request,handled?"HANDLED":"PROBED",handled?food:0,handled?reserve:0,handled?logs:0);
    }
    void describeInto(StringBuilder s){
        s.append("\nPhysical capabilities: ").append(goalInbox==null?physical.summary():goalInbox.physicalStatus());
        if(goalInbox!=null)s.append("\nIntelligence director: ").append(directorEnabled()?"INTELLIGENCE ONLY":"INTELLIGENCE ONLY (waiting)").append(" | Survey arrivals: ").append(directorSurveyArrivals).append(" | Survey interrupted: ").append(directorSurveyFailures);
    }
}
