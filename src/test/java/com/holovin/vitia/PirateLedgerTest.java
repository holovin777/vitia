package com.holovin.vitia;

import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

final class PirateLedgerTest {
    @TempDir Path temp;

    @Test void requiresRepeatedHostilityAndNoActiveTruce(){
        assertFalse(PirateLedger.raidEligible(1,0,1000));
        assertFalse(PirateLedger.raidEligible(3,1001,1000));
        assertTrue(PirateLedger.raidEligible(2,1000,1000));
    }
    @Test void approvesOnlyExactSupportedGameTargets(){
        assertTrue(PirateLedger.allowed(PirateLedger.Mode.LOOT,Material.CHEST));
        assertFalse(PirateLedger.allowed(PirateLedger.Mode.LOOT,Material.TRAPPED_CHEST));
        assertFalse(PirateLedger.allowed(PirateLedger.Mode.LOOT,Material.ENDER_CHEST));
        assertTrue(PirateLedger.allowed(PirateLedger.Mode.BREACH,Material.OAK_PLANKS));
        assertFalse(PirateLedger.allowed(PirateLedger.Mode.BREACH,Material.CHEST));
        assertFalse(PirateLedger.allowed(PirateLedger.Mode.BREACH,Material.BEDROCK));
    }
    @Test void campGeometryRequiresSameWorldLevelAndRealBed(){
        UUID world=UUID.randomUUID();
        var spawn=new PirateLedger.Cell(world,1,64,3);
        var foot=new PirateLedger.Cell(world,2,64,3);
        var head=new PirateLedger.Cell(world,3,64,3);
        assertEquals(spawn,PirateLedger.Cell.decode(spawn.encode()));
        assertTrue(PirateLedger.campGeometry(new PirateLedger.Camp(spawn,foot,head,Material.WHITE_BED,BlockFace.EAST)));
        assertFalse(PirateLedger.campGeometry(new PirateLedger.Camp(spawn,foot,head,Material.STONE,BlockFace.EAST)));
        assertFalse(PirateLedger.campGeometry(new PirateLedger.Camp(spawn,foot,head,Material.WHITE_BED,BlockFace.WEST)));
        assertFalse(PirateLedger.campGeometry(new PirateLedger.Camp(spawn,foot,new PirateLedger.Cell(UUID.randomUUID(),3,64,3),Material.WHITE_BED,BlockFace.EAST)));
    }
    @Test void persistsValidCampAndCanRevokeRaidPermitsWithoutErasingCamp() throws Exception{
        UUID world=UUID.randomUUID(),enemy=UUID.randomUUID();
        String cell=world+",1,64,3",foot=world+",2,64,3",head=world+",3,64,3";
        Path file=temp.resolve("pirates.yml");
        Files.writeString(file,"camps:\n- '"+cell+";"+foot+";"+head+";WHITE_BED;EAST'\npermits:\n- '"+enemy+";"+head+";CHEST;LOOT'\n");
        PirateLedger ledger=new PirateLedger(file,Logger.getAnonymousLogger());
        assertTrue(ledger.describe().contains("Registered camps: 1"));
        assertTrue(ledger.describe().contains("Approved raid targets: 1"));
        assertTrue(ledger.clearPermits());
        PirateLedger restored=new PirateLedger(file,Logger.getAnonymousLogger());
        assertTrue(restored.describe().contains("Registered camps: 1"));
        assertTrue(restored.describe().contains("Approved raid targets: 0"));
    }
}
