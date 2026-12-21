package com.earlink.lab;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PlaybackPrimitivesTest {
    @Test
    public void playbackRequiresVerifiedTrialAndExplicitListeningConsent() {
        PlaybackEligibility gate = new PlaybackEligibility();
        assertFalse(gate.canPlay(true, 2));

        gate.beginTrial();
        assertFalse(gate.canPlay(true, 2));
        gate.completeTrial(true);
        assertFalse(gate.canPlay(true, 2));

        gate.confirmListening(true);
        assertTrue(gate.canPlay(true, 2));
    }

    @Test
    public void failedTrialOrNegativeListeningReportCannotEnablePlayback() {
        PlaybackEligibility failedTrial = new PlaybackEligibility();
        failedTrial.beginTrial();
        failedTrial.completeTrial(false);
        failedTrial.confirmListening(true);
        assertFalse(failedTrial.canPlay(true, 2));

        PlaybackEligibility negativeReport = new PlaybackEligibility();
        negativeReport.beginTrial();
        negativeReport.completeTrial(true);
        negativeReport.confirmListening(false);
        assertFalse(negativeReport.canPlay(true, 2));
    }

    @Test
    public void permissionLossSingleOutputAndRouteChangesBlockPlayback() {
        PlaybackEligibility gate = new PlaybackEligibility();
        gate.beginTrial();
        gate.completeTrial(true);
        gate.confirmListening(true);

        assertFalse(gate.canPlay(false, 2));
        assertFalse(gate.canPlay(true, 1));
        assertTrue(gate.canPlay(true, 2));
        assertFalse(gate.canPlay(true, RouteVerification.MAX_OUTPUTS + 1));

        gate.invalidate();
        assertFalse(gate.canPlay(true, 2));
        gate.confirmListening(true);
        assertFalse(gate.canPlay(true, 2));
    }

    @Test
    public void newTrialResetsPriorConfirmation() {
        PlaybackEligibility gate = new PlaybackEligibility();
        gate.beginTrial();
        gate.completeTrial(true);
        gate.confirmListening(true);
        assertTrue(gate.canPlay(true, 2));

        gate.beginTrial();
        assertFalse(gate.canPlay(true, 2));
    }

    @Test
    public void pcmBufferIsBoundedAndPreservesSampleAlignment() {
        PcmBuffer buffer = new PcmBuffer(6);
        byte[] input = {1, 2, 3, 4, 5, 6, 7, 8};
        assertEquals(6, buffer.capacity());
        assertEquals(6, buffer.write(input, 0, input.length));
        assertEquals(6, buffer.size());
        assertEquals(0, buffer.remainingCapacity());
        assertEquals(0, buffer.write(input, 0, 2));

        byte[] output = new byte[8];
        assertEquals(4, buffer.read(output, 1, 5));
        assertEquals(1, output[1]);
        assertEquals(4, output[4]);
        assertEquals(2, buffer.size());

        assertEquals(2, buffer.write(input, 6, 2));
        assertEquals(4, buffer.size());
        assertEquals(4, buffer.read(output, 0, output.length));
        assertEquals(5, output[0]);
        assertEquals(6, output[1]);
        assertEquals(7, output[2]);
        assertEquals(8, output[3]);
        assertEquals(0, buffer.size());
    }

    @Test
    public void pcmBufferRejectsInvalidCapacityAndRanges() {
        try {
            new PcmBuffer(3);
            throw new AssertionError("Expected odd capacity to fail");
        } catch (IllegalArgumentException expected) {
            // Odd capacities could split 16-bit samples.
        }
        PcmBuffer buffer = new PcmBuffer(4);
        try {
            buffer.write(new byte[2], 1, 2);
            throw new AssertionError("Expected invalid range to fail");
        } catch (IndexOutOfBoundsException expected) {
            // Expected.
        }
        try {
            buffer.read(new byte[2], 0, 3);
            throw new AssertionError("Expected invalid range to fail");
        } catch (IndexOutOfBoundsException expected) {
            // Expected.
        }
    }

    @Test
    public void clearDiscardsQueuedAudio() {
        PcmBuffer buffer = new PcmBuffer(8);
        assertEquals(4, buffer.write(new byte[] {1, 2, 3, 4}, 0, 4));
        buffer.clear();
        assertEquals(0, buffer.size());
        assertEquals(8, buffer.remainingCapacity());
    }
}
