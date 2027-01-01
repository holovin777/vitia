package com.holovin.vitia;

import java.util.UUID;
import com.holovin.vitia.runtime.NavigationCommand;
import com.holovin.vitia.runtime.NavigationFeedback;
import com.holovin.vitia.runtime.HomeReturn;

/** Process-local timing only; no coordinates, disk I/O or permissions. */
final class CoreNavigationMetrics {
    private record Binding(long cursor,long issued,com.holovin.vitia.runtime.IntelligenceIntent.Goal goal) {
        static Binding of(NavigationCommand command){
            // Safety orders use synthetic timestamps; never treat them as strategic work.
            return command.cursor()>=HomeReturn.CURSOR?null:new Binding(command.cursor(),command.issued(),command.goal());
        }
    }
    private static final class Mean {
        long count,total;
        void add(long value){if(value>=0){count++;total+=value;}}
        String value(){return count==0?"N/A":Long.toString(total/count);}
    }
    private UUID active,lastTerminal,unpublished;
    private Binding activeBinding,lastBinding;
    private long start,activeSample,lastEnd=-1,arrived,failed;
    private final Mean movement=new Mean(),gaps=new Mean(),within=new Mean(),between=new Mean(),safety=new Mean(),
        beforeGoalIssued=new Mean(),afterGoalIssued=new Mean(),firstGoalAge=new Mean(),snapshotAge=new Mean(),receiptDelay=new Mean();
    void started(NavigationCommand command,long now,long sampledAt){
        if(command==null||now<0||active!=null)return;
        var binding=Binding.of(command);
        active=command.id();activeBinding=binding;start=now;activeSample=sampledAt;
    }
    private void measureAdmission(){
        var binding=activeBinding;
        long now=start;
        if(lastEnd>=0&&now>=lastEnd){
            long gap=now-lastEnd;
            gaps.add(gap);
            if(binding==null||lastBinding==null)safety.add(gap);
            else if(binding.equals(lastBinding))within.add(gap);
            else {
                between.add(gap);
                // Navigation gaps can include night, other physical work,
                // or no offer. Split at the actual new intent issue time.
                long before=Math.max(0,Math.min(gap,binding.issued()-lastEnd));
                beforeGoalIssued.add(before);afterGoalIssued.add(gap-before);
            }
        }
        if(binding!=null&&!binding.equals(lastBinding))firstGoalAge.add(now-binding.issued());
        snapshotAge.add(now-activeSample);
    }
    void abandoned(UUID id){
        if(id.equals(active)){active=null;activeBinding=null;}
    }
    void finished(UUID id,long now,NavigationFeedback.Outcome outcome){
        if(!id.equals(active)||now<start)return;
        measureAdmission();
        if(outcome==NavigationFeedback.Outcome.ARRIVED){arrived++;movement.add(now-start);}
        else failed++;
        lastEnd=now;lastTerminal=id;unpublished=id;lastBinding=activeBinding;active=null;activeBinding=null;
    }
    void published(UUID id,long now){
        if(id.equals(unpublished)&&id.equals(lastTerminal)&&now>=lastEnd){
            receiptDelay.add(now-lastEnd);unpublished=null;
        }
    }
    String describe(long now){
        return "Core navigation timing (process): arrivals="+arrived+" | other terminal="+failed
            +" | mean verified command ms="+movement.value()
            +" | mean between commands ms="+gaps.value()
            +" | within goal gaps="+within.count+" | mean within goal ms="+within.value()
            +" | between goal gaps="+between.count+" | mean between goals ms="+between.value()
            +" | mean between before issue ms="+beforeGoalIssued.value()+" | mean between after issue ms="+afterGoalIssued.value()
            +" | safety/mixed gaps="+safety.count+" | mean safety/mixed ms="+safety.value()
            +" | first goal admission age ms="+firstGoalAge.value()+" | first goal samples="+firstGoalAge.count
            +" | snapshot age at admission ms="+snapshotAge.value()
            +" | receipt publish delay ms="+receiptDelay.value()+" | published receipts="+receiptDelay.count
            +" | last terminal age ms="+(lastEnd<0||now<lastEnd?"N/A":Long.toString(now-lastEnd));
    }
}
