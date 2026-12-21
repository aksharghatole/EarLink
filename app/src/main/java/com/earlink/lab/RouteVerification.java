package com.earlink.lab;

/**
 * Tracks route verification samples after the output-routing settling window.
 * A single failed sample permanently disqualifies a positive result for the trial.
 */
final class RouteVerification {
    static final long SETTLE_MILLIS = 2000L;
    static final int MAX_OUTPUTS = 4;
    private final int requestedRouteCount;
    private boolean matchedThroughout = true;
    private boolean observed;
    private boolean invalidated;

    RouteVerification(int requestedRouteCount) {
        this.requestedRouteCount = requestedRouteCount;
    }

    static boolean canStart(boolean permissionGranted, int requestedRouteCount) {
        return permissionGranted && requestedRouteCount >= 2 && requestedRouteCount <= MAX_OUTPUTS;
    }

    static boolean routeMatches(boolean preferenceAccepted, int requestedId, Integer observedId) {
        return preferenceAccepted && observedId != null && observedId == requestedId;
    }

    void recordPoll(boolean distinctRoutesMatch) {
        if (invalidated) return;
        observed = true;
        matchedThroughout &= distinctRoutesMatch;
    }

    boolean canConfirm(boolean trialFinished, boolean finalPollMatches) {
        return !invalidated
                && trialFinished
                && requestedRouteCount >= 2
                && requestedRouteCount <= MAX_OUTPUTS
                && observed
                && matchedThroughout
                && finalPollMatches;
    }

    void invalidate() {
        invalidated = true;
        matchedThroughout = false;
    }
}
