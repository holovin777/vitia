package com.holovin.vitia;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
final class SecretBasesTest {
    @Test void onlyCardinalTunnelDirections(){assertTrue(SecretBases.direction(1,0));assertTrue(SecretBases.direction(0,-1));assertFalse(SecretBases.direction(1,1));assertFalse(SecretBases.direction(0,0));}
    @Test void camouflageRequiresRecoverableNaturalBlocks(){assertTrue(SecretBases.camouflage(Material.DIRT));assertTrue(SecretBases.camouflage(Material.ANDESITE));assertFalse(SecretBases.camouflage(Material.STONE));assertFalse(SecretBases.camouflage(Material.OAK_PLANKS));assertFalse(SecretBases.camouflage(Material.SAND));assertFalse(SecretBases.natural(Material.CHEST));}
    @Test void suppliesNotAccidentallyCached(){assertTrue(SecretBases.depositable(Material.DIAMOND));assertTrue(SecretBases.depositable(Material.COBBLESTONE));assertFalse(SecretBases.depositable(Material.OAK_BOAT));assertFalse(SecretBases.depositable(Material.IRON_PICKAXE));assertFalse(SecretBases.depositable(Material.TORCH));assertFalse(SecretBases.depositable(Material.BREAD));}
}
