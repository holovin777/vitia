package com.holovin.vitia;

import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class DefensePolicyTest {
    @Test void confirmedAttackerCanBeBlockedFromTheSideButNotAnUnknownSurprise(){
        assertFalse(DefensePolicy.canGuard(-1,false));
        assertFalse(DefensePolicy.canGuard(0,false));
        assertTrue(DefensePolicy.canGuard(.4,false));
        assertTrue(DefensePolicy.canGuard(-1,true));
        assertFalse(DefensePolicy.canGuard(Double.NaN,true));
        assertEquals(.25,DefensePolicy.SHIELD_DAMAGE_FACTOR);
    }
    @Test void armorUsesRealBestOwnedItemPerSlot(){
        var owned=Set.of(Material.DIAMOND_HELMET,Material.IRON_HELMET,Material.CHAINMAIL_CHESTPLATE,Material.LEATHER_BOOTS);
        assertEquals(Material.DIAMOND_HELMET,DefensePolicy.bestArmor(EquipmentSlot.HEAD,owned::contains));
        assertEquals(Material.CHAINMAIL_CHESTPLATE,DefensePolicy.bestArmor(EquipmentSlot.CHEST,owned::contains));
        assertEquals(Material.LEATHER_BOOTS,DefensePolicy.bestArmor(EquipmentSlot.FEET,owned::contains));
        assertNull(DefensePolicy.bestArmor(EquipmentSlot.LEGS,owned::contains));
        assertNull(DefensePolicy.bestArmor(EquipmentSlot.HAND,owned::contains));
        assertTrue(DefensePolicy.isArmor(EquipmentSlot.HEAD,Material.DIAMOND_HELMET));
        assertFalse(DefensePolicy.isArmor(EquipmentSlot.CHEST,Material.DIAMOND_HELMET));
        assertTrue(DefensePolicy.hasIronOrBetter(Material.IRON_HELMET,owned::contains));
        assertFalse(DefensePolicy.hasIronOrBetter(Material.IRON_CHESTPLATE,owned::contains));
    }
    @Test void respawnSkipsCloseAndUnsafeCellsWithoutForcingAnUnsafeFallback(){
        var cells=java.util.List.of(4,16,36,49,64);
        assertTrue(DefensePolicy.spawnThreat(35.9));
        assertFalse(DefensePolicy.spawnThreat(36));
        assertEquals(49,DefensePolicy.chooseSaferSpawn(cells,Integer::doubleValue,n->n>=49));
        assertNull(DefensePolicy.chooseSaferSpawn(cells,Integer::doubleValue,n->n<36));
        assertNull(DefensePolicy.chooseSaferSpawn(java.util.List.<Integer>of(),Integer::doubleValue,n->true));
    }
    @Test void pursuitInputGatePreservesFormerDefaultWithoutOverridingCombatSafety(){
        assertTrue(DefensePolicy.hasNonNegativeNeeds(10,8));
        assertTrue(DefensePolicy.hasNonNegativeNeeds(0,0));
        assertFalse(DefensePolicy.hasNonNegativeNeeds(-1,20));
        assertFalse(DefensePolicy.hasNonNegativeNeeds(20,-1));
        assertFalse(DefensePolicy.hasNonNegativeNeeds(Double.NaN,20));
        assertFalse(DefensePolicy.hasNonNegativeNeeds(20,Double.NaN));
        assertFalse(DefensePolicy.canEngage(false,true,10,8));
    }
    @Test void startsHealthyAndRetreatsAfterDamage(){
        assertTrue(DefensePolicy.canEngage(false,true,14,10));
        assertFalse(DefensePolicy.canEngage(false,true,13,10));
        assertTrue(DefensePolicy.canEngage(false,false,12,8));
        assertTrue(DefensePolicy.canEngage(true,true,10,7));
        assertFalse(DefensePolicy.canEngage(true,true,9.9,20));
        assertFalse(DefensePolicy.canEngage(true,false,20,6.9));
    }
}
