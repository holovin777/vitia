package com.holovin.vitia;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MinePersistenceTest {
    @TempDir Path directory;

    @Test void legacyShaftSurvivesAsyncSaveAndReload() throws Exception {
        Path file = directory.resolve("mine.yml");
        String shaft = "00000000-0000-0000-0000-000000000001,0,64,0,8,64,0,1,0";
        Files.writeString(file, "format: 1\nshaft: '" + shaft + "'\n");
        var mine = new MineBrain(file, Logger.getAnonymousLogger());
        mine.save();
        mine.close();
        var copy = new MineBrain(file, Logger.getAnonymousLogger());
        copy.close();
        var result = new YamlConfiguration();
        result.load(file.toFile());
        assertEquals(2,result.getInt("format"));
        assertEquals(shaft+",0",result.getString("shaft"));
    }

    @Test void sideApproachKeepsBothExitAndOriginalPassageAcrossRestart() throws Exception {
        Path file = directory.resolve("mine.yml");
        String shaft = "00000000-0000-0000-0000-000000000001,0,64,0,8,64,0,1,0,0";
        String portal = shaft + "|4|1";
        String mapped = portal + ";12,64,0;12,64,1;12,64,2;12,64,3";
        var escape = java.util.List.of("12,64,0","12,64,1","13,64,1");
        var data = new YamlConfiguration();
        data.set("format",2);
        data.set("shaft",shaft);
        data.set("surveyedPortals",java.util.List.of(portal));
        data.set("mappedPassages",java.util.List.of(mapped));
        data.set("oreMemoryVersion",1);
        data.set("deepDone",java.util.List.of(portal));
        data.set("cavePortal",portal);
        data.set("cavePath",escape);
        data.save(file.toFile());
        new MineBrain(file, Logger.getAnonymousLogger()).close();
        var result = new YamlConfiguration();
        result.load(file.toFile());
        assertEquals(1,result.getInt("bottomRouteVersion"), "close must have written a new snapshot");
        assertEquals(java.util.List.of(portal),result.getStringList("deepDone"));
        assertFalse(result.getBoolean("caveComplete"), "the active escape path is not a completed survey");
        assertEquals(escape,result.getStringList("cavePath"));
        assertEquals(java.util.List.of(mapped),result.getStringList("mappedPassages"));
    }

    @Test void verifiedShaftExtentSurvivesReloadWithoutBukkitServer() throws Exception {
        Path file=directory.resolve("extent.yml");
        String shaft="00000000-0000-0000-0000-000000000001,0,64,0,8,64,0,1,0,1";
        Files.writeString(file,"format: 2\nshaft: '"+shaft+"'\nmaxVerifiedFrontier: 65\n");
        new MineBrain(file,Logger.getAnonymousLogger()).close();
        new MineBrain(file,Logger.getAnonymousLogger()).close();
        var result=new YamlConfiguration();
        result.load(file.toFile());
        assertEquals(2,result.getInt("format"));
        assertEquals(1,result.getInt("bottomRouteVersion"));
        assertEquals(shaft,result.getString("shaft"));
        assertEquals(65,result.getInt("maxVerifiedFrontier"));
    }

    @Test void unrecognizedFileIsNeverOverwrittenOnShutdown() throws Exception {
        Path file = directory.resolve("mine.yml");
        String original = "format: 999\n";
        Files.writeString(file,original);
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        new MineBrain(file,logger).close();
        assertEquals(original,Files.readString(file));
    }
    @Test void deepestHistorySurvivesLegacyMigrationAndRestart() throws Exception {
        Path file=directory.resolve("deep.yml");
        String shaft="00000000-0000-0000-0000-000000000001,0,64,0,8,64,0,1,0,1";
        String portal=shaft+"|70|2";
        var route=new java.util.ArrayList<String>();
        for(int i=0;i<=48;i++)route.add((78+i)+","+(-6-i)+",0");
        var data=new YamlConfiguration();
        data.set("format",2);data.set("shaft",shaft);data.set("maxVerifiedFrontier",65);
        data.set("surveyedPortals",java.util.List.of(portal));
        data.set("mappedPassages",java.util.List.of(portal+";"+String.join(";",route)));
        data.set("oreMemoryVersion",1);data.set("bottomRouteVersion",1);data.set("surveyPolicyVersion",1);
        data.save(file.toFile());
        new MineBrain(file,Logger.getAnonymousLogger()).close();
        new MineBrain(file,Logger.getAnonymousLogger()).close();
        var result=new YamlConfiguration();result.load(file.toFile());
        assertEquals(-54,result.getInt("deepestReachedY"));
        assertEquals(65,result.getInt("maxVerifiedFrontier"));
        assertEquals(data.getStringList("mappedPassages"),result.getStringList("mappedPassages"));
    }
    @Test void pendingBranchesSurviveRestartWithoutBecomingVisits() throws Exception {
        Path file=directory.resolve("branches.yml");
        String shaft="00000000-0000-0000-0000-000000000001,0,64,0,8,64,0,1,0,1";
        String portal=shaft+"|4|1";
        String lead=portal+";12,60,2";
        var data=new YamlConfiguration();
        data.set("format",2);
        data.set("shaft",shaft);
        data.set("caveLeads",java.util.List.of("invalid;cell",lead,lead,portal+";999,60,2"));
        data.save(file.toFile());
        for(int i=0;i<2;i++)new MineBrain(file,Logger.getAnonymousLogger()).close();
        data.load(file.toFile());
        assertEquals(java.util.List.of(lead),data.getStringList("caveLeads"));
        assertTrue(data.getStringList("deepVisited").isEmpty());
        assertTrue(data.getStringList("deepDone").isEmpty());
    }
}
