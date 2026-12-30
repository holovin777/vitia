package com.holovin.vitia;

import java.util.UUID;
import com.holovin.vitia.runtime.NavigationFeedback;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreNavigationMetricsTest {
    @Test void separatesMovementLatencyFromWaitingAndIgnoresDuplicateReceipts(){
        var m=new CoreNavigationMetrics();
        var a=UUID.randomUUID();var b=UUID.randomUUID();var c=UUID.randomUUID();
        m.started(a,1000);m.finished(a,1300,NavigationFeedback.Outcome.ARRIVED);
        m.finished(a,1400,NavigationFeedback.Outcome.ARRIVED);
        m.started(b,3000);m.finished(b,3400,NavigationFeedback.Outcome.ARRIVED);
        m.started(c,3500);m.finished(c,3600,NavigationFeedback.Outcome.REJECTED);
        var report=m.describe(4000);
        assertTrue(report.contains("arrivals=2 | other terminal=1"));
        assertTrue(report.contains("mean verified command ms=350"));
        assertTrue(report.contains("mean between commands ms=900"));
        assertTrue(report.contains("last terminal age ms=400"));
    }
}
