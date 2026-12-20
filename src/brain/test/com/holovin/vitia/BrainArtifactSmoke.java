package com.holovin.vitia;

import com.holovin.vitia.api.BrainSituation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Comparator;

/** Exercise the exact packaged module with the same loader used in production. */
public final class BrainArtifactSmoke {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("brain-artifact-smoke-");
        try {
            String version = args[1];
            Files.copy(Path.of(args[0]),directory.resolve("vitia-brain-"+version+".jar"));
            BrainHost host = new BrainHost(directory);
            check(host.begin(version),"begin module");
            host.stage(version);
            check(host.commitPending().contains("active"),"activate packaged module");
            check(host.describe().contains("Brain situations: 432"),"all contexts compiled");
            check(host.describe().contains("Brain module API: 4"),"API 4 module");
            var all = BrainSituation.all();
            for(var context : all) {
                host.select(context);
                var policy=host.decisions();
                var projects=new HashSet<Integer>();
                for(int i=0;i<6;i++)projects.add(policy.projectAfter(-1,i));
                check(projects.size()==6,"project permutation");
                check(host.adjust("FOOD",180)==180,"emergency goal unchanged");
                check(host.adjust("MINE",120)==120,"high priority goal unchanged");
                check(policy.value(BrainDecisions.Parameter.DEEP_MINE_RESERVE)>=55,"core reserve floor");
                check(BrainWork.validate(host.work()) == host.work(),"valid domain plan");
            }
            host.select(BrainSituation.DEFAULT);
            check(host.decisions().value(BrainDecisions.Parameter.DEEP_MINE_RESERVE)==55,"prepared miner reserve");
            check(host.adjust("MINE",80)==88,"prepared miner preference");
            check(host.work().mineEntranceScanBatch()==36,"prepared survey budget");
            check(host.work().explorationVisitWeight()==8,"navigation preference");
            host.select(BrainSituation.from(20,18,60,25,1000,4,0));
            check(host.decisions().value(BrainDecisions.Parameter.PROJECT_STALL_SECONDS)==30,"blocked work window");
            check(host.adjust("STORAGE",80)==88,"inventory pressure preference");
            check(host.work().refugeScanBatch()==48 && host.work().mineEntranceScanBatch()==18,"healthy refuge priority, bounded mine probe");
            check(host.work().cacheFailureRetryMillis()==120000,"defer optional cache search during timber shortage");
            check(host.decisions().value(BrainDecisions.Parameter.DEEP_MINE_RESERVE)==55,"do not stockpile food when pack or materials block mine");
            check(host.adjust("BUILD",80)==72 && host.adjust("FARM",80)==76,"defer optional construction and harvest");
            check(host.adjust("BUILD",145)==145 && host.adjust("FARM",145)==145,"mandatory building and food unchanged");
            check(host.decisions().projectAfter(-1,0)==2,"mine access before optional completion shifts");
            check(host.work().frontierRetryTicks()==80,"avoid more exploration with a full bag");
            check(host.decisions().value(BrainDecisions.Parameter.WAREHOUSE_RETRY_TICKS)==40,"prioritize warehouse access during healthy packing pressure");
            check(host.decisions().value(BrainDecisions.Parameter.PROJECT_SHIFT_SECONDS)==60,"short blocked shift");
            check(host.decisions().value(BrainDecisions.Parameter.LOCAL_RETRY_MILLIS)==4000,"paced local fallback");
            check(host.adjust("ESTATE",80)==76,"defer optional expansion under material pressure");
            check(host.adjust("MINE",80)==72,"defer optional mining while packing is blocked");
            check(host.adjust("LANDSCAPE",80)==86,"prefer eligible local soil work");
            check(host.adjust("WOOD",80)==72,"defer optional timber until pack clears");
            check(host.adjust("WORKSHOP",80)==88,"prepare light even with inventory pressure");
            host.select(BrainSituation.from(20,18,65,25,1000,32,8));
            check(host.decisions().value(BrainDecisions.Parameter.WAREHOUSE_RETRY_TICKS)==40,"warehouse priority when materials available");
            host.select(BrainSituation.from(20,18,65,16,1000,32,0));
            check(host.work().explorationVisitWeight()==10 && host.work().explorationDirectionBias()==0,
                    "timber search prefers unvisited eligible ground");
            check(host.work().frontierRetryTicks()==40,"prepared timber survey cadence");
            check(host.decisions().value(BrainDecisions.Parameter.MINE_SUPPLY_RETRY_TICKS)==10,"eligible lit supply checks");
            host.select(BrainSituation.from(20,18,60,25,15681,32,0));
            check(host.work().refugeScanBatch()==48 && host.work().refugeRetryMillis()==10000,"night refuge unchanged");
            check(host.work().cacheFailureRetryMillis()==90000 && host.work().frontierRetryTicks()==80,"night optional probes paced");
            host.select(BrainSituation.from(12,10,20,25,1000,4,0));
            check(host.work().refugeScanBatch()==24 && host.work().cacheFailureRetryMillis()==90000,"weak body retains conservative policy");
            check(host.decisions().value(BrainDecisions.Parameter.DEEP_MINE_RESERVE)==60,"weak body reserve unchanged");
            check(host.adjust("FOOD",180)==180,"survival priority unchanged");
            check(host.beginRollback(),"rollback available");
            host.stageRollback();
            check(host.commitPending().contains("active"),"rollback activated");
            check(host.describe().contains("Brain module: builtin"),"built-in restored");
            check(host.work().equals(com.holovin.vitia.api.BrainWorkPlan.DEFAULT),"domain rollback");
            host.close();
            System.out.println("Packaged brain "+version+": 432 contexts, preferences and rollback verified");
        } finally {
            try(var paths=Files.walk(directory)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
        }
    }
    private static void check(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }
}
