package com.holovin.vitia;

import java.util.UUID;
import com.holovin.vitia.runtime.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreNavigationMetricsTest {
    private NavigationCommand command(long cursor,long issued){
        return new NavigationCommand(1,UUID.randomUUID(),UUID.randomUUID(),"vitia",1,cursor,issued,
            IntelligenceIntent.Goal.EXPLORE,"a".repeat(64),"b".repeat(64),"c".repeat(64),10000);
    }
    @Test void separatesMovementLatencyFromWaitingAndIgnoresDuplicateReceipts(){
        var m=new CoreNavigationMetrics();
        var a=command(1,900);var b=command(1,900);var c=command(2,3400);
        m.started(a,1000,950);m.finished(a.id(),1300,NavigationFeedback.Outcome.ARRIVED);
        m.finished(a.id(),1400,NavigationFeedback.Outcome.ARRIVED);
        m.published(a.id(),1400);m.published(a.id(),1500);
        m.started(b,3000,2950);m.finished(b.id(),3400,NavigationFeedback.Outcome.ARRIVED);
        m.started(c,3500,3450);m.finished(c.id(),3600,NavigationFeedback.Outcome.REJECTED);
        var report=m.describe(4000);
        assertTrue(report.contains("arrivals=2 | other terminal=1"));
        assertTrue(report.contains("mean verified command ms=350"));
        assertTrue(report.contains("mean between commands ms=900"));
        assertTrue(report.contains("within goal gaps=1 | mean within goal ms=1700"));
        assertTrue(report.contains("between goal gaps=1 | mean between goals ms=100"));
        assertTrue(report.contains("mean between before issue ms=0 | mean between after issue ms=100"));
        assertTrue(report.contains("first goal admission age ms=100 | first goal samples=2"));
        assertTrue(report.contains("receipt publish delay ms=100 | published receipts=1"));
        assertTrue(report.contains("last terminal age ms=400"));
    }
    @Test void syntheticSafetyIsNotCountedAsStrategicGoalAndAbandonDoesNotPoisonNextMeasurement(){
        var m=new CoreNavigationMetrics();var a=command(1,900);var b=command(HomeReturn.CURSOR,1400);var c=command(2,1600);
        m.started(a,1000,950);m.finished(a.id(),1200,NavigationFeedback.Outcome.ARRIVED);
        m.started(b,1500,1450);m.finished(b.id(),1600,NavigationFeedback.Outcome.ARRIVED);
        m.started(c,1700,1650);m.abandoned(c.id());m.started(c,1800,1750);
        m.finished(c.id(),2000,NavigationFeedback.Outcome.ARRIVED);
        assertTrue(m.describe(2100).contains("safety/mixed gaps=2"));
        assertTrue(m.describe(2100).contains("arrivals=3"));
    }
    @Test void separatesTimeBeforeIntentFromPostIssueAdmission(){
        var m=new CoreNavigationMetrics();var a=command(1,900);var b=command(2,8100);
        m.started(a,1000,950);m.finished(a.id(),1200,NavigationFeedback.Outcome.ARRIVED);
        m.started(b,8200,8150);m.finished(b.id(),8400,NavigationFeedback.Outcome.ARRIVED);
        var report=m.describe(8500);
        assertTrue(report.contains("mean between goals ms=7000"));
        assertTrue(report.contains("mean between before issue ms=6900 | mean between after issue ms=100"));
    }
}
