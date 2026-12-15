package com.ai.assistance.operit

import com.ai.assistance.operit.ui.main.PagePluginCatalog
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PagePluginCatalogTest {
    private val root=File(requireNotNull(System.getProperty("companion.repo")),"app/src/main/assets/page-plugins")
    private fun shipped()=File(root,"catalog.json").readText(Charsets.UTF_8)
    private fun edited(update:(JSONObject)->Unit):String {
        val document=JSONObject(shipped());update(document);return document.toString()
    }
    private fun rejected(update:(JSONObject)->Unit) {
        try {PagePluginCatalog.parse(edited(update));fail("目录校验没有拒绝")}
        catch(_:IllegalArgumentException){}
    }

    @Test fun shippedCatalogParsesAndEveryBundleIsComplete() {
        val specs=PagePluginCatalog.parse(shipped())
        assertEquals(setOf("today-brief","role-shelf","planner-board","chat-thread"),specs.map {it.id}.toSet())
        assertTrue(File(root,PagePluginCatalog.RUNTIME.substringAfterLast('/')).isFile)
        listOf("kit.css","kit.js").forEach { file ->
            assertTrue("缺少共用文件 $file",File(root,file).isFile)
        }
        specs.forEach { spec ->
            listOf("index.html","style.css","app.js").forEach { file ->
                assertTrue("${spec.id} 缺少 $file",File(File(root,spec.id),file).isFile)
            }
            assertTrue(spec.highlights.isNotEmpty())
            assertTrue(spec.mode in setOf("day","night"))
        }
    }

    @Test fun catalogRejectsEntriesThatWouldBreakTheMarketOrTheHost() {
        rejected {it.put("schema",2)}
        rejected {it.getJSONArray("plugins").put(it.getJSONArray("plugins").getJSONObject(0))}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("id","Today_Brief")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("name","  ")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("mode","dusk")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("accent","pink")}
        rejected {it.getJSONArray("plugins").getJSONObject(0).put("highlights",org.json.JSONArray())}
        rejected {it.put("plugins",org.json.JSONArray())}
    }
}
