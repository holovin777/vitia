package com.holovin.vitia;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MineSnapshotWriterTest {
    @TempDir Path directory;

    @Test void stalledWriteKeepsOnlyNewestPendingSnapshotAndFlushesAtShutdown() throws Exception {
        Path file = directory.resolve("mine.yml");
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var obsolete = new AtomicInteger();
        try (var writer = new MineSnapshotWriter(file, Logger.getAnonymousLogger())) {
            writer.submit(() -> {
                started.countDown();
                try { release.await(10,TimeUnit.SECONDS); }
                catch (InterruptedException e) { throw new IllegalStateException(e); }
                return "first";
            });
            try {
                assertTrue(started.await(5,TimeUnit.SECONDS));
                for (int i=0;i<100;i++) writer.submit(() -> "obsolete " + obsolete.incrementAndGet());
                writer.submit(() -> "last");
            } finally { release.countDown(); }
        }
        assertEquals(0,obsolete.get());
        assertEquals("last",Files.readString(file));
        try (var files=Files.list(directory)) { assertEquals(1,files.count()); }
    }

    @Test void failedSnapshotPreservesExistingFile() throws Exception {
        Path file = directory.resolve("mine.yml");
        Files.writeString(file,"original");
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        var writer = new MineSnapshotWriter(file,logger);
        try (writer) { writer.submit(() -> { throw new IllegalStateException("test failure"); }); }
        assertTrue(writer.failed());
        assertEquals("original",Files.readString(file));
    }
}
