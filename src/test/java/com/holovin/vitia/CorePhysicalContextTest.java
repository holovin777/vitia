package com.holovin.vitia;

import com.holovin.vitia.runtime.InventorySkills;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

class CorePhysicalContextTest {
    @TempDir Path directory;

    private static Object field(WanderController controller,String name) throws ReflectiveOperationException {
        var field=WanderController.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(controller);
    }

    @Test void bindsPhysicalDependenciesWithoutRunningLegacyTickAndClearsObsoleteSite() throws Exception {
        var arrival=new Location(null,0,64,0);
        var site=new Location(null,12,65,18);
        var controller=new WanderController(arrival);
        var bag=new Backpack(directory.resolve("inventory.yml"),Logger.getAnonymousLogger());
        var farming=new FarmingBrain();
        var island=new IslandBuilder(site);
        controller.bindCorePhysicalContext(bag,island,null,farming,null);
        assertSame(bag,field(controller,"trailBag"));
        assertSame(farming,field(controller,"activeFarming"));
        assertSame(island,field(controller,"workshopIsland"));
        assertEquals(site,field(controller,"shelterSite"));
        assertEquals(site.clone().add(0,0,-1),field(controller,"homeDoor"));
        controller.bindCorePhysicalContext(bag,null,null,farming,null);
        assertNull(field(controller,"shelterSite"));
        assertNull(field(controller,"homeDoor"));
        assertNull(field(controller,"workshopIsland"));
    }

    @Test void fullDaylightAndDawnAreAvailableUntilActualDusk(){
        assertTrue(WanderController.coreOutdoorWorkAllowed(10052,false,false));
        assertTrue(WanderController.coreOutdoorWorkAllowed(11999,false,false));
        assertFalse(WanderController.coreOutdoorWorkAllowed(10500,false,true));
        assertFalse(WanderController.coreOutdoorWorkAllowed(12000,false,false));
        assertFalse(WanderController.coreOutdoorWorkAllowed(22999,false,false));
        assertTrue(WanderController.coreOutdoorWorkAllowed(23000,false,false));
        assertFalse(WanderController.coreOutdoorWorkAllowed(1000,true,false));
        assertTrue(WanderController.coreCraftTimeAllowed(InventorySkills.PLANKS,20,false,false,10052,false));
        assertTrue(WanderController.coreCraftTimeAllowed(InventorySkills.PLANKS,20,false,false,23000,false));
        assertFalse(WanderController.coreCraftTimeAllowed(InventorySkills.PLANKS,20,true,false,10500,false));
    }

    @Test void stationaryShelterCraftingDoesNotGrantOutdoorOrPortableWork(){
        for(String skill:java.util.List.of(InventorySkills.CRAFT_BREAD,InventorySkills.PORTABLE_BREAD)){
            assertTrue(WanderController.coreCraftTimeAllowed(skill,6,true,false,18000,false));
            assertEquals(skill.equals(InventorySkills.CRAFT_BREAD),WanderController.coreCraftTimeAllowed(skill,6.01,true,false,18000,true));
            assertFalse(WanderController.coreCraftTimeAllowed(skill,0,true,true,18000,false));
            assertTrue(WanderController.coreCraftTimeAllowed(skill,0,true,true,18000,true));
        }
        assertFalse(WanderController.coreCraftTimeAllowed(InventorySkills.CRAFT_PICK,0,true,false,18000,true));
        assertTrue(WanderController.coreCraftTimeAllowed(InventorySkills.CRAFT_PICK,20,false,false,2000,false));
        assertTrue(WanderController.coreCraftTimeAllowed(InventorySkills.CRAFT_PICK,20,true,true,18000,true));
        assertFalse(WanderController.coreCraftTimeAllowed(InventorySkills.CRAFT_PICK,20,true,true,18000,false));
        assertFalse(WanderController.coreCraftTimeAllowed(InventorySkills.PORTABLE_BREAD,20,true,true,18000,true));
        assertFalse(WanderController.coreCraftTimeAllowed(InventorySkills.PLANKS,20,false,true,2000,false));
        assertTrue(WanderController.coreCraftTimeAllowed(InventorySkills.PLANKS,20,false,true,2000,true));
    }
    @Test void bambooSticksAreStationaryShelteredWorkNotNightTravel(){
        assertTrue(WanderController.coreCraftTimeAllowed(InventorySkills.BAMBOO_STICKS,20,true,true,18000,true));
        assertFalse(WanderController.coreCraftTimeAllowed(InventorySkills.BAMBOO_STICKS,20,true,false,18000,false));
        assertFalse(WanderController.coreCraftTimeAllowed(InventorySkills.BAMBOO_STICKS,15,true,false,18000,true));
    }
    @Test void cropStandCandidateEnvelopeMatchesFourBlockVisibilitySearch(){
        assertTrue(WanderController.coreWheatStandReach(0,64,0,4,64,0));
        assertTrue(WanderController.coreWheatStandReach(0,64,0,2,62,0));
        assertFalse(WanderController.coreWheatStandReach(0,64,0,5,64,0));
        assertFalse(WanderController.coreWheatStandReach(0,64,0,0,61,0));
    }
}
