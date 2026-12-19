package com.earlink.lab;

/**
 * A single session's copy-safe summary. Device names, IDs and addresses never
 * enter this model. Software routing and the listener's report are independent.
 */
final class TrialDiagnostics {
    private final int requested;
    private int latestMatches = -1;
    private int minimumMatches = -1;
    private int samples;
    private int verifiedWindowSamples;
    private int minimumVerifiedWindowMatches = -1;
    private long durationMs;
    private String software = "Not completed";
    private String listening = "Not recorded";
    private String state = "In progress";
    private String failure = "None recorded";
    private String interruption = "None";

    TrialDiagnostics(int requested) {
        this.requested = requested;
    }

    void recordSample(int matched, long elapsedMs) {
        if (!state.equals("In progress")) return;
        latestMatches = matched;
        minimumMatches = samples == 0 ? matched : Math.min(minimumMatches, matched);
        samples++;
        if (elapsedMs >= RouteVerification.SETTLE_MILLIS) {
            minimumVerifiedWindowMatches = verifiedWindowSamples == 0 ? matched : Math.min(minimumVerifiedWindowMatches, matched);
            verifiedWindowSamples++;
        }
        durationMs = Math.max(durationMs, elapsedMs);
    }

    void finish(boolean verified, long elapsedMs) {
        if (!state.equals("In progress")) return;
        durationMs = Math.max(durationMs, elapsedMs);
        state = "Completed";
        if (verified && requested >= 2 && verifiedWindowSamples > 0 && minimumVerifiedWindowMatches == requested && latestMatches == requested) {
            software = "Distinct requested routes reported";
        } else {
            software = "Failed";
            failure = "One or more required route samples did not verify";
        }
    }

    void recordListening(boolean audible) {
        if (!state.equals("Completed") || !listening.equals("Not recorded")) return;
        if (audible && !software.equals("Distinct requested routes reported")) return;
        listening = audible ? "All selected audible (user reported)" : "Not all selected audible (user reported)";
    }

    void close(String reason, long elapsedMs) {
        if (state.equals("In progress")) {
            durationMs = Math.max(durationMs, elapsedMs);
            state = "Interrupted";
            interruption = reason;
        } else if (state.equals("Completed") && listening.equals("Not recorded")) {
            // A completed software trial remains a historical observation,
            // but any unrecorded listening confirmation is now invalid.
            state = "Invalidated";
            interruption = reason;
        }
    }

    String render() {
        return "Trial state: " + state
                + "\nRequested outputs: " + requested
                + "\nLatest observed matches: " + (latestMatches < 0 ? "No sample" : latestMatches + "/" + requested)
                + "\nRoute samples: " + samples
                + "\nFewest matching outputs: " + (samples == 0 ? "No sample" : minimumMatches + "/" + requested)
                + "\nPost-settling samples: " + verifiedWindowSamples
                + "\nFewest post-settling matches: " + (verifiedWindowSamples == 0 ? "No sample" : minimumVerifiedWindowMatches + "/" + requested)
                + "\nDuration (ms): " + durationMs
                + "\nSoftware route result: " + software
                + "\nRoute failure: " + failure
                + "\nInterruption/invalidation: " + interruption
                + "\nManual listening result: " + listening
                + "\nSoftware observations do not establish acoustic synchronization.";
    }
}
