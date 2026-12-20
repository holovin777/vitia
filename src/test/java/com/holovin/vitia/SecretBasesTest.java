package com.holovin.vitia;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
final class SecretBasesTest {
    @Test void starterRefugeUsesNearbyTerrainAndRealHandMining(){
        var offsets=SecretBases.refugeSearchOffsets();
        assertEquals(new SecretBases.SearchOffset(-2,-2),offsets.getFirst());
        assertEquals(offsets.size(),new java.util.HashSet<>(offsets).size());
        assertTrue(offsets.contains(new SecretBases.SearchOffset(24,0)));
        assertTrue(SecretBases.refugeSoft(Material.SAND));
        assertTrue(SecretBases.refugeSoft(Material.GRASS_BLOCK));
        assertFalse(SecretBases.refugeSoft(Material.STONE));
        assertTrue(SecretBases.refugeMaterial(Material.SANDSTONE));
        assertFalse(SecretBases.refugeMaterial(Material.CHEST));
        assertFalse(SecretBases.refugeRoof(Material.SAND));
        assertTrue(SecretBases.refugeRoof(Material.SANDSTONE));
        assertTrue(SecretBases.refugeHandMillis(Material.STONE)>SecretBases.refugeHandMillis(Material.DIRT));
        assertTrue(SecretBases.refugePlug(Material.DIRT));
        assertFalse(SecretBases.refugePlug(Material.CHEST));
    }
    @Test void sealedRefugeWaitsForPrivacyButNeverOverridesEmergencyExit(){
        assertTrue(SecretBases.holdSealedRefuge(false,true,false,true));
        assertTrue(SecretBases.holdSealedRefuge(true,false,false,true));
        assertFalse(SecretBases.holdSealedRefuge(false,false,false,true));
        assertFalse(SecretBases.holdSealedRefuge(true,true,true,true));
        assertFalse(SecretBases.holdSealedRefuge(false,true,false,false));
    }
    @Test void starterRefugeNightIncludesDuskAndReleasesAtDawn(){
        assertFalse(SecretBases.refugeNight(11499));
        assertTrue(SecretBases.refugeNight(11500));
        assertTrue(SecretBases.refugeNight(22999));
        assertFalse(SecretBases.refugeNight(23000));
    }
    @Test void flatEntranceRequestsOnlyMissingSoilBeforeCacheIsReady(){
        assertTrue(SecretBases.flatSoilNeeded(false,2,31));
        assertTrue(SecretBases.flatSoilNeeded(false,0,1));
        assertFalse(SecretBases.flatSoilNeeded(false,3,31));
        assertFalse(SecretBases.flatSoilNeeded(false,2,0));
        assertFalse(SecretBases.flatSoilNeeded(true,2,31));
    }
    @Test void staircaseHasThreeRecoverableSurfaceCapsAndTwoRoofLayers(){
        assertEquals(4,SecretBases.FLAT_STEPS);
        assertEquals(3,SecretBases.FLAT_CAPS);
        for(int i=1;i<=SecretBases.FLAT_STEPS;i++)assertEquals(-1,SecretBases.flatStepHeight(i)-SecretBases.flatStepHeight(i-1));
        assertEquals(-4,SecretBases.flatStepHeight(SecretBases.FLAT_STEPS));
        assertEquals(-1,SecretBases.flatStepHeight(SecretBases.FLAT_STEPS)+3);
        assertTrue(SecretBases.flatCapMaterial(Material.DIRT));
        assertTrue(SecretBases.flatCapMaterial(Material.GRASS_BLOCK));
        assertFalse(SecretBases.flatCapMaterial(Material.SAND));
        assertFalse(SecretBases.flatCapMaterial(Material.STONE));
    }
    @Test void homeSearchEventuallyCoversEveryHorizontalOffsetWithoutRepeatingWithinABatch(){
        var offsets=SecretBases.homeSearchOffsets();
        assertEquals(offsets.size(),new java.util.HashSet<>(offsets).size());
        int expected=0;
        for(int x=-24;x<=24;x++)for(int z=-24;z<=24;z++){
            int d2=x*x+z*z;
            if(d2>=64&&d2<=576){expected++;assertTrue(offsets.contains(new SecretBases.SearchOffset(x,z)));}
        }
        assertEquals(expected,offsets.size());
        var visited=new java.util.HashSet<SecretBases.SearchOffset>();
        int cursor=0;
        for(int i=0;i<(offsets.size()+SecretBases.HOME_SEARCH_BATCH-1)/SecretBases.HOME_SEARCH_BATCH;i++){
            for(int j=0;j<SecretBases.HOME_SEARCH_BATCH;j++)visited.add(offsets.get((cursor+j)%offsets.size()));
            cursor=SecretBases.nextHomeSearchCursor(cursor,offsets.size());
        }
        assertEquals(expected,visited.size());
    }
    @Test void grassIsNaturalCoverButNotARecoverableEntranceBlock(){
        assertTrue(SecretBases.shellMaterial(Material.GRASS_BLOCK));
        assertFalse(SecretBases.camouflage(Material.GRASS_BLOCK));
        assertFalse(SecretBases.natural(Material.GRASS_BLOCK));
        assertFalse(SecretBases.shellMaterial(Material.SAND));
        assertFalse(SecretBases.shellMaterial(Material.CHEST));
    }
    @Test void onlyCardinalTunnelDirections(){assertTrue(SecretBases.direction(1,0));assertTrue(SecretBases.direction(0,-1));assertFalse(SecretBases.direction(1,1));assertFalse(SecretBases.direction(0,0));}
    @Test void camouflageRequiresRecoverableNaturalBlocks(){assertTrue(SecretBases.camouflage(Material.DIRT));assertTrue(SecretBases.camouflage(Material.ANDESITE));assertFalse(SecretBases.camouflage(Material.STONE));assertFalse(SecretBases.camouflage(Material.OAK_PLANKS));assertFalse(SecretBases.camouflage(Material.SAND));assertFalse(SecretBases.natural(Material.CHEST));}
    @Test void suppliesNotAccidentallyCached(){assertTrue(SecretBases.depositable(Material.DIAMOND));assertTrue(SecretBases.depositable(Material.COBBLESTONE));assertFalse(SecretBases.depositable(Material.OAK_BOAT));assertFalse(SecretBases.depositable(Material.IRON_PICKAXE));assertFalse(SecretBases.depositable(Material.TORCH));assertFalse(SecretBases.depositable(Material.BREAD));}

    @Test void registeredRefugeReportNeverIncludesLedgerCoordinates(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        var path=temp.resolve("secret-bases.yml");
        java.nio.file.Files.writeString(path,"bases:\n- '00000000-0000-0000-0000-000000000001,987654,64,-987654;1;0;DIRT;DIRT;refuge'\n");
        var bases=new SecretBases(path,java.util.logging.Logger.getAnonymousLogger());
        String report=bases.describe();
        assertTrue(report.contains("Starter refuges: 1"));
        assertTrue(report.contains("Registered secret sites: 1"));
        assertFalse(report.contains("987654"));
        assertFalse(report.contains("00000000-0000-0000-0000-000000000001"));
        assertFalse(report.contains("Active private entry:"));
    }
}
