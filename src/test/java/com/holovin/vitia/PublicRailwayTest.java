package com.holovin.vitia;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
final class PublicRailwayTest {
    @Test void onlyStraightLevelPublicRoutes(){
        UUID w=UUID.randomUUID();List<PirateLedger.Cell> cells=new ArrayList<>();
        for(int i=0;i<5;i++)cells.add(new PirateLedger.Cell(w,i,64,0));
        assertTrue(PublicRailway.valid(cells));assertFalse(PublicRailway.valid(cells.subList(0,4)));
        cells.set(3,new PirateLedger.Cell(w,3,65,0));assertFalse(PublicRailway.valid(cells));
        cells.set(3,new PirateLedger.Cell(w,3,64,1));assertFalse(PublicRailway.valid(cells));
    }
}
