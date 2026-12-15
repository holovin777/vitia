package com.holovin.vitia;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MaterialEconomyTest {
    @Test void onlyAllowlistedStoneSubstitutes(){
        assertTrue(MaterialEconomy.stone(Material.ANDESITE));
        assertTrue(MaterialEconomy.stone(Material.COBBLED_DEEPSLATE));
        assertTrue(MaterialEconomy.stone(Material.SANDSTONE));
        assertFalse(MaterialEconomy.stone(Material.SAND));
        assertFalse(MaterialEconomy.stone(Material.GRAVEL));
        assertFalse(MaterialEconomy.stone(Material.DIAMOND_BLOCK));
        assertFalse(MaterialEconomy.stone(Material.CHEST));
        assertFalse(MaterialEconomy.stone(Material.DIRT));
    }
    @Test void protectsEmergencyReserve(){
        assertTrue(MaterialEconomy.canSpend(24,16,8));
        assertFalse(MaterialEconomy.canSpend(23,16,8));
        assertFalse(MaterialEconomy.canSpend(24,0,8));
    }
    @Test void mixedWarehouseShellRecognized(){
        assertTrue(IslandBuilder.shellMaterial(Material.ANDESITE));
        assertTrue(IslandBuilder.shellMaterial(Material.OAK_PLANKS));
        assertFalse(IslandBuilder.shellMaterial(Material.SAND));
        assertFalse(IslandBuilder.shellMaterial(Material.CHEST));
    }
}
