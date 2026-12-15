package com.holovin.vitia;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class StockLogisticsTest {
    @Test void nearUsefulStockWinsOverDistantStock(){
        assertTrue(StockLogistics.score(3,false,11)>StockLogistics.score(35,true,11));
        assertTrue(StockLogistics.score(3,true,11)>StockLogistics.score(3,false,11));
    }
    @Test void protectExpeditionFreeSlots(){
        assertEquals(11,StockLogistics.fit(11,5,64,false));
        assertEquals(4,StockLogistics.fit(11,60,64,false));
        assertEquals(0,StockLogistics.fit(11,64,64,false));
        assertEquals(0,StockLogistics.fit(11,0,64,false));
        assertEquals(11,StockLogistics.fit(11,0,64,true));
    }
}
