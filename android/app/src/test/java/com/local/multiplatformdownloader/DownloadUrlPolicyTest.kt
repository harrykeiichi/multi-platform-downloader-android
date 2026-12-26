package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.download.secureDownloadUrl

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadUrlPolicyTest {
    @Test
    fun rednoteDownloadUpgradesHttpAndPreservesEncodedQuery() {
        val url = "http://sns-web-i10.rednotecdn.com:80/a%2Fb.jpg?token=a%2Bb%3D"
        assertEquals(
            "https://sns-web-i10.rednotecdn.com/a%2Fb.jpg?token=a%2Bb%3D",
            secureDownloadUrl(url),
        )
        for (untrusted in listOf(
            "http://rednotecdn.com.evil.example/a.jpg",
            "http://evilrednotecdn.com/a.jpg",
            "http://user@sns-web-i10.rednotecdn.com/a.jpg",
            "http://sns-web-i10.rednotecdn.com:444/a.jpg",
        )) {
            assertEquals(untrusted, secureDownloadUrl(untrusted))
        }
    }

    @Test
    fun upgradesOnlyTrustedPlatformCdnHosts() {
        assertEquals(
            "https://sns-video-v2.xhscdn.com/video.mp4?token=abc",
            secureDownloadUrl("http://sns-video-v2.xhscdn.com/video.mp4?token=abc"),
        )
        assertEquals(
            "https://sns-bak-v1.xhscdn.com/video.mp4",
            secureDownloadUrl("http://sns-bak-v1.xhscdn.com/video.mp4"),
        )
        assertEquals(
            "https://vdn3.vzuu.com/video.mp4",
            secureDownloadUrl("http://vdn3.vzuu.com/video.mp4"),
        )
        assertEquals(
            "https://picx.zhimg.com/image.jpg",
            secureDownloadUrl("http://picx.zhimg.com/image.jpg"),
        )
        assertEquals(
            "http://xhscdn.com.evil.example/video.mp4",
            secureDownloadUrl("http://xhscdn.com.evil.example/video.mp4"),
        )
        assertEquals(
            "http://example.com/video.mp4",
            secureDownloadUrl("http://example.com/video.mp4"),
        )
        assertEquals(
            "http://vzuu.com.evil.example/video.mp4",
            secureDownloadUrl("http://vzuu.com.evil.example/video.mp4"),
        )
    }
}
