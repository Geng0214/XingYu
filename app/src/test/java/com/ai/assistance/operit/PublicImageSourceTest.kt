package com.ai.assistance.operit

import com.ai.assistance.operit.api.image.PublicImageSource
import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns
import org.junit.Assert.*
import org.junit.Test

class PublicImageSourceTest {
    @Test fun keepsSignedPathsAndQueryBytes() {
        val text = "https://images.example.org/a%20b.png?foo=a%2Fb+bar"
        assertEquals(text, PublicImageSource.parse(text)?.toString())
    }

    @Test fun requiresPlainPublicHttpsHost() {
        for (text in listOf(
            "http://i.example.org/x", "https://user:pass@i.example.org/x",
            "https://i.example.org:8080/x", "https://user@host.org/x", "https://@host.org/x",
            "https://localhost/x", "https://i.local/x", "https://printer.home.arpa/x",
            "https://10.0.0.5/x", "https://[::1]/x", "https://2130706433/x",
            "https://host.org/a#private", "https://host.org/a\n", "https://host.org\\test"
        )) assertNull(text, PublicImageSource.parse(text))
    }

    @Test fun rejectsMixedAddressesUsingTheActualLookup() {
        val good = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))
        val resolver = object : Dns {
            var lookups = 0
            override fun lookup(hostname: String): List<InetAddress> {
                lookups++
                if (hostname == "pic.example.org") return listOf(good)
                return listOf(good, InetAddress.getByName("127.0.0.1"))
            }
        }
        val dns = PublicImageSource.PublicDns(resolver)
        assertEquals(listOf(good), dns.lookup("pic.example.org"))
        assertThrows(UnknownHostException::class.java) { dns.lookup("files.example.org") }
        assertEquals(2, resolver.lookups)
    }

    @Test fun rejectsPrivateAndSpecialAddressesOnBothFamilies() {
        for (ip in listOf("0.0.0.0","127.0.0.1","10.10.0.1","172.19.0.2","192.168.1.1","100.64.2.1",
            "169.254.169.254","198.18.0.1","203.0.113.1","224.0.0.1","::1","fe80::1","fd00::1",
            "2001:db8::1", "2002:0a00:0001::1", "::ffff:192.168.1.1")) {
            assertFalse(ip, PublicImageSource.publicAddress(InetAddress.getByName(ip)))
        }
        assertTrue(PublicImageSource.publicAddress(InetAddress.getByName("2606:4700:4700::1111")))
    }
}
