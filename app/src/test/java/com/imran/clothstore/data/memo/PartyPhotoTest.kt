package com.imran.clothstore.data.memo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** পার্টির ছবির রেফারেন্স চেনা — Drive রেফারেন্স বনাম পুরনো base64 */
class PartyPhotoTest {
    @Test
    fun driveRefRecognised() {
        assertTrue(PartyPhoto.isDriveRef("drive:1AbC_dEf-123"))
        assertFalse(PartyPhoto.isDriveRef(""))
        assertFalse(PartyPhoto.isDriveRef("https://example.com/a.jpg"))
        assertFalse(PartyPhoto.isDriveRef("data:image/jpeg;base64,/9j/4AAQ"))
    }

    @Test
    fun legacyDataUrlRecognised() {
        assertTrue(PartyPhoto.isLegacyDataUrl("data:image/jpeg;base64,/9j/4AAQ"))
        assertFalse(PartyPhoto.isLegacyDataUrl("drive:1AbC"))
        assertFalse(PartyPhoto.isLegacyDataUrl(""))
    }
}
