package com.earlink.lab;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RouteVerificationTest {
    @Test
    public void startRequiresPermissionAndAtLeastTwoDistinctRequestedOutputs() {
        assertFalse(RouteVerification.canStart(false, 2));
        assertFalse(RouteVerification.canStart(true, 0));
        assertFalse(RouteVerification.canStart(true, 1));
        assertTrue(RouteVerification.canStart(true, 2));
        assertTrue(RouteVerification.canStart(true, 3));
        assertTrue(RouteVerification.canStart(true, 4));
        assertFalse(RouteVerification.canStart(true, 5));
    }

    @Test
    public void rejectedPreferenceCannotVerifyEvenWhenObservedIdMatches() {
        assertFalse(RouteVerification.routeMatches(false, 7, 7));
        assertFalse(RouteVerification.routeMatches(true, 7, null));
        assertFalse(RouteVerification.routeMatches(true, 7, 1));
        assertTrue(RouteVerification.routeMatches(true, 7, 7));
        RouteVerification verification = new RouteVerification(2);
        verification.recordPoll(RouteVerification.routeMatches(false, 7, 7));
        verification.recordPoll(true);
        assertFalse(verification.canConfirm(true, true));
    }

    @Test
    public void requiresCompletedTrialAndMatchingSamples() {
        RouteVerification verification = new RouteVerification(2);

        verification.recordPoll(true);
        assertFalse(verification.canConfirm(false, true));
        assertTrue(verification.canConfirm(true, true));
    }

    @Test
    public void oneMismatchPermanentlyDisqualifiesPositiveResult() {
        RouteVerification verification = new RouteVerification(2);

        verification.recordPoll(true);
        verification.recordPoll(false);
        verification.recordPoll(true);

        assertFalse(verification.canConfirm(true, true));
    }

    @Test
    public void requiresAtLeastTwoRequestedRoutesAndARecordedSample() {
        RouteVerification oneRoute = new RouteVerification(1);
        oneRoute.recordPoll(true);
        assertFalse(oneRoute.canConfirm(true, true));

        RouteVerification tooManyRoutes = new RouteVerification(RouteVerification.MAX_OUTPUTS + 1);
        tooManyRoutes.recordPoll(true);
        assertFalse(tooManyRoutes.canConfirm(true, true));

        RouteVerification noSamples = new RouteVerification(2);
        assertFalse(noSamples.canConfirm(true, true));
    }

    @Test
    public void finalMismatchAndInvalidatedSessionCannotConfirm() {
        RouteVerification finalMismatch = new RouteVerification(2);
        finalMismatch.recordPoll(true);
        assertFalse(finalMismatch.canConfirm(true, false));

        RouteVerification invalidated = new RouteVerification(2);
        invalidated.recordPoll(true);
        invalidated.invalidate();
        assertFalse(invalidated.canConfirm(true, true));
    }
    @Test
    public void lateMatchingPollsCannotReviveInvalidatedTrial() {
        RouteVerification invalidated = new RouteVerification(2);
        invalidated.recordPoll(true);
        invalidated.invalidate();
        invalidated.recordPoll(true);
        invalidated.recordPoll(true);
        assertFalse(invalidated.canConfirm(true, true));

        RouteVerification fresh = new RouteVerification(2);
        assertFalse(fresh.canConfirm(true, true));
        fresh.recordPoll(true);
        assertTrue(fresh.canConfirm(true, true));
    }

    @Test
    public void speakerFallbackAfterMatchingSampleCannotBeRecovered() {
        RouteVerification verification = new RouteVerification(2);
        verification.recordPoll(true);
        verification.recordPoll(RouteVerification.routeMatches(true, 7, 1));
        verification.recordPoll(RouteVerification.routeMatches(true, 7, 7));
        assertFalse(verification.canConfirm(true, true));
    }

    @Test
    public void missingObservedRouteDisqualifiesTrialEvenAfterReconnect() {
        RouteVerification verification = new RouteVerification(2);
        verification.recordPoll(true);
        verification.recordPoll(RouteVerification.routeMatches(true, 7, null));
        verification.recordPoll(true);
        assertFalse(verification.canConfirm(true, true));
    }

    @Test
    public void permissionLossAfterCompletedTrialClearsConfirmation() {
        RouteVerification verification = new RouteVerification(2);
        verification.recordPoll(true);
        assertTrue(verification.canConfirm(true, true));
        // MainActivity stops and invalidates the trial on permission loss.
        verification.invalidate();
        assertFalse(verification.canConfirm(true, true));
    }
}
