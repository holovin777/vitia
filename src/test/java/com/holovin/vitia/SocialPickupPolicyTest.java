package com.holovin.vitia;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SocialPickupPolicyTest {
    @Test void acceptsOnlyUsefulAmount(){
        assertEquals(2,SocialPickupPolicy.desired("BREAD",5,76,0,false,64,20));
        assertEquals(0,SocialPickupPolicy.desired("BREAD",5,85,0,false,64,20));
        assertEquals(4,SocialPickupPolicy.desired("TORCH",0,0,60,true,64,20));
        assertEquals(0,SocialPickupPolicy.desired("ROTTEN_FLESH",0,0,0,false,64,20));
    }
    @Test void avoidsDuplicateToolsAndPressure(){
        assertEquals(0,SocialPickupPolicy.desired("IRON_SWORD",0,0,0,true,1,20));
        assertEquals(1,SocialPickupPolicy.desired("IRON_SWORD",0,0,0,false,1,20));
        assertEquals(0,SocialPickupPolicy.desired("DIRT",0,0,0,false,32,25));
    }
    @Test void onlyDiscardsCheapSurplusWhenCrowded(){
        assertTrue(SocialPickupPolicy.discard("DIRT",96,64,25));
        assertFalse(SocialPickupPolicy.discard("DIRT",64,64,25));
        assertFalse(SocialPickupPolicy.discard("DIAMOND",96,64,27));
        assertFalse(SocialPickupPolicy.discard("DIRT",96,64,24));
    }
}
