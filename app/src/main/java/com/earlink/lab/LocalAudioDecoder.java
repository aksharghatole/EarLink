package com.earlink.lab;

import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded local-document decoder. Call decode() from a worker thread. */
final class LocalAudioDecoder {
    interface PcmSink {
        /** Return false to apply backpressure and retry this chunk. */
        boolean onPcm(byte[] bytes, int length, PcmFormat format) throws InterruptedException;
    }

    private static final long CODEC_TIMEOUT_US = 10_000;
    private static final int MAX_INPUT_BYTES = 256 * 1024;

    private final ContentResolver resolver;
    private final Uri source;
    private final PcmSink sink;
    private final AtomicBoolean cancelled = new AtomicBoolean();

    LocalAudioDecoder(ContentResolver resolver, Uri source, PcmSink sink) {
        if (resolver == null || source == null || sink == null) {
            throw new IllegalArgumentException("A document URI and PCM sink are required");
        }
        this.resolver = resolver;
        this.source = source;
        this.sink = sink;
    }

    void cancel() { cancelled.set(true); }

    boolean decode() throws IOException, InterruptedException {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        AssetFileDescriptor descriptor = null;
        boolean codecStarted = false;
        try {
            if (cancelled.get()) return false;
            descriptor = resolver.openAssetFileDescriptor(source, "r");
            if (descriptor == null) throw new IOException("Selected audio document is unavailable");
            if (cancelled.get()) return false;
            long startOffset = descriptor.getStartOffset();
            long length = descriptor.getLength();
            if (useWholeFileDescriptor(startOffset, length)) {
                // Some document providers report UNKNOWN_LENGTH. The ranged overload
                // rejects that sentinel; use the descriptor overload when it starts at 0.
                extractor.setDataSource(descriptor.getFileDescriptor());
            } else {
                extractor.setDataSource(descriptor.getFileDescriptor(), startOffset, length);
            }

            int audioTrack = -1;
            MediaFormat inputFormat = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat candidate = extractor.getTrackFormat(i);
                String mime = candidate.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    audioTrack = i;
                    inputFormat = candidate;
                    break;
                }
            }
            if (audioTrack < 0 || inputFormat == null) {
                throw new IOException("The selected document contains no supported audio track");
            }
            String mime = inputFormat.getString(MediaFormat.KEY_MIME);
            if (mime == null) throw new IOException("Audio codec format is unavailable");
            extractor.selectTrack(audioTrack);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(inputFormat, null, null, 0);
            codec.start();
            codecStarted = true;

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            PcmFormat pcmFormat = null;
            while (!outputDone && !cancelled.get()) {
                if (!inputDone) {
                    int inputIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US);
                    if (inputIndex >= 0) {
                        ByteBuffer input = codec.getInputBuffer(inputIndex);
                        if (input == null) throw new IOException("Decoder input buffer unavailable");
                        input.clear();
                        long declaredSize = extractor.getSampleSize();
                        if (declaredSize < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            validateCompressedSample(
                                    declaredSize, extractor.getSampleFlags(), input.capacity());
                            int sampleSize = extractor.readSampleData(input, 0);
                            if (sampleSize != declaredSize) {
                                throw new IOException("Compressed sample size changed while reading");
                            }
                            long timestamp = extractor.getSampleTime();
                            codec.queueInputBuffer(inputIndex, 0, sampleSize,
                                    Math.max(0, timestamp), 0);
                            extractor.advance();
                        }
                    }
                }

                int outputIndex = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US);
                if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    pcmFormat = readPcmFormat(codec.getOutputFormat());
                } else if (outputIndex >= 0) {
                    try {
                        if (info.size > 0) {
                            if (pcmFormat == null) pcmFormat = readPcmFormat(codec.getOutputFormat());
                            ByteBuffer output = codec.getOutputBuffer(outputIndex);
                            if (output == null) throw new IOException("Decoder output buffer unavailable");
                            validateOutputRange(info.offset, info.size, output.capacity());
                            output.position(info.offset);
                            output.limit(info.offset + info.size);
                            drainOutput(output, pcmFormat);
                        }
                        outputDone = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    } finally {
                        codec.releaseOutputBuffer(outputIndex, false);
                    }
                }
            }
            return !cancelled.get() && outputDone;
        } finally {
            if (codec != null) {
                if (codecStarted) {
                    try { codec.stop(); } catch (RuntimeException ignored) { }
                }
                try { codec.release(); } catch (RuntimeException ignored) { }
            }
            try { extractor.release(); } catch (RuntimeException ignored) { }
            if (descriptor != null) {
                try { descriptor.close(); } catch (IOException ignored) { }
            }
        }
    }

    static boolean useWholeFileDescriptor(long startOffset, long length) throws IOException {
        if (startOffset < 0) throw new IOException("Audio document has an invalid start offset");
        if (length == AssetFileDescriptor.UNKNOWN_LENGTH) {
            if (startOffset != 0) {
                throw new IOException("Audio document length is unknown and its data starts at a non-zero offset");
            }
            return true;
        }
        if (length <= 0 || startOffset > Long.MAX_VALUE - length) {
            throw new IOException("Selected audio document has an invalid descriptor range");
        }
        return false;
    }

    static void validateOutputRange(int offset, int size, int capacity) throws IOException {
        if (offset < 0 || size < 0 || capacity < 0
                || offset > capacity || size > capacity - offset) {
            throw new IOException("Decoder returned an invalid output buffer range");
        }
    }

    static void validateCompressedSample(long sampleSize, int flags, int inputCapacity)
            throws IOException {
        if ((flags & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0) {
            throw new IOException("Encrypted audio is not supported");
        }
        if (sampleSize <= 0 || sampleSize > inputCapacity || sampleSize > MAX_INPUT_BYTES) {
            throw new IOException("Compressed audio sample exceeds the decoder input bound");
        }
    }

    private PcmFormat readPcmFormat(MediaFormat format) throws IOException {
        try {
            int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int encoding = format.containsKey(MediaFormat.KEY_PCM_ENCODING)
                    ? format.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    : AudioFormat.ENCODING_PCM_16BIT;
            return new PcmFormat(rate, channels, encoding);
        } catch (RuntimeException e) {
            throw new IOException("Decoded PCM format is unsupported", e);
        }
    }

    private void drainOutput(ByteBuffer output, PcmFormat format)
            throws IOException, InterruptedException {
        while (output.hasRemaining() && !cancelled.get()) {
            int count = format.alignedChunkBytes(output.remaining());
            if (count <= 0) throw new IOException("Decoder returned an incomplete PCM frame");
            byte[] chunk = new byte[count];
            output.get(chunk);
            while (!cancelled.get() && !sink.onPcm(chunk, chunk.length, format)) {
                Thread.sleep(5);
            }
        }
    }
}
