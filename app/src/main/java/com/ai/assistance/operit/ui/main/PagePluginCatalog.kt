package com.ai.assistance.operit.ui.main

import android.content.SharedPreferences
import android.content.res.AssetManager
import org.json.JSONObject

/** One page plugin shipped inside the APK. The market and the WebView host both read this spec. */
internal data class PagePluginSpec(
    val id:String, val name:String, val tagline:String, val category:String,
    val description:String, val highlights:List<String>, val mode:String, val accent:String,
    val version:String, val author:String, val license:String
)

internal const val PAGE_PLUGIN_ORIGIN = "https://appassets.androidplatform.net"

internal object PagePluginCatalog {
    const val SCHEMA=1
    const val ROOT="page-plugins"
    const val RUNTIME="$ROOT/runtime.js"
    private const val CATALOG="$ROOT/catalog.json"
    private val ID=Regex("[a-z0-9]+(-[a-z0-9]+)*")
    private val ACCENT=Regex("#[0-9A-Fa-f]{6}")
    private val MODES=setOf("day","night")

    fun entryUrl(id:String)="$PAGE_PLUGIN_ORIGIN/assets/$ROOT/$id/index.html"

    fun parse(text:String):List<PagePluginSpec> {
        val root=JSONObject(text)
        require(root.getInt("schema")==SCHEMA) {"页面插件目录版本不受支持：${root.getInt("schema")}"}
        val array=root.getJSONArray("plugins")
        val specs=(0 until array.length()).map { index ->
            val item=array.getJSONObject(index)
            val highlights=item.getJSONArray("highlights")
            PagePluginSpec(
                id=item.getString("id"), name=item.getString("name"), tagline=item.getString("tagline"),
                category=item.getString("category"), description=item.getString("description"),
                highlights=(0 until highlights.length()).map { highlights.getString(it) },
                mode=item.getString("mode"), accent=item.getString("accent"),
                version=item.getString("version"), author=item.getString("author"), license=item.getString("license")
            )
        }
        require(specs.isNotEmpty()) {"页面插件目录为空"}
        require(specs.map {it.id}.distinct().size==specs.size) {"页面插件 id 重复"}
        specs.forEach { spec ->
            require(ID.matches(spec.id)) {"页面插件 id 只能使用小写字母、数字和连字符：${spec.id}"}
            require(spec.name.isNotBlank()&&spec.tagline.isNotBlank()&&spec.category.isNotBlank()&&spec.description.isNotBlank())
                {"页面插件 ${spec.id} 的名称、标语、分类或说明为空"}
            require(spec.mode in MODES) {"页面插件 ${spec.id} 的明暗模式无效：${spec.mode}"}
            require(ACCENT.matches(spec.accent)) {"页面插件 ${spec.id} 的强调色无效：${spec.accent}"}
            require(spec.version.isNotBlank()&&spec.author.isNotBlank()&&spec.license.isNotBlank())
                {"页面插件 ${spec.id} 的版本、作者或许可为空"}
            require(spec.highlights.isNotEmpty()&&spec.highlights.all {it.isNotBlank()}) {"页面插件 ${spec.id} 的亮点为空"}
        }
        return specs
    }

    /** A catalog entry without its bundle would open a blank page, so the files are verified before the market shows it. */
    fun load(assets:AssetManager):List<PagePluginSpec> {
        val specs=parse(assets.open(CATALOG).bufferedReader(Charsets.UTF_8).use {it.readText()})
        require(requireNotNull(assets.list(ROOT)).contains("runtime.js")) {"页面插件运行脚本缺失"}
        specs.forEach { spec ->
            val files=requireNotNull(assets.list("$ROOT/${spec.id}")) {"页面插件 ${spec.id} 的资源目录缺失"}.toSet()
            require(listOf("index.html","style.css","app.js").all {it in files}) {"页面插件 ${spec.id} 缺少页面文件"}
        }
        return specs
    }
}

// CompanionState exposes these selections to the app's screens.
data class PagePluginState(val installed:Set<String> = emptySet(), val enabled:Set<String> = emptySet())

internal object PagePluginPrefs {
    const val INSTALLED="page-plugins-installed"
    const val ENABLED="page-plugins-enabled"

    fun read(preferences:SharedPreferences):PagePluginState {
        val installed=requireNotNull(preferences.getStringSet(INSTALLED,emptySet())).toSet()
        val enabled=requireNotNull(preferences.getStringSet(ENABLED,emptySet())).toSet()
        return PagePluginState(installed,enabled intersect installed)
    }

    fun write(editor:SharedPreferences.Editor,state:PagePluginState):SharedPreferences.Editor =
        editor.putStringSet(INSTALLED,state.installed).putStringSet(ENABLED,state.enabled)
}
