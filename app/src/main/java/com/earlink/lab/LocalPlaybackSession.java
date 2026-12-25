package com.earlink.lab;

import android.content.ContentResolver;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.AudioDeviceInfo;
import android.net.Uri;
import android.os.SystemClock;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Foreground-only fan-out session for a user-selected local audio document.
 * The decoder feeds one bounded queue per output; slow tracks backpressure the
 * decoder so every output consumes the same source frames.
 */
final class LocalPlaybackSession {
    interface Listener {
        void onFinished(Throwable failure);
    }

    private static final int QUEUE_BYTES_PER_OUTPUT = 128 * 1024;
    private static final int WORKER_READ_BYTES = 16 * 1024;
    private static final long ROUTE_TIMEOUT_MS = 3_000;

    private final ContentResolver resolver;
    private final Uri source;
    private final List<AudioDeviceInfo> targets;
    private final Listener listener;
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();
    private final CountDownLatch workersDone;
    private final AtomicLongArray framesWritten;
    private final PlaybackHeadCounter[] playbackHeads;
    private final List<AudioTrack> tracks = new ArrayList<>();
    private volatile PcmFanOut fanOut;
    private volatile LocalAudioDecoder decoder;
    private volatile boolean decodingFinished;
    private volatile boolean started;
    private volatile boolean paused;

    LocalPlaybackSession(ContentResolver resolver, Uri source,
            List<AudioDeviceInfo> targets, Listener listener) {
        if (resolver == null || source == null || targets == null || listener == null) {
            throw new IllegalArgumentException("A local source, outputs and listener are required");
        }
        int[] routeIds = new int[targets.size()];
        for (int i = 0; i < targets.size(); i++) {
            AudioDeviceInfo target = targets.get(i);
            if (target == null) throw new IllegalArgumentException("Audio outputs cannot be null");
            routeIds[i] = target.getId();
        }
        PlaybackTargetPolicy.requireDistinctRouteIds(routeIds);
        this.resolver = resolver;
        this.source = source;
        this.targets = Collections.unmodifiableList(new ArrayList<>(targets));
        this.listener = listener;
        this.workersDone = new CountDownLatch(targets.size());
        this.framesWritten = new AtomicLongArray(targets.size());
        this.playbackHeads = new PlaybackHeadCounter[targets.size()];
        for (int i = 0; i < playbackHeads.length; i++) playbackHeads[i] = new PlaybackHeadCounter();
    }

    synchronized void start() {
        if (started || stopped.get()) throw new IllegalStateException("Playback session cannot be restarted");
        started = true;
        decoder = new LocalAudioDecoder(resolver, source, this::offerDecodedPcm);
        Thread decodeThread = new Thread(this::decode, "EarLink-local-decoder");
        decodeThread.start();
    }

