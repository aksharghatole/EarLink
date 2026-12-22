package com.earlink.lab;

/**
 * Bounded PCM fan-out for a shared playback timeline.
 *
 * Each output receives the same ordered PCM frames. A slow output applies
 * backpressure to the decoder instead of allowing an unbounded queue or
 * letting faster outputs advance through different source positions.
 */
final class PcmFanOut {
    static final int MAX_OUTPUTS = 4;
    private final PcmBuffer[] outputs;
    private final int frameBytes;
    private boolean closed;

    PcmFanOut(int outputCount, int capacityBytesPerOutput) {
        this(outputCount, capacityBytesPerOutput, 2);
    }

    PcmFanOut(int outputCount, int capacityBytesPerOutput, int frameBytes) {
        if (outputCount < 2 || outputCount > MAX_OUTPUTS) {
            throw new IllegalArgumentException("Output count must be between two and four");
        }
        if (frameBytes != 2 && frameBytes != 4) {
            throw new IllegalArgumentException("PCM frame size must be mono or stereo 16-bit");
        }
        outputs = new PcmBuffer[outputCount];
        this.frameBytes = frameBytes;
        for (int i = 0; i < outputCount; i++) {
            outputs[i] = new PcmBuffer(capacityBytesPerOutput, frameBytes);
        }
    }

    synchronized int outputCount() { return outputs.length; }
    synchronized int capacityBytesPerOutput() { return outputs[0].capacity(); }
    synchronized int frameBytes() { return frameBytes; }

    /** Offers a whole-frame chunk to every output, or to none of them. */
    synchronized boolean offer(byte[] source, int offset, int length) {
        if (closed) return false;
        if (source == null) throw new NullPointerException("PCM source");
        if (offset < 0 || length < 0 || offset > source.length - length) {
            throw new IndexOutOfBoundsException("Invalid PCM range");
        }
        if (length % frameBytes != 0) {
            throw new IllegalArgumentException("PCM chunks must preserve complete decoded frames");
        }
        for (PcmBuffer output : outputs) {
            if (output.remainingCapacity() < length) return false;
        }
        for (PcmBuffer output : outputs) {
            int written = output.write(source, offset, length);
            if (written != length) {
                throw new IllegalStateException("PCM fan-out capacity changed during atomic offer");
            }
        }
        return true;
    }

    synchronized int read(int outputIndex, byte[] destination, int offset, int length) {
        checkOutput(outputIndex);
        return outputs[outputIndex].read(destination, offset, length);
    }

    synchronized int queuedBytes(int outputIndex) {
        checkOutput(outputIndex);
        return outputs[outputIndex].size();
    }

    synchronized void clear() {
        for (PcmBuffer output : outputs) output.clear();
    }

    synchronized void close() {
        closed = true;
        clear();
    }

    synchronized boolean isClosed() { return closed; }

    private void checkOutput(int index) {
        if (index < 0 || index >= outputs.length) {
            throw new IndexOutOfBoundsException("Unknown output index");
        }
    }
}
