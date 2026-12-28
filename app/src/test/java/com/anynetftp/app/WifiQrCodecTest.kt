package com.anynetftp.app

import com.anynetftp.app.share.WifiQrCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WifiQrCodecTest {

    @Test
    fun roundTripsEscapedSsidAndPassword() {
        val qr = WifiQrCodec.encode("My;Net:1", "p@ss,w\\ord;123")
        val parsed = WifiQrCodec.parse(qr)
        assertNotNull(parsed)
        assertEquals("My;Net:1", parsed?.ssid)
        assertEquals("p@ss,w\\ord;123", parsed?.password)
        assertEquals("WPA", parsed?.authType)
    }

    @Test
    fun supportsOpenNetwork() {
        val qr = WifiQrCodec.encode("OpenSpot", "")
        assertEquals("WIFI:T:nopass;S:OpenSpot;;", qr)
        val parsed = WifiQrCodec.parse(qr)
        assertEquals("OpenSpot", parsed?.ssid)
        assertEquals("", parsed?.password)
        assertEquals("nopass", parsed?.authType)
    }

    @Test
    fun rejectsNonWifiStrings() {
        assertNull(WifiQrCodec.parse("http://192.168.43.1:8090/"))
        assertNull(WifiQrCodec.parse("random"))
    }
}
