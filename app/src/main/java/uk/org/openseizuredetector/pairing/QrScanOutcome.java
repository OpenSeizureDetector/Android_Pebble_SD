package uk.org.openseizuredetector.pairing;

/**
 * What a run of the QR code scanner produced.  Separate from the Android code so that it can be
 * unit tested on a plain JVM.
 */
public enum QrScanOutcome {
    /** A code was read. */
    CODE,
    /** The user went back without scanning anything. */
    CANCELLED,
    /** The CAMERA permission was refused, so the camera could not be opened. */
    CAMERA_PERMISSION_DENIED;

    /**
     * @param contents the text of the code, or null if nothing was scanned
     * @param missingCameraPermission the scanner's "MISSING_CAMERA_PERMISSION" flag
     */
    public static QrScanOutcome of(String contents, boolean missingCameraPermission) {
        if (contents != null && !contents.isEmpty()) return CODE;
        return missingCameraPermission ? CAMERA_PERMISSION_DENIED : CANCELLED;
    }
}
