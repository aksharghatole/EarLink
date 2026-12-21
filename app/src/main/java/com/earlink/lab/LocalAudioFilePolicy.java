package com.earlink.lab;

/** Small policy boundary for files selected through Android's document picker. */
final class LocalAudioFilePolicy {
    private LocalAudioFilePolicy() {}

    static boolean isSupportedAudioMimeType(String mimeType) {
        return mimeType != null && mimeType.toLowerCase(java.util.Locale.ROOT).startsWith("audio/");
    }
}
