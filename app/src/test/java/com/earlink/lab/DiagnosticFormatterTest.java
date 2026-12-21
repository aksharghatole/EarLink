package com.earlink.lab;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

public class DiagnosticFormatterTest {
    @Test
    public void routeReportUsesTrackNumbersAndOmitsDeviceIdentity() {
        String line = DiagnosticFormatter.describeTrack(2, true, 8);

        assertEquals("Output 2 -> Bluetooth media output (type=8)", line);
        assertFalse(line.contains("id="));
        assertFalse(line.contains("Headphones"));
    }

    @Test
    public void unavailableRouteDoesNotExposeDeviceIdentity() {
        assertEquals("Output 1 -> not routed",
                DiagnosticFormatter.describeTrack(1, false, -1));
    }
}
