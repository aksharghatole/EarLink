package com.earlink.lab;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

public class TrialDiagnosticsTest {
    @Test public void incompleteTrialReportsNoSampleAndInterruption() {
        TrialDiagnostics summary = new TrialDiagnostics(2);
        summary.close("Bluetooth permission lost", 200);
        String report = summary.render();
        assertTrue(report.contains("Trial state: Interrupted"));
        assertTrue(report.contains("Requested outputs: 2"));
        assertTrue(report.contains("Latest observed matches: No sample"));
        assertTrue(report.contains("Route samples: 0"));
        assertTrue(report.contains("Fewest matching outputs: No sample"));
        assertTrue(report.contains("Duration (ms): 200"));
        assertTrue(report.contains("Interruption/invalidation: Bluetooth permission lost"));
        assertTrue(report.contains("Manual listening result: Not recorded"));
    }

    @Test public void completedSoftwareMatchIsSeparateFromManualListening() {
        TrialDiagnostics summary = new TrialDiagnostics(2);
        summary.recordSample(2, 15000);
        summary.finish(true, 15000);
        assertTrue(summary.render().contains("Software route result: Distinct requested routes reported"));
        assertTrue(summary.render().contains("Manual listening result: Not recorded"));
        summary.recordListening(true);
        summary.close("Listening result recorded", 22000);
        String report = summary.render();
        assertTrue(report.contains("Trial state: Completed"));
        assertTrue(report.contains("Manual listening result: All selected audible (user reported)"));
        assertTrue(report.contains("Duration (ms): 15000"));
        assertFalse(report.contains("22000"));
    }

    @Test public void invalidatedTrialRetainsHistoricalSoftwareResultButRejectsLateAnswer() {
        TrialDiagnostics summary = new TrialDiagnostics(3);
        summary.recordSample(3, 15000);
        summary.finish(true, 15000);
        summary.close("Selected output disconnected", 18000);
        summary.recordListening(true);
        String report = summary.render();
        assertTrue(report.contains("Trial state: Invalidated"));
        assertTrue(report.contains("Latest observed matches: 3/3"));
        assertTrue(report.contains("Software route result: Distinct requested routes reported"));
        assertTrue(report.contains("Interruption/invalidation: Selected output disconnected"));
        assertTrue(report.contains("Manual listening result: Not recorded"));
    }

    @Test public void disconnectedOutputInvalidatesUnansweredNegativeResult() {
        TrialDiagnostics summary = new TrialDiagnostics(2);
        summary.recordSample(1, 15000);
        summary.finish(false, 15000);
        summary.close("Selected output disconnected; refresh and repeat the test", 16500);
        summary.recordListening(false);
        String report = summary.render();
        assertTrue(report.contains("Trial state: Invalidated"));
        assertTrue(report.contains("Manual listening result: Not recorded"));
        assertTrue(report.contains("Interruption/invalidation: Selected output disconnected"));
    }

    @Test public void failedVerificationIsNotRecoveredByFinalMatchingSample() {
        TrialDiagnostics summary = new TrialDiagnostics(2);
        summary.recordSample(1, 3000);
        summary.recordSample(2, 15000);
        summary.finish(false, 15000);
        summary.recordSample(0, 16000); // Late polls must not alter the completed report.
        summary.recordListening(true);
        assertTrue(summary.render().contains("Latest observed matches: 2/2"));
        assertTrue(summary.render().contains("Route samples: 2"));
        assertTrue(summary.render().contains("Fewest matching outputs: 1/2"));
        assertTrue(summary.render().contains("Software route result: Failed"));
        assertTrue(summary.render().contains("Manual listening result: Not recorded"));
        summary.recordListening(false);
        assertTrue(summary.render().contains("Manual listening result: Not all selected audible (user reported)"));
    }

    @Test public void verifiedFlagCannotOverrideEarlierMismatch() {
        TrialDiagnostics summary = new TrialDiagnostics(2);
        summary.recordSample(1, 2000);
        summary.recordSample(2, 15000);
        summary.finish(true, 15000);
        summary.recordListening(true);
        assertTrue(summary.render().contains("Software route result: Failed"));
        assertTrue(summary.render().contains("Manual listening result: Not recorded"));
    }

    @Test public void settlingMismatchDoesNotDisqualifyStableVerifiedRoutes() {
        TrialDiagnostics summary = new TrialDiagnostics(2);
        summary.recordSample(0, 1000);
        summary.recordSample(2, 2000);
        summary.recordSample(2, 15000);
        summary.finish(true, 15000);
        summary.recordListening(true);
        String report = summary.render();
        assertTrue(report.contains("Fewest matching outputs: 0/2"));
        assertTrue(report.contains("Post-settling samples: 2"));
        assertTrue(report.contains("Fewest post-settling matches: 2/2"));
        assertTrue(report.contains("Software route result: Distinct requested routes reported"));
        assertTrue(report.contains("Manual listening result: All selected audible"));
    }

    @Test public void oneOutputCannotProducePositiveVerification() {
        TrialDiagnostics summary = new TrialDiagnostics(1);
        summary.recordSample(1, 15000);
        summary.finish(true, 15000);
        assertTrue(summary.render().contains("Software route result: Failed"));
    }
    @Test public void singleHeadsetAndSpeakerFallbackRemainNegativeInCopiedDiagnostics() {
        TrialDiagnostics summary = new TrialDiagnostics(2);
        summary.recordSample(1, 2500);
        summary.finish(false, 3000);
        String report = summary.render();
        assertTrue(report.contains("Requested outputs: 2"));
        assertTrue(report.contains("Latest observed matches: 1/2"));
        assertTrue(report.contains("Fewest post-settling matches: 1/2"));
        assertTrue(report.contains("Software route result: Failed"));
        assertTrue(report.contains("Manual listening result: Not recorded"));
    }

    @Test public void routeChangeDuringTrialIsRetainedAsFailedObservedHistory() {
        RouteVerification verification = new RouteVerification(2);
        TrialDiagnostics summary = new TrialDiagnostics(2);
        verification.recordPoll(true);
        summary.recordSample(2, 2500);
        verification.recordPoll(false); // One selected output falls back during the trial.
        summary.recordSample(1, 3000);
        verification.recordPoll(true); // A later match must not erase the route change.
        summary.recordSample(2, 3500);
        boolean canConfirm = verification.canConfirm(true, true);
        summary.finish(canConfirm, 3500);
        assertFalse(canConfirm);
        String report = summary.render();
        assertTrue(report.contains("Requested outputs: 2"));
        assertTrue(report.contains("Latest observed matches: 2/2"));
        assertTrue(report.contains("Fewest post-settling matches: 1/2"));
        assertTrue(report.contains("Software route result: Failed"));
        assertTrue(report.contains("Manual listening result: Not recorded"));
    }

    @Test public void rejectedPreferredRouteIsReportedAsInterruptedWithoutObservedMatch() {
        TrialDiagnostics summary = new TrialDiagnostics(2);
        summary.close("Android rejected a requested audio route; no tone played", 0);
        String report = summary.render();
        assertTrue(report.contains("Trial state: Interrupted"));
        assertTrue(report.contains("Requested outputs: 2"));
        assertTrue(report.contains("Latest observed matches: No sample"));
        assertTrue(report.contains("Interruption/invalidation: Android rejected a requested audio route"));
        assertTrue(report.contains("Manual listening result: Not recorded"));
    }
}
