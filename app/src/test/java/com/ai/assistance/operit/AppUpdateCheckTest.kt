package com.ai.assistance.operit

import com.ai.assistance.operit.api.AppUpdateCheck
import com.ai.assistance.operit.api.UpdateStatus
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test

class AppUpdateCheckTest {
    private fun fixture(block: suspend (MockWebServer, AppUpdateCheck) -> Unit) = runBlocking {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(tls.sslSocketFactory(), false)
            server.start()
            val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
                .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
            withTimeout(15_000) { block(server, AppUpdateCheck { client }) }
        }
    }

    @Test fun noRequestForMissingOrInvalidAddress() = fixture { server, check ->
        assertEquals(UpdateStatus.Unconfigured, check.check("", 43))
        val endpoint = server.url("/version.json").toString()
        for (url in listOf(endpoint.replace("https:", "http:"), "$endpoint?token=test", "$endpoint#fragment")) {
            assertEquals(UpdateStatus.Invalid, check.check(url, 43))
        }
        assertEquals(0, server.requestCount)
    }

    @Test fun comparesBuildCodesAndSendsNoCredentialsOrChatData() = fixture { server, check ->
        val endpoint = server.url("/version.json").toString()
        for (code in listOf(44, 43, 42)) {
            server.enqueue(MockResponse().setBody("""{"versionName":"0.43.0","versionCode":$code}"""))
            val expected = if (code == 44) UpdateStatus.Available("0.43.0") else UpdateStatus.Current
            assertEquals(expected, check.check(endpoint, 43))
            val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("GET", request.method)
            assertEquals("/version.json", request.path)
            assertNull(request.getHeader("Authorization"))
            assertNull(request.getHeader("Cookie"))
            assertEquals(0L, request.bodySize)
        }
    }

    @Test fun rejectsInvalidOrTruncatedDataAndOversizedResponses() = fixture { server, check ->
        val invalid = listOf(
            "{}",
            """{"versionName":"cut""",
            """{"versionName":"v2","versionCode":"44"}""",
            """{"versionName":"","versionCode":44}""",
            """{"versionName":"v2","versionCode":44,"versionCode":45}""",
            """{"versionName":"v2","versionCode":44}""" + " ".repeat(16 * 1024)
        )
        for (body in invalid) {
            server.enqueue(MockResponse().setBody(body))
            assertEquals(UpdateStatus.Invalid, check.check(server.url("/check").toString(), 43))
        }
    }

    @Test fun noRedirectOrFalseSuccessOnFailure() = fixture { server, check ->
        val endpoint = server.url("/version").toString()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/other")))
        server.enqueue(MockResponse().setResponseCode(503))
        assertEquals(UpdateStatus.Unreachable, check.check(endpoint, 43))
        assertEquals(UpdateStatus.Unreachable, check.check(endpoint, 43))
        assertEquals(2, server.requestCount)
    }
}
