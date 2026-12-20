package com.holovin.vitia;
import com.holovin.vitia.api.BrainSituation;
import org.junit.jupiter.api.Test;
import java.util.HashSet;
import static org.junit.jupiter.api.Assertions.*;

class BrainSituationTest {
    @Test void finiteSituationsCoverEveryCombination() {
        var all = BrainSituation.all();
        assertEquals(432, all.size());
        assertEquals(432, new HashSet<>(all).size());
        assertTrue(all.contains(BrainSituation.DEFAULT));
        for(int health : new int[]{0,14,18,20})
            for(int food : new int[]{0,12,16,20})
                for(int reserve : new int[]{0,30,60,100})
                    for(int slots : new int[]{0,22,27})
                        for(int time : new int[]{0,12000,22999,23000})
                            assertTrue(all.contains(BrainSituation.from(health,food,reserve,slots,time,0,0)));
    }
}
