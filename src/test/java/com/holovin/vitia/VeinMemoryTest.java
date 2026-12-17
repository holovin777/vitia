package com.holovin.vitia;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static com.holovin.vitia.VeinRoute.*;
import static com.holovin.vitia.VeinRoute.Tile.*;
import static org.junit.jupiter.api.Assertions.*;

class VeinMemoryTest {
    @Test void limitedReadsResumeWithFreshBudgetAndNeverCacheLimit(){
        Memo memo=new Memo();
        memo.renew(1);
        AtomicInteger reads=new AtomicInteger();
        Budget first=new Budget(48,true);
        for(int i=1;i<=MAX_PROBES;i++)
            assertEquals(HAZARD,memo.inspect(new Point(i,0),first,p->{reads.incrementAndGet();return HAZARD;}));
        Point extra=new Point(MAX_PROBES+1,0);
        assertEquals(LIMIT,memo.inspect(extra,first,p->fail("budget exhausted")));
        Budget second=new Budget(48,true);
        assertEquals(HAZARD,memo.inspect(new Point(1,0),second,p->fail("must reuse terrain")));
        assertEquals(OPEN,memo.inspect(extra,second,p->OPEN));
        assertEquals(MAX_PROBES,reads.get());
        memo.renew(120_002);
        assertEquals(OPEN,memo.inspect(new Point(1,0),second,p->OPEN));
    }

    @Test void uncertainCandidatesYieldToUntriedOnes(){
        Rotation<String> rotation=new Rotation<>();
        rotation.attempted("first");
        assertTrue(rotation.rank("second")<rotation.rank("first"));
        rotation.attempted("second");
        assertTrue(rotation.rank("first")<rotation.rank("second"));
        rotation.attempted("first");
        assertTrue(rotation.rank("second")<rotation.rank("first"));
    }

    @Test void cachedPlanCannotAuthorizeChangedTerrainOrLostSight(){
        var path=List.of(new Step(1,0,false));
        assertTrue(recheck(path,p->OPEN,(a,b,from,to)->true,p->true));
        assertFalse(recheck(path,p->ROCK,(a,b,from,to)->true,p->true));
        assertFalse(recheck(path,p->OPEN,(a,b,from,to)->false,p->true));
        assertFalse(recheck(path,p->OPEN,(a,b,from,to)->true,p->false));
    }
}
