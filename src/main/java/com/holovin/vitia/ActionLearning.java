package com.holovin.vitia;

import java.util.HashMap;
import java.util.Map;

/** Measures ordinary controller effects; no commands or assumptions about task completion. */
final class ActionLearning {
    private final PerceptionOutbox outbox;
    private final Map<String,Long> last=new HashMap<>();
    private static final long INTERVAL=2_000_000_000L;
    ActionLearning(PerceptionOutbox outbox){this.outbox=outbox;}
    boolean enabled(){return outbox.enabled();}
    static boolean supports(LifePlanner.Goal goal){
        return switch(goal){case FOOD,FARM,COOK,HUNT,WOOD -> true;default -> false;};
    }
    void ordinary(LifePlanner.Goal goal,boolean handled,double foodDelta,int reserveDelta,int woodDelta){
        if(!handled||!supports(goal))return;
        if(goal==LifePlanner.Goal.WOOD)
            sample("WOOD","goal:WOOD","SUPPLY",0,Math.min(1,Math.max(0,woodDelta)/16.0));
        else sample(goal.name(),"goal:FOOD","EAT",foodDelta,Math.min(1,Math.max(0,reserveDelta)/12.0));
    }
    void ate(double foodDelta){sample("EAT","goal:FOOD","EAT",foodDelta,0);}
    // Precursor progress is not nutrition; only actual consumption reports a food delta.
    void coreFood(String action,double progress){
        if(("HARVEST".equals(action)||"CRAFT".equals(action))&&Double.isFinite(progress)&&progress>0)
            sample("HARVEST".equals(action)?"FARM":"COOK","goal:FOOD","EAT",0,Math.min(1,progress));
    }
    private void sample(String action,String subject,String goal,double foodDelta,double progress){
        if(!outbox.enabled()||!Double.isFinite(foodDelta)||Math.abs(foodDelta)>20
                ||(foodDelta==0&&progress==0))return;
        long now=System.nanoTime();
        Long previous=last.get(action);
        if(previous!=null&&now-previous<INTERVAL)return;
        if(outbox.actionOutcome(subject,"ordinary:"+action,goal,foodDelta,progress))last.put(action,now);
    }
}
