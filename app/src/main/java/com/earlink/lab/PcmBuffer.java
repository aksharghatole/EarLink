package com.earlink.lab;

/**
 * A bounded, non-blocking byte FIFO for decoded PCM frames.
 *
 * Callers may offer partial data when capacity is low and drain it from the
 * playback worker. The class never grows its backing array after construction.
 */
final class PcmBuffer {
    static final int MAX_CAPACITY_BYTES = 512 * 1024;
    private final byte[] data;
    private final int frameBytes;
    private int readPosition;
    private int writePosition;
    private int size;

    PcmBuffer(int capacityBytes) {
        this(capacityBytes, 2);
    }

    PcmBuffer(int capacityBytes, int frameBytes) {
        if (frameBytes <= 0 || frameBytes > 4
                || capacityBytes <= 0 || capacityBytes % frameBytes != 0
                || capacityBytes > MAX_CAPACITY_BYTES) {
            throw new IllegalArgumentException(
                    "PCM capacity must contain whole mono/stereo 16-bit frames and stay within 512 KiB");
        }
        data = new byte[capacityBytes];
        this.frameBytes = frameBytes;
    }

    synchronized int capacity() { return data.length; }
    synchronized int size() { return size; }
    synchronized int remainingCapacity() { return data.length - size; }

    synchronized int write(byte[] source, int offset, int length) {
        checkRange(source, offset, length);
        int accepted = Math.min(length, data.length - size);
        accepted = accepted / frameBytes * frameBytes;
        for (int i = 0; i < accepted; i++) {
            data[writePosition] = source[offset + i];
            writePosition = (writePosition + 1) % data.length;
        }
        size += accepted;
        return accepted;
    }

    synchronized int read(byte[] destination, int offset, int length) {
        checkRange(destination, offset, length);
        int copied = Math.min(length, size);
        copied = copied / frameBytes * frameBytes;
        for (int i = 0; i < copied; i++) {
            destination[offset + i] = data[readPosition];
            readPosition = (readPosition + 1) % data.length;
        }
        size -= copied;
        return copied;
    }

    synchronized void clear() {
        readPosition = 0;
        writePosition = 0;
        size = 0;
    }

    private static void checkRange(byte[] array, int offset, int length) {
        if (array == null) throw new NullPointerException("PCM array");
        if (offset < 0 || length < 0 || offset > array.length - length) {
            throw new IndexOutOfBoundsException("Invalid PCM range");
        }
    }
}
