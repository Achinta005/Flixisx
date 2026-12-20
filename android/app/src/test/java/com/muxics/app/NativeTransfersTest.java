package com.muxics.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import java.io.IOException;
import org.junit.Test;

public class NativeTransfersTest {
    @Test public void onlyAcceptsDriveUploadSessions() throws Exception {
        String path = "/upload/drive/v3/files?upload_id=fixture";
        String url = "https://www.googleapis.com" + path;
        assertEquals(url, NativeTransfers.uploadUrl(url).toString());
        assertThrows(IOException.class, () -> NativeTransfers.uploadUrl("https://example.org" + path));
        assertThrows(IOException.class, () -> NativeTransfers.uploadUrl("http://www.googleapis.com" + path));
        assertThrows(IOException.class, () -> NativeTransfers.uploadUrl("https://www.googleapis.com/upload/drive/v3/files"));
    }

    @Test public void resumeUsesNextByteAndRequiresFinalConfirmation() throws Exception {
        assertEquals(0, NativeTransfers.acceptedOffset(null, 100));
        assertEquals(40, NativeTransfers.acceptedOffset("bytes=0-39", 100));
        assertEquals(4000000000L, NativeTransfers.acceptedOffset("bytes=0-3999999999", 5000000000L));
        assertThrows(IOException.class, () -> NativeTransfers.acceptedOffset("bytes=0-99", 100));
        assertThrows(IOException.class, () -> NativeTransfers.acceptedOffset("bytes=50-55", 100));
        assertThrows(IOException.class, () -> NativeTransfers.acceptedOffset("bytes=0-999999999999999999999", 100));
    }
}