    private void decode() {
        Throwable problem = null;
        try {
            if (!decoder.decode() && !stopped.get()) {
                throw new IOException("Local audio decoding ended before the file was complete");
            }
        } catch (Throwable e) {
            if (!stopped.get()) problem = e;
        } finally {
            decodingFinished = true;
            if (problem != null) {
                failure.compareAndSet(null, problem);
                // A failed decode must not let already-queued partial audio continue playing.
                stop();
            }
            if (fanOut != null && !stopped.get()) {
                try {
                    if (awaitOutputWorkers()) {
                        awaitPlaybackDrain();
                    } else if (!stopped.get()) {
                        failure.compareAndSet(null, new IOException("Audio output workers did not drain in time"));
                        stop();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    failure.compareAndSet(null, e);
                    stop();
                }
            }
            closeTracks(problem != null || stopped.get());
            listener.onFinished(failure.get());
        }
    }

    private boolean offerDecodedPcm(byte[] bytes, int length, PcmFormat format)
            throws InterruptedException {
        if (stopped.get()) return false;
        if (fanOut == null) {
            try {
                initializeTracks(format);
            } catch (IOException e) {
                throw new IllegalStateException("Could not initialize verified audio outputs", e);
            }
        }
        PcmFanOut queues = fanOut;
        while (!stopped.get()) {
            if (queues.offer(bytes, 0, length)) return true;
            Thread.sleep(2);
        }
        return false;
    }

    private synchronized void initializeTracks(PcmFormat format) throws IOException {
        if (fanOut != null) {
            if (fanOut.frameBytes() != format.frameBytes
                    || tracks.get(0).getSampleRate() != format.sampleRate) {
                throw new IOException("Audio format changed during local playback");
            }
            return;
        }
        if (stopped.get()) throw new IOException("Playback was stopped");
        int channelMask = format.channelCount == 1
                ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int minBytes = AudioTrack.getMinBufferSize(
                format.sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT);
        if (minBytes <= 0) throw new IOException("This device cannot create the decoded audio format");
        int trackBufferBytes = Math.max(minBytes * 2, WORKER_READ_BYTES * 2);
        PcmFanOut queues = new PcmFanOut(targets.size(), QUEUE_BYTES_PER_OUTPUT, format.frameBytes);
        try {
            for (AudioDeviceInfo target : targets) {
                AudioTrack track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(format.sampleRate)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(channelMask)
                                .build())
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setBufferSizeInBytes(trackBufferBytes)
                        .build();
                boolean retained = false;
                try {
                    if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                        throw new IOException("An output track could not be initialized");
                    }
                    if (!track.setPreferredDevice(target)) {
                        throw new IOException("Android rejected one of the selected output routes");
                    }
                    track.setVolume(0.15f);
                    tracks.add(track);
                    retained = true;
                } finally {
                    // Do not leak a just-created track if route selection or setup throws.
                    if (!retained) {
                        try { track.release(); } catch (RuntimeException ignored) { }
                    }
                }
            }
            byte[] routePrime = new byte[format.frameBytes * (format.sampleRate / 50)];
            // Prime every track before starting any of them. Starting each track
            // immediately after its own prime lets earlier outputs begin while
            // later AudioTrack instances are still being prepared.
            for (int i = 0; i < tracks.size(); i++) {
                AudioTrack track = tracks.get(i);
                int primed = track.write(routePrime, 0, routePrime.length, AudioTrack.WRITE_BLOCKING);
                if (primed != routePrime.length) throw new IOException("Could not prime an output route");
                framesWritten.addAndGet(i, primed / format.frameBytes);
            }
            for (AudioTrack track : tracks) track.play();
            verifyRoutes();
            fanOut = queues;
            for (int i = 0; i < tracks.size(); i++) startOutputWorker(i, tracks.get(i), queues, format.frameBytes);
        } catch (RuntimeException | IOException e) {
            queues.close();
            closeTracks(true);
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException("Could not start all selected audio outputs", e);
        }
    }

    private void verifyRoutes() throws IOException {
        long deadline = SystemClock.elapsedRealtime() + ROUTE_TIMEOUT_MS;
        while (!stopped.get() && SystemClock.elapsedRealtime() < deadline) {
            boolean allMatched = true;
            for (int i = 0; i < tracks.size(); i++) {
                AudioDeviceInfo routed = tracks.get(i).getRoutedDevice();
                if (routed == null || routed.getId() != targets.get(i).getId()) {
                    allMatched = false;
                    break;
                }
            }
            if (allMatched) return;
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while verifying audio routes", e);
            }
        }
        if (!stopped.get()) throw new IOException("Selected audio routes could not be verified; playback stopped");
        throw new IOException("Playback stopped before output routes were verified");
    }

    private void startOutputWorker(int index, AudioTrack track, PcmFanOut queues, int frameBytes) {
        Thread worker = new Thread(() -> {
            byte[] chunk = new byte[WORKER_READ_BYTES];
            try {
                while (!stopped.get()) {
                    while (paused && !stopped.get()) Thread.sleep(10);
                    if (stopped.get()) break;
                    AudioDeviceInfo routed = track.getRoutedDevice();
                    if (routed == null || routed.getId() != targets.get(index).getId()) {
                        throw new IOException("An output route changed during playback");
                    }
                    int count = queues.read(index, chunk, 0, chunk.length);
                    if (count == 0) {
                        if (decodingFinished) break;
                        Thread.sleep(2);
                        continue;
                    }
                    int offset = 0;
                    while (offset < count && !stopped.get()) {
                        int written = track.write(chunk, offset, count - offset, AudioTrack.WRITE_BLOCKING);
                        if (written < 0 || written % frameBytes != 0) {
                            throw new IOException("An audio output failed or wrote an incomplete PCM frame");
                        }
                        if (written == 0) Thread.sleep(2);
                        else {
                            offset += written;
                            framesWritten.addAndGet(index, written / frameBytes);
                        }
                    }
                }
            } catch (Throwable e) {
                if (!stopped.get()) {
                    failure.compareAndSet(null, e);
                    stop();
                }
            } finally {
                workersDone.countDown();
            }
        }, "EarLink-output-" + (index + 1));
        worker.start();
    }


    private boolean awaitOutputWorkers() throws InterruptedException {
        long deadline = SystemClock.elapsedRealtime() + 10_000;
        while (!stopped.get()) {
            if (workersDone.await(50, TimeUnit.MILLISECONDS)) return true;
            if (paused) {
                // A deliberate user pause must not turn a normal drain into a timeout.
                deadline = SystemClock.elapsedRealtime() + 10_000;
            } else if (SystemClock.elapsedRealtime() >= deadline) {
                return false;
            }
        }
        return false;
    }

    private void awaitPlaybackDrain() {
        long deadline = SystemClock.elapsedRealtime() + 5_000;
        while (!stopped.get()) {
            if (paused) {
                // A user pause is not a failed drain; suspend the timeout until resumed.
                deadline = SystemClock.elapsedRealtime() + 5_000;
                try { Thread.sleep(20); } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    failure.compareAndSet(null, e);
                    return;
                }
                continue;
            }
            if (SystemClock.elapsedRealtime() >= deadline) break;
            boolean drained = true;
            for (int i = 0; i < tracks.size(); i++) {
                long played = playbackHeads[i].update(tracks.get(i).getPlaybackHeadPosition());
                if (played < framesWritten.get(i)) { drained = false; break; }
            }
            if (drained) return;
            try { Thread.sleep(20); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                failure.compareAndSet(null, e);
                return;
            }
        }
        if (!stopped.get()) failure.compareAndSet(null,
                new IOException("Playback stopped before all output buffers drained"));
    }

    synchronized void pause() {
        if (stopped.get() || paused || !started) return;
        paused = true;
        // Stop both new worker writes and audio already buffered by each AudioTrack.
        for (AudioTrack track : tracks) {
            try { track.pause(); } catch (RuntimeException e) {
                failure.compareAndSet(null, e);
                stop();
                return;
            }
        }
    }

    synchronized void resume() throws IOException {
        if (stopped.get() || !paused) return;
        verifyRoutes();
        for (AudioTrack track : tracks) track.play();
        paused = false;
    }

    boolean isPaused() { return paused; }

    void stop() {
        if (!stopped.compareAndSet(false, true)) return;
        failure.compareAndSet(null, new CancellationException("Playback stopped"));
        LocalAudioDecoder activeDecoder = decoder;
        if (activeDecoder != null) activeDecoder.cancel();
        PcmFanOut queues = fanOut;
        if (queues != null) queues.close();
        closeTracks(true);
    }

    private synchronized void closeTracks(boolean flush) {
        for (AudioTrack track : tracks) {
            try {
                if (flush) track.pause();
                if (flush) track.flush();
                track.stop();
            } catch (RuntimeException ignored) {
                // A track may already have stopped after a route or codec failure.
            }
            try {
                track.release();
            } catch (RuntimeException ignored) {
                // Release every remaining output even when one track fails.
            }
        }
        tracks.clear();
    }
}
