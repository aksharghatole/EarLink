package com.earlink.lab;

import java.util.HashSet;
import java.util.Set;

/** Validates that local fan-out targets represent distinct Android output routes. */
final class PlaybackTargetPolicy {
    private PlaybackTargetPolicy() { }

    static void requireDistinctRouteIds(int... routeIds) {
        if (routeIds == null || routeIds.length < 2 || routeIds.length > PcmFanOut.MAX_OUTPUTS) {
            throw new IllegalArgumentException("Select between two and four audio outputs");
        }
        Set<Integer> seen = new HashSet<>();
        for (int routeId : routeIds) {
            if (!seen.add(routeId)) {
                throw new IllegalArgumentException("Each selected audio output must be a distinct route");
            }
        }
    }
}
