package com.earlink.lab;

/**
 * Session-scoped gate for local multi-output playback.
 *
 * A route check alone is not consent: playback requires a completed verified
 * trial and an explicit positive listening confirmation. Any route/session
 * change invalidates the gate and requires a fresh trial.
 */
final class PlaybackEligibility {
    private enum State { IDLE, TRIAL, VERIFIED, CONFIRMED, INVALIDATED }

    private State state = State.IDLE;

    void beginTrial() {
        state = State.TRIAL;
    }

    void completeTrial(boolean distinctRoutesMatchedThroughout) {
        if (state != State.TRIAL) return;
        state = distinctRoutesMatchedThroughout ? State.VERIFIED : State.INVALIDATED;
    }

    void confirmListening(boolean allSelectedOutputsAudible) {
        if (state != State.VERIFIED) return;
        state = allSelectedOutputsAudible ? State.CONFIRMED : State.INVALIDATED;
    }

    void invalidate() {
        state = State.INVALIDATED;
    }

    boolean canPlay(boolean permissionGranted, int selectedOutputCount) {
        return state == State.CONFIRMED
                && permissionGranted
                && selectedOutputCount >= 2
                && selectedOutputCount <= RouteVerification.MAX_OUTPUTS;
    }
}
