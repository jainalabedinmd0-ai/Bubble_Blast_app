package com.example

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    volumeControlStream = AudioManager.STREAM_MUSIC
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
    )
    setContent {
      MyApplicationTheme(darkTheme = true, dynamicColor = false) {
        BubbleShooterWebViewScreen()
      }
    }
  }
}

private class AndroidWebBridge(
  private val context: Context,
  private val adMobManager: AdMobManager
) {
  @JavascriptInterface
  fun openNetworkSettings() {
    val intent =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
      } else {
        Intent(Settings.ACTION_WIFI_SETTINGS)
      }.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    runCatching { context.startActivity(intent) }
  }

  @JavascriptInterface
  fun showAd(adType: String, adUnitId: String) {
    adMobManager.showAd(adType, adUnitId)
  }

  @JavascriptInterface
  fun isAdReady(adType: String): Boolean {
    return adMobManager.isAdReady(adType)
  }

  @JavascriptInterface
  fun getInterstitialAdUnitId(): String {
    return AdMobConfig.interstitialAdUnitId(context)
  }

  @JavascriptInterface
  fun getRewardedAdUnitId(): String {
    return AdMobConfig.rewardedAdUnitId(context)
  }
}

private fun isCurrentlyOnline(context: Context): Boolean {
  val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
  val network = cm.activeNetwork ?: return false
  val caps = cm.getNetworkCapabilities(network) ?: return false
  return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BubbleShooterWebViewScreen() {
  val context = LocalContext.current
  val activity = context as Activity
  val lifecycleOwner = LocalLifecycleOwner.current
  val adMobManager = remember(activity) {
    AdMobManager(activity).apply { initialize() }
  }

  val webView = remember {
    WebView(context).apply {
      layoutParams =
        ViewGroup.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.MATCH_PARENT
        )
      setBackgroundColor(AndroidColor.parseColor("#040712"))
      setLayerType(View.LAYER_TYPE_HARDWARE, null)
      isVerticalScrollBarEnabled = false
      isHorizontalScrollBarEnabled = false

      settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        mediaPlaybackRequiresUserGesture = false
        cacheMode = WebSettings.LOAD_DEFAULT
        allowFileAccess = false
        allowContentAccess = false
        setSupportZoom(false)
        builtInZoomControls = false
        displayZoomControls = false
      }

      addJavascriptInterface(AndroidWebBridge(context, adMobManager), "AndroidAdMob")

      webViewClient =
        object : WebViewClient() {
          override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?
          ): Boolean {
            val url = request?.url?.toString() ?: return false
            return !url.startsWith("file:///android_asset/")
          }

          override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            val online = isCurrentlyOnline(context)
            view?.evaluateJavascript(
              "window.setAndroidNetworkState && window.setAndroidNetworkState($online);",
              null
            )
          }
        }

      loadUrl("file:///android_asset/index.html")
    }
  }

  DisposableEffect(lifecycleOwner, webView, adMobManager) {
    adMobManager.attachWebView(webView)
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    var lastSentOnline: Boolean? = null
    fun pushNetworkState(online: Boolean, force: Boolean = false) {
      if (online) {
        adMobManager.ensurePreloaded()
      }
      if (!force && lastSentOnline == online) return
      lastSentOnline = online
      webView.post {
        webView.evaluateJavascript(
          "window.setAndroidNetworkState && window.setAndroidNetworkState($online);",
          null
        )
      }
    }

    val networkCallback =
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          pushNetworkState(isCurrentlyOnline(context))
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
          pushNetworkState(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
        }

        override fun onLost(network: Network) {
          pushNetworkState(isCurrentlyOnline(context))
        }
      }

    val request =
      NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()
    runCatching { cm?.registerNetworkCallback(request, networkCallback) }

    val lifecycleObserver = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_RESUME -> {
          webView.onResume()
          webView.evaluateJavascript("window.onAndroidResume && window.onAndroidResume();", null)
        }
        Lifecycle.Event.ON_PAUSE -> {
          webView.evaluateJavascript("window.onAndroidPause && window.onAndroidPause();", null)
          webView.onPause()
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

    onDispose {
      adMobManager.detachWebView()
      runCatching { cm?.unregisterNetworkCallback(networkCallback) }
      lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
      webView.destroy()
    }
  }

  BackHandler {
    webView.evaluateJavascript("window.handleAndroidBack && window.handleAndroidBack();") { result ->
      if (result != "true") {
        (context as? ComponentActivity)?.finish()
      }
    }
  }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(Color(0xFF040712))
        .windowInsetsPadding(WindowInsets.safeDrawing)
  ) {
    AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
  }
}
