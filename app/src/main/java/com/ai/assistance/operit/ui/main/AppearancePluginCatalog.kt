package com.ai.assistance.operit.ui.main

import android.content.res.AssetManager
import androidx.compose.material3.ColorScheme
import com.ai.assistance.operit.R
import com.ai.assistance.operit.data.model.StrictJson
import org.json.JSONObject

/** One appearance plugin shipped inside the APK: its own light/dark colors plus the display tokens the app applies. */
internal data class AppearancePluginSpec(
    val id:String,
    val name:String,
    val tagline:String,
    val description:String,
    val light:CompanionThemeColors,
    val dark:CompanionThemeColors,
    val scale:CompanionFontScale,
    val font:CompanionFontFamily,
    val corners:CompanionCornerStyle,
    val icons:CompanionIconAppearance,
    val chatPalette:String,
    val mode:CompanionThemeMode,
    val artwork:Int?,
    val backdrop:CompanionBackdrop?
) {
    fun colors(isDark:Boolean):ColorScheme {
        val scheme=(if(isDark) dark else light).toColorScheme(isDark)
        return if(backdrop!=null) scheme.withGlassSurfaces(isDark) else scheme
    }
}

internal object AppearancePluginCatalog {
    const val SCHEMA=1
    const val ROOT="appearance-plugins"
    /** 没有任何已保存主题选择时生效的外观；目录里必须存在这一条。 */
    const val DEFAULT_ID="mist-glass"
    private const val CATALOG="$ROOT/catalog.json"
    private val ID=Regex("[a-z0-9]+(-[a-z0-9]+)*")
    private val REQUIRED_FIELDS=setOf(
        "id","name","tagline","description","mode","scale","font","corners","icons","chatPalette",
        "light","dark","version","author","license"
    )
    // 页眉插画与整屏背景图都是可选的：玻璃外观的图像来自背景图，不再叠页眉插画。
    private val OPTIONAL_FIELDS=setOf("artwork","backdrop")
    // Chat palette names must exist in chatPalette(); an unregistered name would silently render as rose.
    private val CHAT_PALETTES=setOf("porthole","stamp","dot","plush","glass")
    private val ARTWORKS=mapOf(
        "theme_porthole_night" to R.drawable.theme_porthole_night,
        "theme_stamp_journal" to R.drawable.theme_stamp_journal,
        "theme_dot_radio" to R.drawable.theme_dot_radio,
        "theme_plush_pals" to R.drawable.theme_plush_pals
    )
    private val BACKDROPS=mapOf(
        "mist-forest" to CompanionBackdrop("mist-forest",R.drawable.backdrop_glass_day,R.drawable.backdrop_glass_night)
    )

    private fun <T> token(id:String,field:String,value:String,options:List<T>,key:(T)->String):T {
        val match=options.firstOrNull { key(it)==value }
        require(match!=null) {"外观插件 $id 的${field}未登记：$value"}
        return match
    }

    fun parse(text:String):List<AppearancePluginSpec> {
        StrictJson(text).validate()
        val root=JSONObject(text)
        require(root.getInt("schema")==SCHEMA) {"外观插件目录版本不受支持：${root.getInt("schema")}"}
        val array=root.getJSONArray("plugins")
        val specs=(0 until array.length()).map { index ->
            val item=array.getJSONObject(index)
            val id=item.getString("id")
            require(item.keys().asSequence().toSet()-OPTIONAL_FIELDS==REQUIRED_FIELDS) {"外观插件 $id 的字段不匹配"}
            val chatPalette=item.getString("chatPalette")
            require(chatPalette in CHAT_PALETTES) {"外观插件 $id 的聊天色板未登记：$chatPalette"}
            AppearancePluginSpec(
                id=id,
                name=item.getString("name"),
                tagline=item.getString("tagline"),
                description=item.getString("description"),
                light=CompanionThemeColors.fromJson(item.getJSONObject("light")),
                dark=CompanionThemeColors.fromJson(item.getJSONObject("dark")),
                scale=token(id,"字号",item.getString("scale"),CompanionFontScale.entries){it.key},
                font=token(id,"字体",item.getString("font"),CompanionFontFamily.entries){it.key},
                corners=token(id,"圆角",item.getString("corners"),CompanionCornerStyle.entries){it.key},
                icons=token(id,"图标",item.getString("icons"),CompanionIconAppearance.entries){it.key},
                chatPalette=chatPalette,
                mode=token(id,"明暗模式",item.getString("mode"),CompanionThemeMode.entries){it.key},
                artwork=if(item.has("artwork")) requireNotNull(ARTWORKS[item.getString("artwork")]) {"外观插件 $id 的页眉插画未登记：${item.getString("artwork")}"} else null,
                backdrop=if(item.has("backdrop")) requireNotNull(BACKDROPS[item.getString("backdrop")]) {"外观插件 $id 的背景图未登记：${item.getString("backdrop")}"} else null
            )
        }
        require(specs.isNotEmpty()) {"外观插件目录为空"}
        require(specs.map {it.id}.distinct().size==specs.size) {"外观插件 id 重复"}
        require(specs.any {it.id==DEFAULT_ID}) {"外观插件目录缺少默认外观：$DEFAULT_ID"}
        specs.forEach { spec ->
            require(ID.matches(spec.id)) {"外观插件 id 只能使用小写字母、数字和连字符：${spec.id}"}
            require(spec.name.isNotBlank()&&spec.tagline.isNotBlank()&&spec.description.isNotBlank())
                {"外观插件 ${spec.id} 的名称、标语或说明为空"}
        }
        return specs
    }

    fun load(assets:AssetManager):List<AppearancePluginSpec> =
        parse(assets.open(CATALOG).bufferedReader(Charsets.UTF_8).use {it.readText()})
}
