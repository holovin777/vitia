package com.holovin.vitia;

import com.holovin.vitia.api.BrainPolicy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Stages trusted module code off-thread; only validated core values reach the tick loop. */
final class BrainHost {
    private static final String PROVIDER = "com.holovin.vitia.brain.BrainModule";
    private static final Set<String> OPTIONAL = Set.of("MINE", "LANDSCAPE", "ESTATE", "EXPAND", "PEN", "HERD");
    private record Policy(String version, int apiVersion, Map<String, Double> offsets, BrainDecisions decisions) {}
    private record Result(Policy policy, Policy previous, String error) {}
    private static final Policy BUILTIN = new Policy("builtin", BrainPolicy.API_VERSION, Map.of(), BrainDecisions.DEFAULT);
    private final Path directory;
    private Policy active = BUILTIN, previous;
    private Result pending;
    private boolean loading, closed, restoreNeeded = true;
    private long swaps, rejected;
    BrainHost(Path directory) { this.directory = directory; }

    static boolean validVersion(String version) {
        return version != null && version.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");
    }

    synchronized boolean begin(String version) {
        if (closed || loading || !validVersion(version) || active.version.equals(version)) return false;
        loading = true;
        restoreNeeded = false;
        return true;
    }

    // All disk access and provider execution are performed on worker threads.
    void stage(String version) {
        try {
            finish(prepare(version));
        } catch (Exception | LinkageError | AssertionError ex) {
            fail(ex);
        }
    }

    private Result prepare(String version) throws Exception {
        Policy next = load(version);
        Policy before;
        synchronized (this) { before = active; }
        persist(next, before);
        return new Result(next, before, null);
    }

    synchronized boolean beginRollback() {
        if (closed || loading || previous == null) return false;
        loading = true;
        return true;
    }

    void stageRollback() {
        try {
            Policy next, before;
            synchronized (this) { next = previous; before = active; }
            if (next == null) throw new IllegalStateException("No previous policy");
            persist(next, before);
            finish(new Result(next, before, null));
        } catch (Exception ex) { fail(ex); }
    }

    private synchronized void finish(Result result) {
        if (!closed && loading) pending = result;
    }

    private void fail(Throwable ex) {
        finish(new Result(null, null, ex.getClass().getSimpleName()));
    }

    private void persist(Policy next, Policy before) throws Exception {
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, ".selection-", ".tmp");
        try {
            Files.writeString(temporary, next.version + "\n" + (before == null ? "none" : before.version) + "\n");
            // Install a complete selection, never an in-place partial write.
            Files.move(temporary, directory.resolve("selection.txt"), StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temporary); }
    }

    private static String readSmall(Path path) throws Exception {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 256)
            throw new IllegalArgumentException("Invalid control file");
        return Files.readString(path);
    }

    private Policy namedPolicy(String version) throws Exception {
        return version.equals("builtin") ? BUILTIN : load(version);
    }

    /** Restore once at startup, then consume local atomic delivery requests. */
    void poll() {
        boolean restore;
        synchronized (this) {
            if (closed || loading) return;
            loading = true;
            restore = restoreNeeded;
            restoreNeeded = false;
        }
        try {
            if (restore) {
                Path selection = directory.resolve("selection.txt");
                if (Files.exists(selection, LinkOption.NOFOLLOW_LINKS)) {
                    String[] versions = readSmall(selection).strip().split("\\R", -1);
                    if (versions.length != 2) throw new IllegalArgumentException("Invalid selection");
                    Policy next = namedPolicy(versions[0]);
                    Policy before = versions[1].equals("none") ? null : namedPolicy(versions[1]);
                    finish(new Result(next, before, null));
                    return;
                }
            }
            Path request = directory.resolve("request.txt");
            Path claimed = directory.resolve(".request-processing.txt");
            if (!Files.exists(claimed, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.exists(request, LinkOption.NOFOLLOW_LINKS)) { idle(); return; }
                Files.move(request, claimed, StandardCopyOption.ATOMIC_MOVE);
            }
            Result result;
            try {
                String version = readSmall(claimed).strip();
                boolean alreadyActive;
                synchronized (this) { alreadyActive = active.version.equals(version); }
                result = alreadyActive ? null : prepare(version);
            } finally { Files.deleteIfExists(claimed); }
            if (result == null) idle();
            else finish(result);
        } catch (Exception | LinkageError | AssertionError ex) { fail(ex); }
    }

    private synchronized void idle() {
        if (!closed) loading = false;
    }

    private Policy load(String version) throws Exception {
        if (!validVersion(version)) throw new IllegalArgumentException("Invalid version");
        Path jar = directory.resolve("vitia-brain-" + version + ".jar");
        if (!Files.isRegularFile(jar, LinkOption.NOFOLLOW_LINKS) || Files.size(jar) > 1024 * 1024)
            throw new IllegalArgumentException("Module missing or too large");
        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, BrainPolicy.class.getClassLoader())) {
            Class<?> type = Class.forName(PROVIDER, false, loader);
            if (type.getClassLoader() != loader) throw new IllegalArgumentException("Provider not in module");
            BrainPolicy policy = type.asSubclass(BrainPolicy.class).getConstructor().newInstance();
            int api = policy.apiVersion();
            if (api != 1 && api != BrainPolicy.API_VERSION) throw new IllegalArgumentException("Incompatible API");
            Map<String, Double> offsets = policy.goalOffsets();
            if (offsets == null || offsets.size() > OPTIONAL.size()) throw new IllegalArgumentException("Invalid offsets");
            Map<String, Double> copy = new HashMap<>();
            for (var entry : offsets.entrySet()) {
                String goal = entry.getKey();
                Double offset = entry.getValue();
                if (goal == null || !OPTIONAL.contains(goal) || offset == null || !Double.isFinite(offset) || Math.abs(offset) > 8)
                    throw new IllegalArgumentException("Invalid goal offset");
                copy.put(goal, offset);
            }
            BrainDecisions decisions = api == 1 ? BrainDecisions.DEFAULT
                    : new BrainDecisions(policy.operationalParameters(), policy.projectOrder());
            return new Policy(version, api, Map.copyOf(copy), decisions);
        }
    }

    // Called at the main-thread tick boundary. A failed stage leaves active and previous intact.
    synchronized String commitPending() {
        if (pending == null) return null;
        Result result = pending;
        pending = null;
        loading = false;
        if (result.policy == null) {
            rejected++;
            return "Brain module rejected (" + result.error + "); active policy unchanged.";
        }
        previous = result.previous;
        active = result.policy;
        swaps++;
        return "Brain module active: " + active.version;
    }

    double adjust(String goal, double score) {
        // Mandatory/high priority candidates remain owned by the core planner.
        if (score >= 100 || !active.offsets.containsKey(goal)) return score;
        return Math.max(0, Math.min(99, score + active.offsets.get(goal)));
    }

    BrainDecisions decisions() { return active.decisions; }

    synchronized String describe() {
        return "Brain module: " + active.version + " | Brain API: " + BrainPolicy.API_VERSION
                + " | Brain module API: " + active.apiVersion
                + " | Brain previous: " + (previous == null ? "none" : previous.version)
                + " | Brain loading: " + loading + " | Brain swaps: " + swaps + " | Brain rejected: " + rejected + "\n" + active.decisions.describe();
    }

    synchronized void close() {
        closed = true;
        loading = false;
        pending = null;
        active = BUILTIN;
        previous = null;
    }
}
