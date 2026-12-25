package com.earlink.lab;

/**
 * Extends AudioTrack's unsigned 32-bit playback head into a monotonic frame count.
 * AudioTrack exposes a signed int, but the hardware counter wraps modulo 2^32.
 */
final class PlaybackHeadCounter {
    private static final long MASK = 0xffff_ffffL;
    private long frames;
    private long previous;

    long update(int rawPosition) {
        long current = Integer.toUnsignedLong(rawPosition);
        frames += (current - previous) & MASK;
        previous = current;
        return frames;
    }
}
