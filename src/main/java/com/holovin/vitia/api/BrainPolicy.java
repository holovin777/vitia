package com.holovin.vitia.api;

import java.util.Map;

/**
 * Versioned contract for trusted, locally installed policy modules.
 * Called once off the server thread; return immutable optional-goal offsets.
 * Do not use Bukkit, start threads, retain plugin references or perform world edits.
 */
public interface BrainPolicy {
    int API_VERSION = 1;
    int apiVersion();
    Map<String, Double> goalOffsets();
}
