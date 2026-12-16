package com.holovin.vitia;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.holovin.vitia.CaveLighting.*;

class CaveLightingTest {
    @Test void coveredPassageWithNoWallUsesTheSupportedFloor(){
        // The entire floor is covered. Air at eye height offers neither a floor nor a wall.
        for(String material:new String[]{"SCULK_VEIN","GLOW_LICHEN","SHORT_GRASS","FERN"}){
            Offset slot=find(o->o.y()<0?Space.BLOCKED:o.y()==0?
                    surface(material,true,false):Space.AIR,
                    o->o.y()==0?o:null);
            assertEquals(ORIGIN,slot);
        }
    }

    @Test void tallGrassOnMossUsesOnlyTheLowerHalfWhenOpenAirHasNoSupport(){
        var bottom=surface("TALL_GRASS",true,true);
        var top=surface("TALL_GRASS",true,false);
        assertEquals(Space.PASSAGE,top);
        assertEquals(Space.PASSAGE,surface("TALL_GRASS",false,true));
        Offset result=find(o->{
            if(o.y()<0)return Space.BLOCKED;
            if(o.x()==0&&o.z()==0&&o.y()<2)return o.y()==0?bottom:top;
            return o.y()==0?Space.PASSAGE:Space.AIR;
        },o->{
            assertNotEquals(new Offset(0,1,0),o);
            return o.y()==0?o:null;
        });
        assertEquals(ORIGIN,result);
    }

    @Test void passableFixturesAndNonreplaceableCoverAreNotTorchSlots(){
        assertEquals(Space.PASSAGE,surface("GLOW_LICHEN",false,false));
        for(String type:new String[]{"RAIL","TORCH","REDSTONE_WIRE","WHEAT","LADDER","TRIPWIRE","SCULK_SENSOR","OAK_SIGN"})
            assertEquals(Space.PASSAGE,surface(type,true,false));
    }

    @Test void preferEmptyAirEvenAtTheThirdStepAndNeverReplaceRails(){
        Offset far=new Offset(3,0,0);
        Set<Offset> checked=new HashSet<>();
        Offset result=find(o->{
            if(o.y()!=0||o.z()!=0||o.x()<0)return Space.BLOCKED;
            return switch(o.x()){
                case 0 -> Space.COVER;
                case 1 -> Space.PASSAGE;
                default -> Space.AIR;
            };
        },o->{
            assertTrue(checked.add(o));
            return o.equals(far)||o.equals(ORIGIN)?o:null;
        });
        assertEquals(far,result);
        assertEquals(Set.of(new Offset(2,0,0),far),checked);
    }

    @Test void checksHigherWallAndSkipsUnsupportedOpenSpace(){
        Offset high=new Offset(1,2,0);
        Offset result=find(o->Space.AIR,o->o.equals(high)?o:null);
        assertEquals(high,result);
    }

    @Test void cannotLightThroughSolidCornersOrUnloadedGaps(){
        var diagonal=new Offset(1,0,1);
        Offset result=find(o->o.equals(ORIGIN)||o.equals(diagonal)?Space.AIR:Space.BLOCKED,
                o->o.equals(diagonal)?o:null);
        assertNull(result);
    }

    @Test void exhaustiveFailureHasFixedCostAndNoDuplicateMounts(){
        var seen=new HashSet<Offset>();
        var attempts=new HashSet<Offset>();
        Offset result=find(o->{
            assertTrue(seen.add(o));
            return Space.AIR;
        },o->{
            assertTrue(attempts.add(o));
            return null;
        });
        assertNull(result);
        assertEquals(63,seen.size());
        assertEquals(seen,attempts);
        assertFalse(seen.contains(new Offset(0,0,4)));
    }

    @Test void optionalLightingPreservesFiveTorches(){
        assertFalse(canSpend(5,true));
        assertTrue(canSpend(6,true));
        assertTrue(canSpend(1,false));
        assertFalse(canSpend(0,false));
    }
}
