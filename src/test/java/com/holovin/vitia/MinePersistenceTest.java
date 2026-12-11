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

    @Test void unrecognizedFileIsNeverOverwrittenOnShutdown() throws Exception {
        Path file = directory.resolve("mine.yml");
        String original = "format: 999\n";
        Files.writeString(file,original);
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        new MineBrain(file,logger).close();
        assertEquals(original,Files.readString(file));
    }
}
