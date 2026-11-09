package com.fluxplayer.app.core.data.persondrive

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class Pan115CipherTest {
    @Test fun encryptedRequestMatchesIndependentReferenceVector() {
        val cipher = Pan115Cipher(ByteArray(16) { it.toByte() }) { 1 }
        assertEquals("Vcf/MlC0eTWJOdJLuTVhFT/bk8gzpW1DZZn2MQcFeORxVFuZHyoEG5MEPYLso5Q+y+fNQoeYdYv+BB+2jGLQsrW+rvxXHyrnjlXuBX+PWN/lZvJsoGMDBXmnJPwJj3H7ZjV7igSRd+sUdIujVQg+RawCVDeCuZ3t7z5opcj/bCY=", cipher.encode(JSONObject().put("pickcode", "pick123")))
    }
    @Test fun multiBlockRequestMatchesReferenceVector() {
        val cipher = Pan115Cipher(ByteArray(16) { it.toByte() }) { 1 }
        assertEquals("IhV4+Vha3gFOzzoFbgk/AO7Kghf/yb422bntUzrWPZet+3nignOqZkIMHJSqRVbtfoYxInT0qysEZDvi1zH+7RHELZKiJn4PIJ0PxbK8IhiXCGrJRXSPEV3Bgjx8IYuDFEW4ofQhlz+b3wbe7frHkCGbh7q1eZALIuR+mPDQLWQYv7boWM941+On3vl8NKiqHyIqnTaMs30GWeJclBg6h4GjsijOg7kNeR0Y5BeZJHBaI0g1V2+VMqxkTyc+BsPNFm5lXQqDerhkKI3KzOe9/kZRtkKwcuoZCboYa99SYdi67jbL3uqyOI0M4ELO/ZWPX8EVMX49rcyvV+6WjIixXFkSVSz877bPE/KNr6OM6T1/WCPgDczaFs9tgC6RQjVLo935UvrwepZ6Qd4t5VTSsvgOZPmIcG88NNHkv+N4sf+EPfO9FVGn7BafK7Zkg6qFHfuGEkW+63XmF+bA4n5HvVjqhES1Tfx05vyikjIiYf6AGGyx1vagIDJhPnOeLbya", cipher.encode(JSONObject().put("pickcode", "a".repeat(240))))
    }
    @Test fun rejectsInvalidCipherFrames() {
        val cipher = Pan115Cipher()
        for (value in listOf("", "not base64", "AA==", "A".repeat(1024 * 1024 + 1), "A".repeat(172))) {
            assertThrows(IllegalArgumentException::class.java) { cipher.decode(value) }
        }
    }
    @Test fun enforcesSessionKeyAndNonzeroPadding() {
        assertThrows(IllegalArgumentException::class.java) { Pan115Cipher(ByteArray(3)) }
        assertThrows(IllegalArgumentException::class.java) { Pan115Cipher(ByteArray(16)) { 0 }.encode(JSONObject().put("pickcode", "x")) }
    }
}
