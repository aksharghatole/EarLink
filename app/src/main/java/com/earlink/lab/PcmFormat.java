package com.earlink.lab;

import android.media.AudioFormat;

/** Validated PCM format accepted by the bounded local decoder pipeline. */
final class PcmFormat {
    static final int MAX_SAMPLE_RATE = 192_000;
    static final int MAX_CHANNELS = 2;
    static final int MAX_CHUNK_BYTES = 32 * 1024;

    final int sampleRate;
    final int channelCount;
    final int frameBytes;

    PcmFormat(int sampleRate, int channelCount, int encoding) {
        if (sampleRate < 8_000 || sampleRate > MAX_SAMPLE_RATE) {
            throw new IllegalArgumentException("Unsupported decoded sample rate");
        }
        if (channelCount < 1 || channelCount > MAX_CHANNELS) {
            throw new IllegalArgumentException("Only mono and stereo decoded audio are supported");
        }
        if (encoding != AudioFormat.ENCODING_PCM_16BIT) {
            throw new IllegalArgumentException("Decoder must output signed 16-bit PCM");
        }
        this.sampleRate = sampleRate;
        this.channelCount = channelCount;
        this.frameBytes = channelCount * 2;
    }

    int alignedChunkBytes(int availableBytes) {
        if (availableBytes < 0) throw new IllegalArgumentException("Negative PCM byte count");
        return Math.min(availableBytes, MAX_CHUNK_BYTES) / frameBytes * frameBytes;
    }
}
