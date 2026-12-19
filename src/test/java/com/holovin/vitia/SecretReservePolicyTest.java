package com.holovin.vitia;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
final class SecretReservePolicyTest {
    @Test void rareMaterialsAreProtected(){assertTrue(SecretBases.shouldSecure(Material.DIAMOND,1));assertTrue(SecretBases.shouldSecure(Material.GOLD_INGOT,1));assertTrue(SecretBases.shouldSecure(Material.NETHERITE_INGOT,1));assertFalse(SecretBases.shouldSecure(Material.DIAMOND,0));}
    @Test void workingIronAndSurvivalGearRemainAvailable(){assertFalse(SecretBases.shouldSecure(Material.IRON_INGOT,8));assertTrue(SecretBases.shouldSecure(Material.IRON_INGOT,9));assertFalse(SecretBases.valuable(Material.DIAMOND_SWORD));assertFalse(SecretBases.valuable(Material.BREAD));assertFalse(SecretBases.valuable(Material.OAK_BOAT));}
}
