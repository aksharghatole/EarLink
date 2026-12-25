package com.earlink.lab;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.media.AudioFormat;
import android.media.MediaExtractor;
import android.content.res.AssetFileDescriptor;
import java.io.IOException;
import org.junit.Test;

public class LocalAudioDecoderTest {
    @Test
    public void pcmFormatAlignsBoundedMonoAndStereoChunks() {
        PcmFormat mono = new PcmFormat(48_000, 1, AudioFormat.ENCODING_PCM_16BIT);
        PcmFormat stereo = new PcmFormat(44_100, 2, AudioFormat.ENCODING_PCM_16BIT);
        assertEquals(2, mono.frameBytes);
        assertEquals(4, stereo.frameBytes);
        assertEquals(PcmFormat.MAX_CHUNK_BYTES, mono.alignedChunkBytes(40_000));
        assertEquals(32_768, stereo.alignedChunkBytes(32_771));
        assertEquals(8, stereo.alignedChunkBytes(11));
        assertEquals(0, stereo.alignedChunkBytes(3));
    }

    @Test
    public void pcmChunkAlignmentHoldsAcrossAvailableByteBoundaries() {
        for (int channels = 1; channels <= 2; channels++) {
            PcmFormat format = new PcmFormat(
                    48_000, channels, AudioFormat.ENCODING_PCM_16BIT);
            for (int available = 0; available <= PcmFormat.MAX_CHUNK_BYTES * 2 + 7;
                    available++) {
                int chunk = format.alignedChunkBytes(available);
                assertTrue(chunk >= 0);
                assertTrue(chunk <= PcmFormat.MAX_CHUNK_BYTES);
                assertTrue(chunk <= available);
                assertEquals(0, chunk % format.frameBytes);
                assertTrue(available - chunk < format.frameBytes
                        || chunk == PcmFormat.MAX_CHUNK_BYTES);
            }
        }
    }

    @Test
    public void pcmFormatRejectsNegativeAvailableByteCount() {
        PcmFormat stereo = new PcmFormat(48_000, 2, AudioFormat.ENCODING_PCM_16BIT);
        try {
            stereo.alignedChunkBytes(-1);
            throw new AssertionError("Expected negative PCM length rejection");
        } catch (IllegalArgumentException expected) {
            // Negative decoder output lengths must fail closed.
        }
    }

    @Test
    public void pcmFormatRejectsUnsupportedRatesChannelsAndEncoding() {
        assertPcmFormatRejected(7_999, 1, AudioFormat.ENCODING_PCM_16BIT);
        assertPcmFormatRejected(192_001, 1, AudioFormat.ENCODING_PCM_16BIT);
        assertPcmFormatRejected(48_000, 0, AudioFormat.ENCODING_PCM_16BIT);
        assertPcmFormatRejected(48_000, 3, AudioFormat.ENCODING_PCM_16BIT);
        assertPcmFormatRejected(48_000, 2, AudioFormat.ENCODING_PCM_FLOAT);
    }

    @Test
    public void unknownLengthDocumentsUseWholeDescriptorOnlyAtZeroOffset() throws Exception {
        assertTrue(LocalAudioDecoder.useWholeFileDescriptor(
                0, AssetFileDescriptor.UNKNOWN_LENGTH));
        assertFalse(LocalAudioDecoder.useWholeFileDescriptor(0, 128));
        assertDescriptorRangeRejected(1, AssetFileDescriptor.UNKNOWN_LENGTH);
        assertDescriptorRangeRejected(-1, 128);
        assertDescriptorRangeRejected(0, 0);
        assertDescriptorRangeRejected(0, -2);
        assertDescriptorRangeRejected(Long.MAX_VALUE - 4, 8);
    }

    private static void assertDescriptorRangeRejected(long offset, long length) {
        try {
            LocalAudioDecoder.useWholeFileDescriptor(offset, length);
            throw new AssertionError("Expected invalid document descriptor range rejection");
        } catch (IOException expected) {
            // Unknown lengths cannot safely be combined with a non-zero subrange.
        }
    }

    @Test
    public void decoderOutputRangeMustStayInsideBufferCapacity() throws Exception {
        LocalAudioDecoder.validateOutputRange(0, 0, 16);
        LocalAudioDecoder.validateOutputRange(4, 12, 16);
        assertOutputRangeRejected(-1, 1, 16);
        assertOutputRangeRejected(0, -1, 16);
        assertOutputRangeRejected(15, 2, 16);
        assertOutputRangeRejected(Integer.MAX_VALUE, 1, Integer.MAX_VALUE);
        assertOutputRangeRejected(0, 1, -1);
    }

    private static void assertOutputRangeRejected(int offset, int size, int capacity) {
        try {
            LocalAudioDecoder.validateOutputRange(offset, size, capacity);
            throw new AssertionError("Expected decoder output range rejection");
        } catch (IOException expected) {
            // Never trust codec-provided offsets or lengths outside its buffer.
        }
    }

    @Test
    public void compressedSamplesMustFitInputBoundAndBeUnencrypted() throws Exception {
        LocalAudioDecoder.validateCompressedSample(256 * 1024, 0, 256 * 1024);
        assertSampleRejected(256 * 1024 + 1, 0, 512 * 1024);
        assertSampleRejected(128 * 1024, 0, 64 * 1024);
        assertSampleRejected(1024, MediaExtractor.SAMPLE_FLAG_ENCRYPTED, 256 * 1024);
        assertSampleRejected(0, 0, 256 * 1024);
    }

    @Test
    public void pcmChunksNeverExceedTheConfiguredBound() {
        PcmFormat stereo = new PcmFormat(48_000, 2, AudioFormat.ENCODING_PCM_16BIT);
        int chunk = stereo.alignedChunkBytes(Integer.MAX_VALUE);
        assertTrue(chunk <= PcmFormat.MAX_CHUNK_BYTES);
        assertEquals(0, chunk % stereo.frameBytes);
        assertFalse(chunk > Integer.MAX_VALUE);
    }

    private static void assertSampleRejected(long size, int flags, int capacity) {
        try {
            LocalAudioDecoder.validateCompressedSample(size, flags, capacity);
            throw new AssertionError("Expected compressed sample rejection");
        } catch (IOException expected) {
            // Invalid, encrypted or oversized compressed data must fail closed.
        }
    }

    private static void assertPcmFormatRejected(int rate, int channels, int encoding) {
        try {
            new PcmFormat(rate, channels, encoding);
            throw new AssertionError("Expected unsupported PCM format rejection");
        } catch (IllegalArgumentException expected) {
            // Unsupported decoded PCM must never reach a playback track.
        }
    }
}
