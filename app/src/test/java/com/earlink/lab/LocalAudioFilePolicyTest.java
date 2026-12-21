package com.earlink.lab;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LocalAudioFilePolicyTest {
    @Test
    public void acceptsAudioMimeTypesCaseInsensitively() {
        assertTrue(LocalAudioFilePolicy.isSupportedAudioMimeType("audio/mpeg"));
        assertTrue(LocalAudioFilePolicy.isSupportedAudioMimeType("AUDIO/MP4"));
        assertTrue(LocalAudioFilePolicy.isSupportedAudioMimeType("audio/flac"));
    }

    @Test
    public void rejectsUnknownAndNonAudioMimeTypes() {
        assertFalse(LocalAudioFilePolicy.isSupportedAudioMimeType(null));
        assertFalse(LocalAudioFilePolicy.isSupportedAudioMimeType(""));
        assertFalse(LocalAudioFilePolicy.isSupportedAudioMimeType("application/octet-stream"));
        assertFalse(LocalAudioFilePolicy.isSupportedAudioMimeType("video/mp4"));
        assertFalse(LocalAudioFilePolicy.isSupportedAudioMimeType("audio"));
    }
}
