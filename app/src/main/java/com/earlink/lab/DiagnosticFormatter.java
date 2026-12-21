package com.earlink.lab;

/**
 * Human-readable route diagnostics that deliberately omit device names and IDs.
 */
final class DiagnosticFormatter {
    private DiagnosticFormatter() {}

    static String describeOutput(boolean routed, int deviceType) {
        return routed ? "Bluetooth media output (type=" + deviceType + ")" : "not routed";
    }

    static String describeTrack(int outputNumber, boolean routed, int deviceType) {
        return "Output " + outputNumber + " -> " + describeOutput(routed, deviceType);
    }
}
