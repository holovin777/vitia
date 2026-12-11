package com.holovin.vitia;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.logging.Logger;

/** One running write and at most one newer full snapshot. Never read world or live mine state here. */
final class MineSnapshotWriter implements AutoCloseable {
    private final Path file;
    private final Logger log;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("vitia-mine-save").factory());
    private Supplier<String> pending;
    private boolean running;
    private volatile boolean failed;

    MineSnapshotWriter(Path file, Logger log) {
        this.file = file;
        this.log = log;
    }

    boolean failed() { return failed; }

    synchronized void submit(Supplier<String> snapshot) {
        pending = snapshot;
        if (!running) {
            executor.execute(this::drain);
            running = true;
        }
    }

    private void drain() {
        while (true) {
            Supplier<String> snapshot;
            synchronized (this) {
                snapshot = pending;
                pending = null;
                if (snapshot == null) {
                    running = false;
                    return;
                }
            }
            try {
                write(snapshot.get());
                failed = false;
            } catch (Exception e) {
                failed = true;
                log.warning("Cannot save mine memory: " + e);
            }
        }
    }

    private void write(String yaml) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), "mine-", ".tmp");
        try {
            Files.writeString(temp, yaml);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    // Only on plugin disable. Finish the last snapshot before another instance can load.
    @Override public void close() { executor.close(); }
}
