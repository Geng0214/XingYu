package com.ai.assistance.operit.ui.main

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

internal const val TAG="PagePlugin"
private const val BRIDGE="StarPageHost"

/**
 * Renders one page plugin from APK assets. The page only receives the snapshot document and may ask for
 * allowlisted navigation; every other request is refused so a page can never leave its own bundle.
 */
@Composable
internal fun PagePluginView(
    pluginId:String,
    snapshot:String,
    chatRoleIds:Set<String>,
    allowNavigation:Boolean,
    onOpenTarget:(String)->Unit,
    modifier:Modifier=Modifier
) {
    val supported=remember {
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)&&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    }
    if(!supported) {
        // Without both features the bridge cannot be installed, so the page must not load at all.
        Box(modifier,contentAlignment=Alignment.Center) {
            Text("当前系统 WebView 不支持页面插件所需的接口，请更新 Android System WebView 后重试。",
                style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign=TextAlign.Center,modifier=Modifier.padding(24.dp))
        }
        return
    }
    key(pluginId) { PagePluginWebView(pluginId,snapshot,chatRoleIds,allowNavigation,onOpenTarget,modifier) }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PagePluginWebView(
    pluginId:String,
    snapshot:String,
    chatRoleIds:Set<String>,
    allowNavigation:Boolean,
    onOpenTarget:(String)->Unit,
    modifier:Modifier
) {
    val context=LocalContext.current
    val entry=PagePluginCatalog.entryUrl(pluginId)
    val loader=remember(context) {
        WebViewAssetLoader.Builder().addPathHandler("/assets/",WebViewAssetLoader.AssetsPathHandler(context)).build()
    }
    val runtime=remember(context) {
        context.assets.open(PagePluginCatalog.RUNTIME).bufferedReader(Charsets.UTF_8).use {it.readText()}
    }
    val latestSnapshot=rememberUpdatedState(snapshot)
    val latestRoleIds=rememberUpdatedState(chatRoleIds)
    val latestNavigation=rememberUpdatedState(allowNavigation)
    val latestOpen=rememberUpdatedState(onOpenTarget)
    var reply by remember { mutableStateOf<JavaScriptReplyProxy?>(null) }
    var script by remember { mutableStateOf<ScriptHandler?>(null) }
    val view=remember(context) {
        WebView(context).apply {
            CookieManager.getInstance().setAcceptCookie(false)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this,false)
            settings.apply {
                javaScriptEnabled=true;domStorageEnabled=false;databaseEnabled=false;cacheMode=WebSettings.LOAD_NO_CACHE
                allowFileAccess=false;allowContentAccess=false;allowFileAccessFromFileURLs=false;allowUniversalAccessFromFileURLs=false
                javaScriptCanOpenWindowsAutomatically=false;setSupportMultipleWindows(false);setGeolocationEnabled(false)
                mediaPlaybackRequiresUserGesture=true;mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW;saveFormData=false
            }
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            setBackgroundColor(AndroidColor.TRANSPARENT)
            webChromeClient=object:WebChromeClient() {
                override fun onPermissionRequest(request:PermissionRequest){request.deny()}
                override fun onGeolocationPermissionsShowPrompt(origin:String,callback:GeolocationPermissions.Callback){callback.invoke(origin,false,false)}
                override fun onShowFileChooser(webView:WebView,callback:ValueCallback<Array<Uri>>,params:FileChooserParams):Boolean {
                    callback.onReceiveValue(null);return true
                }
                override fun onConsoleMessage(message:ConsoleMessage):Boolean {
                    Log.d(TAG,"${message.sourceId()}:${message.lineNumber()} ${message.message()}")
                    return true
                }
            }
            webViewClient=object:WebViewClient() {
                override fun shouldOverrideUrlLoading(v:WebView,request:WebResourceRequest):Boolean {
                    // A page plugin is a single document; links would take it outside the bundle.
                    Log.w(TAG,"已阻止页面插件跳转：${request.url}")
                    return true
                }
                override fun shouldInterceptRequest(v:WebView,request:WebResourceRequest):WebResourceResponse? =
                    loader.shouldInterceptRequest(request.url) ?: blocked()
                override fun onReceivedError(v:WebView,request:WebResourceRequest,error:WebResourceError) {
                    if(request.isForMainFrame) Log.e(TAG,"页面插件加载失败：${request.url} ${error.errorCode}")
                }
                override fun onRenderProcessGone(v:WebView,detail:RenderProcessGoneDetail):Boolean {
                    Log.e(TAG,"页面插件渲染进程已退出")
                    return true
                }
            }
            WebViewCompat.addWebMessageListener(this,BRIDGE,setOf(PAGE_PLUGIN_ORIGIN)) { _,message,origin,main,proxy ->
                if(origin.toString()==PAGE_PLUGIN_ORIGIN&&main&&url==entry) {
                    reply=proxy
                    if(message.type!=WebMessageCompat.TYPE_STRING) {
                        Log.w(TAG,"页面插件发来了非文本消息")
                        return@addWebMessageListener
                    }
                    answer(requireNotNull(message.data),proxy,latestSnapshot.value,latestRoleIds.value,latestNavigation.value,latestOpen.value)
                }
            }
            script=WebViewCompat.addDocumentStartJavaScript(this,runtime,setOf(PAGE_PLUGIN_ORIGIN))
            loadUrl(entry)
        }
    }
    val fontScale=LocalDensity.current.fontScale
    AndroidView(factory={view},modifier=modifier,update={it.settings.textZoom=(100*fontScale).roundToInt()})
    LaunchedEffect(snapshot) {
        // The page pulls its first snapshot itself; later host changes are pushed so an open page stays current.
        reply?.postMessage("""{"type":"push","data":$snapshot}""")
    }
    DisposableEffect(view) {
        onDispose {
            script?.remove()
            WebViewCompat.removeWebMessageListener(view,BRIDGE)
            view.stopLoading()
            view.destroy()
        }
    }
}

private fun answer(raw:String,proxy:JavaScriptReplyProxy,snapshot:String,chatRoleIds:Set<String>,
                   allowNavigation:Boolean,onOpenTarget:(String)->Unit) {
    try {
        val request=JSONObject(raw)
        val id=request.getInt("id")
        when(request.getString("type")) {
            "snapshot" -> proxy.postMessage("""{"id":$id,"ok":true,"data":$snapshot}""")
            "open" -> {
                val target=request.getString("target")
                if(allowNavigation&&allowedTarget(target,chatRoleIds)) {
                    // Reply before navigating: the target may dispose this page and its bridge.
                    proxy.postMessage("""{"id":$id,"ok":true,"data":null}""")
                    onOpenTarget(target)
                } else proxy.postMessage("""{"id":$id,"ok":false,"reason":"PAGE_PLUGIN_TARGET"}""")
            }
            else -> proxy.postMessage("""{"id":$id,"ok":false,"reason":"PAGE_PLUGIN_REQUEST"}""")
        }
    } catch(e:JSONException) {
        Log.w(TAG,"页面插件消息缺少必要字段",e)
    }
}

private fun allowedTarget(target:String,chatRoleIds:Set<String>):Boolean = when {
    target=="chat"||target=="planner" -> true
    target.startsWith("chat:") -> target.removePrefix("chat:") in chatRoleIds
    else -> false
}

private fun blocked()=WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),ByteArrayInputStream(ByteArray(0)))
