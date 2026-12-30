package com.holovin.vitia;

import java.util.UUID;
import com.holovin.vitia.runtime.NavigationFeedback;

/** Bounded, process-local mobility measurements; no coordinates, disk I/O or permissions. */
final class CoreNavigationMetrics {
    private UUID active;
    private long start,lastEnd=-1,arrived,failed,arrivalMs,gaps,gapMs;
    void started(UUID id,long now){
        if(id==null||now<0)return;
        if(lastEnd>=0&&now>=lastEnd){gaps++;gapMs+=now-lastEnd;}
        active=id;start=now;
    }
    void finished(UUID id,long now,NavigationFeedback.Outcome outcome){
        if(!id.equals(active)||now<start)return;
        if(outcome==NavigationFeedback.Outcome.ARRIVED){arrived++;arrivalMs+=now-start;}
        else failed++;
        lastEnd=now;active=null;
    }
    String describe(long now){
        return "Core navigation timing (process): arrivals="+arrived+" | other terminal="+failed
            +" | mean verified command ms="+(arrived==0?"N/A":Long.toString(arrivalMs/arrived))
            +" | mean between commands ms="+(gaps==0?"N/A":Long.toString(gapMs/gaps))
            +" | last terminal age ms="+(lastEnd<0||now<lastEnd?"N/A":Long.toString(now-lastEnd));
    }
}
