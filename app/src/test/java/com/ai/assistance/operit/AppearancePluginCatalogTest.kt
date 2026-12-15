package com.ai.assistance.operit

import com.ai.assistance.operit.ui.main.AppearancePluginCatalog
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AppearancePluginCatalogTest {
    private val repo=File(requireNotNull(System.getProperty("companion.repo")))
    private val catalog=File(repo,"app/src/main/assets/appearance-plugins/catalog.json")
    private fun shipped()=catalog.readText(Charsets.UTF_8)
    private fun edited(update:(JSONObject)->Unit):String {
        val document=JSONObject(shipped());update(document);return document.toString()
    }
    private fun rejected(update:(JSONObject)->Unit) {
        try {AppearancePluginCatalog.parse(edited(update));fail("目录校验没有拒绝")}
        catch(_:IllegalArgumentException){}
    }

    @Test fun shippedCatalogParsesAndEveryArtworkAndChatPaletteExists() {
        val specs=AppearancePluginCatalog.parse(shipped())
        assertEquals(listOf("mist-glass","porthole-night","stamp-journal","dot-radio","plush-pals"),specs.map {it.id})
        assertEquals("mist-glass",AppearancePluginCatalog.DEFAULT_ID)
        // 默认外观靠整屏背景图成立，缺了图就只剩一块白底。
        assertNotNull("默认外观必须带背景图",specs.first().backdrop)
        assertTrue(File(repo,"app/src/main/res/drawable-nodpi/backdrop_glass_day.webp").isFile)
        assertTrue(File(repo,"app/src/main/res/drawable-nodpi/backdrop_glass_night.webp").isFile)
        val chatSource=File(repo,"app/src/main/java/com/ai/assistance/operit/ui/main/ChatAppearance.kt").readText(Charsets.UTF_8)
        val entries=JSONObject(shipped()).getJSONArray("plugins")
        (0 until entries.length()).forEach { index ->
            val item=entries.getJSONObject(index)
            if(item.has("artwork")) {
                val artwork=item.getString("artwork")
                assertTrue("$artwork 缺少矢量图",File(repo,"app/src/main/res/drawable/$artwork.xml").isFile)
            }
            // chatPalette() 没有对应分支时会静默显示成 rose，所以要求日间与夜间两个分支都在。
            val palette=item.getString("chatPalette")
            assertEquals("$palette 缺少日间或夜间气泡分支",2,Regex("\"$palette\"->").findAll(chatSource).count())
        }
    }

    @Test fun catalogRejectsEntriesThatWouldBreakTheMarketOrTheHost() {
        rejected {it.put("schema",2)}
        rejected {it.put("plugins",JSONArray())}
        rejected {it.getJSONArray("plugins").put(it.getJSONArray("plugins").getJSONObject(0))}
        rejected {it.getJSONArray("plugins").remove(0)}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("id","Porthole_Night")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("name","  ")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("mode","dusk")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("scale","huge")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("font","cursive")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("corners","sharp")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("icons","duotone")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("chatPalette","rose")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("artwork","theme_missing")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("backdrop","ocean")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).remove("tagline")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("extra",1)}
        rejected {it.getJSONArray("plugins").getJSONObject(0).getJSONObject("light").put("primary","#FFFFFF")}
    }
}
