package com.holovin.vitia;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
final class SecretBasesTest {
    @Test void privacyRadiusIncludesBoundaryAndIgnoresDistantPlayers(){
        assertTrue(SecretBases.withinPrivacyRadius(0,0));
        assertTrue(SecretBases.withinPrivacyRadius(64,0));
        assertTrue(SecretBases.withinPrivacyRadius(-32,32));
        assertFalse(SecretBases.withinPrivacyRadius(64.01,0));
        assertFalse(SecretBases.withinPrivacyRadius(48,48));
    }
    @Test void compactExpansionRetainsEntryStairsAndFitsThreeCardinalDirections(){
        var world=java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");
        var entry=new PirateLedger.Cell(world,10,64,20);
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            var original=new SecretBases.Base(entry,d[0],d[1],Material.DIRT,Material.DIRT,true,true);
            assertFalse(original.cacheSite());
            for(var turn:java.util.List.of(SecretBases.Expansion.STRAIGHT,SecretBases.Expansion.LEFT,SecretBases.Expansion.RIGHT)){
                var upgraded=original.expand(turn);
                assertEquals(entry,upgraded.entry());assertEquals(3,upgraded.steps());assertTrue(upgraded.refuge());assertTrue(upgraded.cacheSite());
                assertEquals(new PirateLedger.Cell(world,entry.x()+4*d[0],entry.y()-3,entry.z()+4*d[1]),upgraded.expansionCell(0,0,0));
                assertTrue(SecretBases.direction(upgraded.cacheDx(),upgraded.cacheDz()));
                var cells=new java.util.HashSet<PirateLedger.Cell>();
                for(var slot:SecretBases.CACHE_ROOM){
                    var cell=upgraded.expansionCell(slot.along(),slot.side(),0);
                    assertTrue(cells.add(cell));
                    assertTrue(SecretBases.occupiedRefugeCell(upgraded,cell));
                    for(int step=0;step<=3;step++)
                        assertNotEquals(new PirateLedger.Cell(world,entry.x()+step*d[0],entry.y()-step,entry.z()+step*d[1]),cell);
                    // The turns must preserve the original third stair's side walls.
                    for(int side:new int[]{-1,1})
                        assertNotEquals(new PirateLedger.Cell(world,entry.x()+3*d[0]-side*d[1],entry.y()-3,entry.z()+3*d[1]+side*d[0]),cell);
                }
                assertEquals(7,cells.size());
                var foot=upgraded.expansionCell(3,0,0);var head=upgraded.expansionCell(4,0,0);
                assertEquals(upgraded.cacheDx(),head.x()-foot.x());assertEquals(upgraded.cacheDz(),head.z()-foot.z());
                assertFalse(SecretBases.occupiedRefugeCell(upgraded,new PirateLedger.Cell(world,head.x(),head.y()+1,head.z())));
                assertFalse(SecretBases.occupiedRefugeCell(upgraded,entry));
            }
        }
    }
    @Test void expansionMarkerRoundTripsWithoutChangingLegacyRecordsOrStock(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        var path=temp.resolve("secret-bases.yml");
        String a="00000000-0000-0000-0000-000000000001,987654,64,-987654",b="00000000-0000-0000-0000-000000000001,987684,64,-987654";
        java.nio.file.Files.writeString(path,"bases:\n- '"+a+";1;0;DIRT;DIRT;refuge'\n- '"+b+";0;1;DIRT;DIRT;refuge'\nhome-sites:\n- '"+a+"'\n- '"+b+"'\nrefuge-expansions:\n- '"+a+";LEFT'\nstock:\n  '1':\n  - DIAMOND:5\n");
        var loaded=new SecretBases(path,java.util.logging.Logger.getAnonymousLogger());
        var report=loaded.describe();
        assertTrue(report.contains("Registered secret sites: 2"));assertTrue(report.contains("Main island refuge sites: 2"));
        assertTrue(report.contains("Main island cache sites: 1"));assertTrue(report.contains("Registered refuge expansions: 1"));
        assertTrue(report.contains("Remembered cached items: 5"));assertFalse(report.contains("987654"));
        var save=SecretBases.class.getDeclaredMethod("save");save.setAccessible(true);assertEquals(true,save.invoke(loaded));
        var yaml=org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(path.toFile());
        assertEquals(java.util.List.of(a+";1;0;DIRT;DIRT;refuge",b+";0;1;DIRT;DIRT;refuge"),yaml.getStringList("bases"));
        assertEquals(java.util.List.of(a+";LEFT"),yaml.getStringList("refuge-expansions"));
        assertEquals(java.util.List.of("DIAMOND:5"),yaml.getStringList("stock.1"));
        assertTrue(new SecretBases(path,java.util.logging.Logger.getAnonymousLogger()).describe().contains("Registered refuge expansions: 1"));
    }
    @Test void invalidExpansionMarkerFailsClosedWithoutOverwritingLedger(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        var path=temp.resolve("secret-bases.yml");
        String original="refuge-expansions:\n- '00000000-0000-0000-0000-000000000001,1,64,1;RIGHT'\n";
        java.nio.file.Files.writeString(path,original);
        var loaded=new SecretBases(path,java.util.logging.Logger.getAnonymousLogger());
        assertTrue(loaded.reportLocationPrivate(null));
        assertEquals(original,java.nio.file.Files.readString(path));
    }
    @Test void temporarilyUnavailableRegisteredSitesNeverAuthorizeDuplicateExcavation(){
        var waiting=SecretBases.ReuseStatus.WAIT;
        var damaged=SecretBases.ReuseStatus.DAMAGED;
        var complete=SecretBases.ReuseStatus.COMPLETE;
        var available=SecretBases.ReuseStatus.AVAILABLE;
        assertTrue(SecretBases.allowNewSite(java.util.List.of(),false));
        assertFalse(SecretBases.allowNewSite(java.util.List.of(waiting),true));
        assertFalse(SecretBases.allowNewSite(java.util.List.of(damaged,waiting),true));
        assertFalse(SecretBases.allowNewSite(java.util.List.of(damaged,complete),true));
        assertFalse(SecretBases.allowNewSite(java.util.List.of(damaged,available),true));
        assertFalse(SecretBases.allowNewSite(java.util.List.of(damaged),false));
        assertTrue(SecretBases.allowNewSite(java.util.List.of(damaged,damaged),true));
    }
    @Test void blockedFirstRefugeDoesNotPreventUsingAnotherRegisteredRefuge(){
        var waiting=SecretBases.ReuseStatus.WAIT;
        var complete=SecretBases.ReuseStatus.COMPLETE;
        var available=SecretBases.ReuseStatus.AVAILABLE;
        assertEquals(1,SecretBases.chooseRefuge(java.util.List.of(waiting,available),true));
        assertEquals(0,SecretBases.chooseRefuge(java.util.List.of(available,available),true));
        assertEquals(-1,SecretBases.chooseRefuge(java.util.List.of(waiting),true));
        assertEquals(-1,SecretBases.chooseRefuge(java.util.List.of(available,complete),false));
    }
    @Test void restartRecognizesOnlyExactRegisteredSubsurfaceCells(){
        var world=java.util.UUID.fromString("00000000-0000-0000-0000-000000000001");
        var entry=new PirateLedger.Cell(world,10,64,20);
        for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
            var refuge=new SecretBases.Base(entry,d[0],d[1],Material.DIRT,Material.DIRT,true,true);
            assertFalse(SecretBases.occupiedRefugeCell(refuge,entry));
            for(int step=1;step<=3;step++)
                assertTrue(SecretBases.occupiedRefugeCell(refuge,new PirateLedger.Cell(world,10+step*d[0],64-step,20+step*d[1])));
            var room=new PirateLedger.Cell(world,10+4*d[0],61,20+4*d[1]);
            assertTrue(SecretBases.occupiedRefugeCell(refuge,room));
            assertFalse(SecretBases.occupiedRefugeCell(refuge,new PirateLedger.Cell(world,room.x(),62,room.z())));
            assertFalse(SecretBases.occupiedRefugeCell(refuge,new PirateLedger.Cell(world,room.x()-d[1],61,room.z()+d[0])));
            assertFalse(SecretBases.occupiedRefugeCell(refuge,new PirateLedger.Cell(java.util.UUID.randomUUID(),room.x(),room.y(),room.z())));
            assertFalse(SecretBases.occupiedRefugeCell(new SecretBases.Base(entry,d[0],d[1],Material.DIRT,Material.DIRT,true),room));
        }
    }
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
        assertTrue(report.contains("Refuge reuses: 0"));
        assertTrue(report.contains("Refuge restart recoveries: 0"));
        assertFalse(report.contains("987654"));
        assertFalse(report.contains("00000000-0000-0000-0000-000000000001"));
        assertFalse(report.contains("Active private entry:"));
    }
    @Test void exitOwnershipRemainsUntilTheBodyIsOutsideTheRefuge(){
        assertTrue(SecretBases.retainRefugeExit(true,false));
        assertFalse(SecretBases.retainRefugeExit(false,false));
        assertFalse(SecretBases.retainRefugeExit(true,true));
        assertFalse(SecretBases.holdSealedRefuge(false,false,false,true));
        assertTrue(SecretBases.holdSealedRefuge(true,false,false,true));
        assertTrue(SecretBases.holdSealedRefuge(false,true,false,true));
    }
}
