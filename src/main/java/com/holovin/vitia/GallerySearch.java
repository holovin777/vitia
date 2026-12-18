package com.holovin.vitia;

import java.util.List;
import java.util.function.IntPredicate;

/** A failed step excludes everything beyond it. Index zero is the shaft. */
record GallerySearch(int tip, int lastSpur) {
    static final int SPURS_PER_ROUTE = 2;

    static GallerySearch inspect(int steps, int limit, IntPredicate safeStep) {
        int end = -1;
        while (end < steps && end + 1 < limit && safeStep.test(end + 1)) end++;
        boolean tipAvailable = end == steps && end > 0;
        return new GallerySearch(tipAvailable ? end : -1, Math.max(0, tipAvailable ? end - 1 : end));
    }

    // Rotate a small window over the verified approach, always excluding the shaft.
    int spur(int offset, int attempt) {
        if (attempt < 0 || attempt >= Math.min(lastSpur, SPURS_PER_ROUTE)) return -1;
        return lastSpur - Math.floorMod(offset + attempt, lastSpur);
    }

    // Even a longer fork must not replace the original route through this portal.
    static <C> boolean extendsRoute(List<C> saved, List<C> arrived) {
        return arrived.size() > saved.size() && arrived.subList(0, saved.size()).equals(saved);
    }
}
