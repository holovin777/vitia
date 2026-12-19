package com.holovin.vitia;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

final class WarMemoryTest {
    @TempDir Path temp;

    @Test void repeatedHomeAttacksActivatePersistentFortification() {
        Path file=temp.resolve("war.yml");
        WarMemory memory=new WarMemory(file,Logger.getAnonymousLogger());
        assertFalse(memory.fortifiedMode());
        memory.attack();assertFalse(memory.fortifiedMode());
        memory.attack();assertTrue(memory.fortifiedMode());
        memory.flush();
        assertTrue(new WarMemory(file,Logger.getAnonymousLogger()).fortifiedMode());
    }

    @Test void observedClaimsKeepIdentityAndIntruderBedsSeparate() throws Exception {
        UUID owner=UUID.randomUUID(),world=UUID.randomUUID();
        String anchor=world+",2,64,3",wall=world+",3,64,3";
        Path file=temp.resolve("war.yml");
        Files.writeString(file,"claims:\n- '"+owner+";"+anchor+";"+wall+";OAK_PLANKS;BREACH;false'\n- '"+owner+";"+anchor+";"+anchor+";WHITE_BED;BED;true'\n");
        WarMemory memory=new WarMemory(file,Logger.getAnonymousLogger());
        assertTrue(memory.describe().contains("Observed enemy targets: 1"));
        assertTrue(memory.describe().contains("Home attacks: 0"));
        memory.attack();memory.flush();
        assertTrue(new WarMemory(file,Logger.getAnonymousLogger()).describe().contains("Observed enemy targets: 1"));
    }

    @Test void autoRaidPrioritizesActualLootAndCanRemoveBedAndDoor(){
        assertTrue(WarMemory.priority(PirateLedger.Mode.LOOT)<WarMemory.priority(PirateLedger.Mode.BREACH));
        assertTrue(WarMemory.priority(PirateLedger.Mode.BREACH)<WarMemory.priority(PirateLedger.Mode.BED));
        assertTrue(PirateLedger.allowed(PirateLedger.Mode.BED,Material.RED_BED));
        assertTrue(PirateLedger.allowed(PirateLedger.Mode.BREACH,Material.OAK_DOOR));
        assertTrue(PirateLedger.allowed(PirateLedger.Mode.BREACH,Material.COBBLED_DEEPSLATE));
        assertFalse(PirateLedger.allowed(PirateLedger.Mode.BREACH,Material.BEDROCK));
    }
}
