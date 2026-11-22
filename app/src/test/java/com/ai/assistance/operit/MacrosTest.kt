package com.ai.assistance.operit

import com.ai.assistance.operit.data.model.Macros
import java.time.Instant
import java.time.ZoneId
import java.util.Random
import org.junit.Assert.*
import org.junit.Test

class MacrosTest {
    private val zone=ZoneId.of("Asia/Shanghai")
    // 2026-11-22 15:30 上海时间，星期日。
    private val now=Instant.parse("2026-11-22T07:30:00Z").toEpochMilli()
    private fun r(text:String,random:Random=Random(1))=Macros.resolve(text,"林间","旅人",now,zone,"chat-1",random)

    @Test fun resolvesCoreMacros() {
        assertEquals("林间",r("{{char}}"))
        assertEquals("旅人",r("{{user}}"))
        assertEquals("你好林间，我是旅人。",r("你好{{char}}，我是{{user}}。"))
        assertEquals("15:30",r("{{time}}"))
        assertEquals("2026-11-22",r("{{date}}"))
        assertEquals("星期日",r("{{weekday}}"))
        assertEquals("前后",r("前{{// 这是注释}}后"))
        assertEquals("cba",r("{{reverse:abc}}"))
        assertEquals("林间",r("{{CHAR}}"))
    }

    @Test fun unknownMalformedAndNestedStayLiteral() {
        assertEquals("{{favorite}}",r("{{favorite}}"))
        assertEquals("{{random:a,b",r("{{random:a,b"))
        assertEquals("{{}}",r("{{}}"))
        assertEquals("{{random:{{a}},b}}",r("{{random:{{a}},b}}"))
        assertEquals("原文{{char}",r("原文{{char}"))
    }

    @Test fun randomStaysWithinOptionsAndIsDeterministic() {
        val values=(0 until 50).map {seed->r("{{random:a,b,c}}",Random(seed.toLong()))}
        assertTrue(values.all {it in setOf("a","b","c")})
        val first=Macros.resolve("{{random:a,b}}","林间","旅人",now,zone,"chat-1",Random(7))
        val again=Macros.resolve("{{random:a,b}}","林间","旅人",now,zone,"chat-1",Random(7))
        assertEquals(first,again)
        assertEquals("{{random:}}",r("{{random:}}"))
        // 17 个选项超出 MAX_OPTIONS 上限，保持原样。
        assertEquals("{{random:a,b,c,d,e,f,g,h,i,j,k,l,m,n,o,p,q}}",r("{{random:a,b,c,d,e,f,g,h,i,j,k,l,m,n,o,p,q}}"))
    }

    @Test fun pickIsStablePerChatAndIgnoresRandom() {
        val first=Macros.resolve("{{pick:红,蓝,绿}}","林间","旅人",now,zone,"chat-9",Random(1))
        assertTrue(first in setOf("红","蓝","绿"))
        repeat(10) {seed->assertEquals(first,Macros.resolve("{{pick:红,蓝,绿}}","林间","旅人",now,zone,"chat-9",Random(seed.toLong())))}
        // 不同会话键各自稳定，允许不同结果但都落在选项里。
        val other=Macros.resolve("{{pick:红,蓝,绿}}","林间","旅人",now,zone,"chat-10",Random(3))
        assertTrue(other in setOf("红","蓝","绿"))
    }

    @Test fun rollStaysInBoundsAndRejectsBadArgs() {
        val dice=(0 until 60).map {seed->r("{{roll:6}}",Random(seed.toLong())).toInt()}
        assertTrue(dice.all {it in 1..6})
        val ranged=(0 until 60).map {seed->r("{{roll:10..12}}",Random(seed.toLong())).toInt()}
        assertTrue(ranged.all {it in 10..12})
        assertEquals("{{roll:abc}}",r("{{roll:abc}}"))
        assertEquals("{{roll:0}}",r("{{roll:0}}"))
        assertEquals("{{roll:200000}}",r("{{roll:200000}}"))
    }

    @Test fun macroFreeTextPassesThroughUnchanged() {
        assertEquals("普通文本没有宏",r("普通文本没有宏"))
        assertEquals("",r(""))
    }
}
