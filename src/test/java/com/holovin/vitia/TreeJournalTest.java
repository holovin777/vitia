package com.holovin.vitia;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class TreeJournalTest {
    @TempDir Path dir;
    private static final String WORLD="00000000-0000-0000-0000-000000000001,";
    private static final String STEP=WORLD+"1,63,0,DIRT";
    private static final String UPPER=WORLD+"1,64,0,COBBLESTONE";

    private Path plan(boolean cleaning,List<String> supports,String job) throws Exception {
        Path path=dir.resolve("wood.yml");
        YamlConfiguration y=new YamlConfiguration();
        y.set("format",1);y.set("cleaning",cleaning);y.set("started",true);
        y.set("stair",WORLD+"0,64,0,1,0,2");y.set("target",WORLD+"3,67,0");
        y.set("supports",supports);
        y.set("logs",List.of(WORLD+"3,67,0,OAK_LOG",WORLD+"3,68,0,OAK_LOG",WORLD+"3,69,0,OAK_LOG"));
        y.set("supplyLogs",List.of(WORLD+"5,64,0,BIRCH_LOG"));
        if(job!=null)y.set(job,"COBBLESTONE");
        Files.writeString(path,y.saveToString());
        return path;
    }

    private Woodwork load(Path path){return new Woodwork(path,Logger.getAnonymousLogger());}

    @Test void finalCoveredStepReleasesThePlanAndPreservesBothTreeQueuesAfterReload() throws Exception {
        Path file=plan(true,List.of(STEP),null);
        var before=YamlConfiguration.loadConfiguration(file.toFile());
        var wood=load(file);
        assertTrue(wood.recoveringStairs());
        assertTrue(wood.settleTreeJournal(Material.DIRT,Material.GRASS_BLOCK));
        assertFalse(wood.settleTreeJournal(Material.DIRT,Material.GRASS_BLOCK));
        assertEquals(0,wood.projectProgress());
        assertEquals(0,wood.supplyHarvested());
        assertTrue(wood.describe().contains("Buried supports retained: 1"));
        assertTrue(wood.describe().contains("Placed/recovered: 0/0"));
        var after=YamlConfiguration.loadConfiguration(file.toFile());
        for(String key:List.of("format","logs","supplyLogs","started"))assertEquals(before.get(key),after.get(key));
        assertNull(after.get("stair"));assertNull(after.get("target"));
        assertTrue(after.getStringList("supports").isEmpty());
        var reload=load(file);
        assertFalse(reload.recoveringStairs());
        assertTrue(reload.finishing());
        assertEquals(3,reload.count());
        assertTrue(reload.describe().contains("Buried supports retained: 0"));
    }

    @Test void foreignOrMissingCoverAndChangedMaterialLeaveTheJournalUntouched() throws Exception {
        Path file=plan(true,List.of(STEP),null);
        String original=Files.readString(file);
        var wood=load(file);
        for(Material cover:List.of(Material.AIR,Material.DIRT,Material.OAK_LEAVES,Material.OAK_PLANKS,Material.WATER))
            assertFalse(wood.settleTreeJournal(Material.DIRT,cover));
        assertFalse(wood.settleTreeJournal(Material.COBBLESTONE,Material.GRASS_BLOCK));
        assertFalse(wood.settleTreeJournal(null,Material.GRASS_BLOCK));
        assertFalse(wood.settleTreeJournal(Material.DIRT,null));
        assertEquals(original,Files.readString(file));
    }

    @Test void activeStairsMultipleSupportsAndOtherJobsKeepTheirPlans() throws Exception {
        assertFalse(load(plan(false,List.of(STEP),null)).settleTreeJournal(Material.DIRT,Material.GRASS_BLOCK));
        for(var blocks:List.of(List.of(STEP,UPPER),List.<String>of()))
            assertFalse(load(plan(true,blocks,null)).settleTreeJournal(Material.DIRT,Material.GRASS_BLOCK));
        for(String job:List.of("construction","pillarReclaim")){
            var wood=load(plan(true,List.of(STEP),job));
            assertTrue(wood.constructionActive());
            assertFalse(wood.settleTreeJournal(Material.DIRT,Material.GRASS_BLOCK));
        }
    }

    @Test void saveFailureRestoresTheOriginalActivePlanWithoutCreditingARecovery() throws Exception {
        Path file=plan(true,List.of(STEP),null);
        var wood=load(file);
        Files.move(file,dir.resolve("backup.yml"));
        Files.createDirectory(file);
        assertFalse(wood.settleTreeJournal(Material.DIRT,Material.GRASS_BLOCK));
        assertTrue(wood.recoveringStairs());
        assertTrue(wood.cleanupDeferred());
        assertEquals(5,wood.count());
        assertTrue(wood.describe().contains("Buried supports retained: 0"));
        assertEquals(0,wood.projectProgress());
    }
}
