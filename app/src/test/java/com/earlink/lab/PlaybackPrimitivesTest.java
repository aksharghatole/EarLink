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
        try {
            new PcmBuffer(PcmBuffer.MAX_CAPACITY_BYTES + 2);
            throw new AssertionError("Expected oversized capacity to fail");
        } catch (IllegalArgumentException expected) {
            // The queue must enforce a hard per-output memory ceiling.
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
    @Test
    public void pcmFanOutDeliversIdenticalOrderedFramesToEveryOutput() {
        PcmFanOut fanOut = new PcmFanOut(2, 8);
        byte[] first = {1, 2, 3, 4};
        byte[] second = {5, 6, 7, 8};
        assertTrue(fanOut.offer(first, 0, first.length));
        assertTrue(fanOut.offer(second, 0, second.length));
        byte[] left = new byte[8];
        byte[] right = new byte[8];
        assertEquals(8, fanOut.read(0, left, 0, left.length));
        assertEquals(8, fanOut.read(1, right, 0, right.length));
        assertEquals(1, left[0]);
        assertEquals(8, left[7]);
        assertEquals(1, right[0]);
        assertEquals(8, right[7]);
    }

    @Test
    public void slowOutputAppliesBackpressureWithoutPartialFanOut() {
        PcmFanOut fanOut = new PcmFanOut(2, 4);
        byte[] first = {1, 2, 3, 4};
        byte[] next = {5, 6};
        assertTrue(fanOut.offer(first, 0, first.length));
        assertEquals(4, fanOut.read(0, new byte[4], 0, 4));
        assertFalse(fanOut.offer(next, 0, next.length));
        assertEquals(0, fanOut.queuedBytes(0));
        assertEquals(4, fanOut.queuedBytes(1));
        assertEquals(4, fanOut.read(1, new byte[4], 0, 4));
        assertTrue(fanOut.offer(next, 0, next.length));
        assertEquals(2, fanOut.queuedBytes(0));
        assertEquals(2, fanOut.queuedBytes(1));
    }

    @Test
    public void pcmFanOutRejectsOddChunksAndClearsOnClose() {
        PcmFanOut fanOut = new PcmFanOut(2, 8);
        try {
            fanOut.offer(new byte[] {1, 2, 3}, 0, 3);
            throw new AssertionError("Expected odd PCM chunk to fail");
        } catch (IllegalArgumentException expected) {
            // A chunk must contain whole 16-bit samples.
        }
        assertTrue(fanOut.offer(new byte[] {1, 2, 3, 4}, 0, 4));
        fanOut.close();
        assertTrue(fanOut.isClosed());
        assertEquals(0, fanOut.queuedBytes(0));
        assertEquals(0, fanOut.queuedBytes(1));
        assertFalse(fanOut.offer(new byte[] {5, 6}, 0, 2));
    }

    @Test
    public void pcmFanOutRejectsOutputCountsAboveTheMemoryBound() {
        try {
            new PcmFanOut(PcmFanOut.MAX_OUTPUTS + 1, 8);
            throw new AssertionError("Expected too many outputs to fail");
        } catch (IllegalArgumentException expected) {
            // Output count is capped so total queue memory has a hard ceiling.
        }
    }

    @Test
    public void pcmFanOutRequiresAtLeastTwoOutputs() {
        try {
            new PcmFanOut(1, 8);
            throw new AssertionError("Expected single-output fan-out to fail");
        } catch (IllegalArgumentException expected) {
            // This primitive is specifically for multi-output playback.
        }
    }


    @Test
    public void fanOutPreservesOrderAcrossRingWrapAndUnevenConsumerReads() {
        PcmFanOut fanOut = new PcmFanOut(2, 6);
        byte[] first = {1, 2, 3, 4};
        byte[] second = {5, 6, 7, 8};

        assertTrue(fanOut.offer(first, 0, first.length));
        byte[] partial = new byte[2];
        assertEquals(2, fanOut.read(0, partial, 0, partial.length));
        assertEquals(1, partial[0]);
        assertEquals(2, partial[1]);

        // The slower output is full, so neither consumer receives this chunk.
        assertFalse(fanOut.offer(second, 0, second.length));
        assertEquals(2, fanOut.queuedBytes(0));
        assertEquals(4, fanOut.queuedBytes(1));

        assertEquals(2, fanOut.read(1, partial, 0, partial.length));
        assertTrue(fanOut.offer(second, 0, second.length));

        byte[] left = new byte[6];
        byte[] right = new byte[6];
        assertEquals(6, fanOut.read(0, left, 0, left.length));
        assertEquals(6, fanOut.read(1, right, 0, right.length));
        for (int i = 0; i < 6; i++) {
            assertEquals(i + 3, left[i]);
            assertEquals(i + 3, right[i]);
        }
    }

    @Test
    public void fanOutAggregateQueueMemoryCannotExceedTwoMiB() {
        PcmFanOut fanOut = new PcmFanOut(
                PcmFanOut.MAX_OUTPUTS, PcmBuffer.MAX_CAPACITY_BYTES);
        assertEquals(4, fanOut.outputCount());
        assertEquals(512 * 1024, fanOut.capacityBytesPerOutput());
        assertTrue(fanOut.offer(new byte[512 * 1024], 0, 512 * 1024));
        for (int i = 0; i < fanOut.outputCount(); i++) {
            assertEquals(512 * 1024, fanOut.queuedBytes(i));
        }
        assertFalse(fanOut.offer(new byte[2], 0, 2));
    }

    @Test
    public void fanOutRejectsInvalidOutputIndexesAndRanges() {
        PcmFanOut fanOut = new PcmFanOut(2, 8);
        try {
            fanOut.read(2, new byte[2], 0, 2);
            throw new AssertionError("Expected invalid output index to fail");
        } catch (IndexOutOfBoundsException expected) {
            // Output indexes are zero-based and bounded by the selected count.
        }
        try {
            fanOut.read(0, new byte[2], 1, 2);
            throw new AssertionError("Expected invalid destination range to fail");
        } catch (IndexOutOfBoundsException expected) {
            // The destination range must be validated before reading queued PCM.
        }
    }


    @Test
    public void pcmBufferPartialReadsAndWritesNeverSplitSixteenBitFrames() {
        PcmBuffer buffer = new PcmBuffer(6);
        byte[] input = {10, 11, 12, 13, 14, 15};
        assertEquals(2, buffer.write(input, 0, 3));
        assertEquals(2, buffer.size());

        byte[] output = new byte[6];
        assertEquals(0, buffer.read(output, 0, 1));
        assertEquals(2, buffer.size());
        assertEquals(2, buffer.read(output, 0, 3));
        assertEquals(10, output[0]);
        assertEquals(11, output[1]);
        assertEquals(0, buffer.size());

        assertEquals(4, buffer.write(input, 2, 4));
        assertEquals(4, buffer.size());
        assertEquals(2, buffer.read(output, 0, 3));
        assertEquals(12, output[0]);
        assertEquals(13, output[1]);
        assertEquals(2, buffer.size());
        assertEquals(2, buffer.read(output, 0, 6));
        assertEquals(14, output[0]);
        assertEquals(15, output[1]);
        assertEquals(0, buffer.size());
    }


    @Test
    public void stereoBufferNeverSplitsFourByteFrames() {
        PcmBuffer buffer = new PcmBuffer(8, 4);
        byte[] input = {1, 2, 3, 4, 5, 6, 7, 8};
        assertEquals(4, buffer.write(input, 0, 6));
        assertEquals(4, buffer.size());

        byte[] output = new byte[8];
        assertEquals(0, buffer.read(output, 0, 2));
        assertEquals(4, buffer.read(output, 0, 6));
        assertEquals(1, output[0]);
        assertEquals(4, output[3]);
        assertEquals(4, buffer.write(input, 4, 4));
        assertEquals(4, buffer.read(output, 0, 8));
        assertEquals(5, output[0]);
        assertEquals(8, output[3]);
    }

    @Test
    public void stereoFanOutRejectsPartialFramesAndKeepsConsumersAligned() {
        PcmFanOut fanOut = new PcmFanOut(2, 8, 4);
        byte[] chunk = {1, 2, 3, 4, 5, 6, 7, 8};
        try {
            fanOut.offer(chunk, 0, 2);
            throw new AssertionError("Expected incomplete stereo frame rejection");
        } catch (IllegalArgumentException expected) {
            // A stereo frame contains both 16-bit channel samples.
        }
        assertTrue(fanOut.offer(chunk, 0, chunk.length));
        byte[] left = new byte[8];
        byte[] right = new byte[8];
        assertEquals(4, fanOut.read(0, left, 0, 6));
        assertEquals(0, fanOut.read(1, right, 0, 2));
        assertEquals(8, fanOut.read(1, right, 0, 8));
        assertEquals(4, fanOut.read(0, left, 4, 4));
        for (int i = 0; i < 8; i++) {
            assertEquals(chunk[i], right[i]);
        }
        assertEquals(5, left[4]);
        assertEquals(8, left[7]);
    }

    @Test
    public void stereoBufferRejectsCapacityThatCannotHoldWholeFrames() {
        try {
            new PcmBuffer(6, 4);
            throw new AssertionError("Expected incomplete-frame capacity rejection");
        } catch (IllegalArgumentException expected) {
            // Queue capacity must be a whole number of PCM frames.
        }
    }
    @Test
    public void playbackTargetsRequireDistinctRoutes() {
        PlaybackTargetPolicy.requireDistinctRouteIds(11, 12);
        PlaybackTargetPolicy.requireDistinctRouteIds(11, 12, 13, 14);
        assertRouteIdsRejected(11);
        assertRouteIdsRejected(11, 11);
        assertRouteIdsRejected(11, 12, 11);
        assertRouteIdsRejected(11, 12, 13, 14, 15);
    }

    private static void assertRouteIdsRejected(int... routeIds) {
        try {
            PlaybackTargetPolicy.requireDistinctRouteIds(routeIds);
            throw new AssertionError("Expected invalid playback routes to be rejected");
        } catch (IllegalArgumentException expected) {
            // Duplicate or out-of-range route selections must fail closed.
        }
    }


    @Test
    public void playbackHeadCounterExtendsSignedBoundaryAndUnsignedWrap() {
        PlaybackHeadCounter counter = new PlaybackHeadCounter();
        assertEquals(0x7fff_fff0L, counter.update(0x7fff_fff0));
        assertEquals(0x8000_0010L, counter.update(0x8000_0010));
        assertEquals(0xffff_fff0L, counter.update(0xffff_fff0));
        assertEquals(0x1_0000_0010L, counter.update(0x0000_0010));
        assertEquals(0x1_0000_1010L, counter.update(0x0000_1010));
    }

    @Test
    public void playbackHeadCounterHandlesMultipleWrapsAndRepeatedSamples() {
        PlaybackHeadCounter counter = new PlaybackHeadCounter();
        assertEquals(0, counter.update(0));
        assertEquals(0xffff_fff0L, counter.update(0xffff_fff0));
        assertEquals(0x1_0000_0010L, counter.update(0x10));
        assertEquals(0x1_0000_0010L, counter.update(0x10));
        assertEquals(0x1_0000_0020L, counter.update(0x20));
        assertEquals(0x1_ffff_fff0L, counter.update(0xffff_fff0));
        assertEquals(0x2_0000_0010L, counter.update(0x10));
    }
}
