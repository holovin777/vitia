package com.holovin.vitia;

import com.holovin.vitia.api.BrainPolicy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Stages trusted module code off-thread; only validated core values reach the tick loop. */
final class BrainHost {
    private static final String PROVIDER = "com.holovin.vitia.brain.BrainModule";
    private static final Set<String> OPTIONAL = Set.of("MINE", "LANDSCAPE", "ESTATE", "EXPAND", "PEN", "HERD");
    private record Policy(String version, Map<String, Double> offsets) {}
    private record Result(Policy policy, String error) {}
    private static final Policy BUILTIN = new Policy("builtin", Map.of());
    private final Path directory;
    private Policy active = BUILTIN, previous;
    private Result pending;
    private boolean loading, closed;
    private long swaps, rejected;
    BrainHost(Path directory) { this.directory = directory; }

    static boolean validVersion(String version) {
        return version != null && version.matches("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}");
    }

    synchronized boolean begin(String version) {
        if (closed || loading || !validVersion(version) || active.version.equals(version)) return false;
        loading = true;
        return true;
    }

    // Only the asynchronous staging task calls this. No Bukkit API is accessed.
    void stage(String version) {
        Result result;
        try {
            result = new Result(load(version), null);
        } catch (Exception | LinkageError | AssertionError ex) {
            result = new Result(null, ex.getClass().getSimpleName());
        }
        synchronized (this) {
            if (!closed && loading) pending = result;
        }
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
            if (policy.apiVersion() != BrainPolicy.API_VERSION) throw new IllegalArgumentException("Incompatible API");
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
            return new Policy(version, Map.copyOf(copy));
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
        previous = active;
        active = result.policy;
        swaps++;
        return "Brain module active: " + active.version;
    }

    synchronized boolean rollback() {
        if (closed || loading || previous == null) return false;
        Policy old = active;
        active = previous;
        previous = old;
        swaps++;
        return true;
    }

    double adjust(String goal, double score) {
        // Mandatory/high priority candidates remain owned by the core planner.
        if (score >= 100 || !active.offsets.containsKey(goal)) return score;
        return Math.max(0, Math.min(99, score + active.offsets.get(goal)));
    }

    synchronized String describe() {
        return "Brain module: " + active.version + " | Brain API: " + BrainPolicy.API_VERSION
                + " | Brain previous: " + (previous == null ? "none" : previous.version)
                + " | Brain loading: " + loading + " | Brain swaps: " + swaps + " | Brain rejected: " + rejected;
    }

    synchronized void close() {
        closed = true;
        loading = false;
        pending = null;
        active = BUILTIN;
        previous = null;
    }
}
