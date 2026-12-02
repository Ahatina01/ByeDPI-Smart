package com.byedpi.smart.measure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeTargetTest {
    @Test
    fun `media redirects stay on HTTPS video CDN and preserve byte cap`() {
        val target = ProbeTarget.throughput(32 * 1024)
        val redirected = target.mediaRedirect("https://r1.googlevideo.com/videoplayback?x=1")
        assertEquals("r1.googlevideo.com", redirected?.host)
        assertEquals(target.maxBodyBytes, redirected?.maxBodyBytes)
        assertNull(target.mediaRedirect("https://googlevideo.com.example.org/videoplayback?x=1"))
        assertNull(target.mediaRedirect("http://r1.googlevideo.com/videoplayback?x=1"))
        assertNull(target.mediaRedirect("https://r1.googlevideo.com/another?x=1"))
        assertNull(ProbeTarget.primaryReach().mediaRedirect("https://r1.googlevideo.com/videoplayback?x=1"))
    }

    @Test
    fun `only a video response covering the requested range can pass`() {
        val target = ProbeTarget.throughput(32 * 1024)
        val headers = mapOf("content-type" to "video/mp4", "content-range" to "bytes 0-32767/490000")
        assertTrue(target.acceptsMediaResponse(206, headers))
        assertFalse(target.acceptsMediaResponse(204, headers))
        assertFalse(target.acceptsMediaResponse(206, headers + ("content-type" to "text/html")))
        assertFalse(target.acceptsMediaResponse(206, headers + ("content-range" to "bytes 0-15/490000")))
    }
}
