package com.example

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import java.lang.ref.WeakReference

/**
 * Manages Google AdMob Interstitial and Rewarded ads (strictly no banner ads).
 *
 * Reads unit IDs from [AdMobConfig] (generated from admob_ads/admob_ids.properties), preloads ads
 * automatically with retry backoff, and notifies the WebView when ads open/close.
 */
class AdMobManager(private val activity: Activity) {

  companion object {
    private const val INTERSTITIAL_WAIT_TIMEOUT_MS = 4500L
    private const val REWARDED_WAIT_TIMEOUT_MS = 6000L
    private val RETRY_DELAYS_MS = longArrayOf(5000L, 15000L, 30000L)
  }

  private val mainHandler = Handler(Looper.getMainLooper())
  private var webViewRef: WeakReference<WebView>? = null

  private var initialized = false
  private var sdkReady = false

  private var interstitialAd: InterstitialAd? = null
  private var interstitialUnitId: String = AdMobConfig.interstitialAdUnitId(activity)
  private var isLoadingInterstitial = false
  private var interstitialRetryAttempt = 0
  private var interstitialRetryRunnable: Runnable? = null

  private var rewardedAd: RewardedAd? = null
  private var rewardedUnitId: String = AdMobConfig.rewardedAdUnitId(activity)
  private var isLoadingRewarded = false
  private var rewardedRetryAttempt = 0
  private var rewardedRetryRunnable: Runnable? = null

  private var isShowingAd = false
  private var pendingType: String? = null
  private var pendingUnitId: String? = null
  private var pendingTimeoutRunnable: Runnable? = null

  fun attachWebView(webView: WebView) {
    webViewRef = WeakReference(webView)
  }

  fun detachWebView() {
    clearPendingWait()
    cancelRetryRunnables()
    webViewRef = null
  }

  fun initialize() {
    if (initialized) return
    initialized = true
    mainHandler.post {
      if (activity.isFinishing || activity.isDestroyed) return@post
      runCatching {
        MobileAds.initialize(activity) {
          sdkReady = true
          ensurePreloaded()
        }
      }
    }
  }

  fun ensurePreloaded() {
    mainHandler.post {
      if (!sdkReady || activity.isFinishing || activity.isDestroyed) return@post
      val intId = AdMobConfig.interstitialAdUnitId(activity)
      val rewId = AdMobConfig.rewardedAdUnitId(activity)
      if (interstitialAd == null && !isLoadingInterstitial) {
        preloadInterstitial(intId)
      }
      if (rewardedAd == null && !isLoadingRewarded) {
        preloadRewarded(rewId)
      }
    }
  }

  fun isAdReady(adType: String): Boolean {
    return if (adType.equals("rewarded", ignoreCase = true)) {
      rewardedAd != null
    } else {
      interstitialAd != null
    }
  }

  fun showAd(adType: String, adUnitId: String?) {
    mainHandler.post {
      if (activity.isFinishing || activity.isDestroyed) {
        notifyAdClosed(false)
        return@post
      }
      if (isShowingAd) return@post

      val normalizedType =
        if (adType.equals("rewarded", ignoreCase = true)) "rewarded" else "interstitial"
      val configuredDefault =
        if (normalizedType == "rewarded") {
          AdMobConfig.rewardedAdUnitId(activity)
        } else {
          AdMobConfig.interstitialAdUnitId(activity)
        }
      val targetUnit =
        if (!adUnitId.isNullOrBlank()) adUnitId.trim() else configuredDefault

      if (normalizedType == "rewarded") {
        val readyAd = rewardedAd
        if (readyAd != null && rewardedUnitId == targetUnit) {
          presentRewardedAd(readyAd, targetUnit)
        } else {
          awaitAndShow(normalizedType, targetUnit, REWARDED_WAIT_TIMEOUT_MS)
        }
      } else {
        val readyAd = interstitialAd
        if (readyAd != null && interstitialUnitId == targetUnit) {
          presentInterstitialAd(readyAd, targetUnit)
        } else {
          awaitAndShow(normalizedType, targetUnit, INTERSTITIAL_WAIT_TIMEOUT_MS)
        }
      }
    }
  }

  private fun awaitAndShow(adType: String, unitId: String, timeoutMs: Long) {
    clearPendingWait()
    isShowingAd = true
    pendingType = adType
    pendingUnitId = unitId

    val timeoutRunnable = Runnable {
      if (pendingType == adType) {
        clearPendingWait()
        isShowingAd = false
        notifyAdClosed(false)
      }
    }
    pendingTimeoutRunnable = timeoutRunnable
    mainHandler.postDelayed(timeoutRunnable, timeoutMs)

    if (adType == "rewarded") {
      if (rewardedUnitId != unitId) rewardedAd = null
      preloadRewarded(unitId)
    } else {
      if (interstitialUnitId != unitId) interstitialAd = null
      preloadInterstitial(unitId)
    }
  }

  private fun clearPendingWait() {
    pendingTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
    pendingTimeoutRunnable = null
    pendingType = null
    pendingUnitId = null
  }

  private fun cancelRetryRunnables() {
    interstitialRetryRunnable?.let { mainHandler.removeCallbacks(it) }
    interstitialRetryRunnable = null
    rewardedRetryRunnable?.let { mainHandler.removeCallbacks(it) }
    rewardedRetryRunnable = null
  }

  private fun preloadInterstitial(unitId: String) {
    if (activity.isFinishing || activity.isDestroyed) return
    if (isLoadingInterstitial && interstitialUnitId == unitId) return
    interstitialRetryRunnable?.let { mainHandler.removeCallbacks(it) }
    interstitialRetryRunnable = null

    interstitialUnitId = unitId
    isLoadingInterstitial = true

    val request = AdRequest.Builder().build()
    InterstitialAd.load(
      activity,
      unitId,
      request,
      object : InterstitialAdLoadCallback() {
        override fun onAdLoaded(ad: InterstitialAd) {
          isLoadingInterstitial = false
          interstitialRetryAttempt = 0
          interstitialAd = ad
          if (pendingType == "interstitial" && pendingUnitId == unitId) {
            clearPendingWait()
            presentInterstitialAd(ad, unitId)
          }
        }

        override fun onAdFailedToLoad(error: LoadAdError) {
          isLoadingInterstitial = false
          interstitialAd = null
          if (pendingType == "interstitial" && pendingUnitId == unitId) {
            clearPendingWait()
            isShowingAd = false
            notifyAdClosed(false)
          }
          scheduleInterstitialRetry(unitId)
        }
      }
    )
  }

  private fun scheduleInterstitialRetry(unitId: String) {
    if (activity.isFinishing || activity.isDestroyed) return
    val idx = interstitialRetryAttempt.coerceAtMost(RETRY_DELAYS_MS.lastIndex)
    val delay = RETRY_DELAYS_MS[idx]
    interstitialRetryAttempt++
    val runnable = Runnable { preloadInterstitial(unitId) }
    interstitialRetryRunnable?.let { mainHandler.removeCallbacks(it) }
    interstitialRetryRunnable = runnable
    mainHandler.postDelayed(runnable, delay)
  }

  private fun preloadRewarded(unitId: String) {
    if (activity.isFinishing || activity.isDestroyed) return
    if (isLoadingRewarded && rewardedUnitId == unitId) return
    rewardedRetryRunnable?.let { mainHandler.removeCallbacks(it) }
    rewardedRetryRunnable = null

    rewardedUnitId = unitId
    isLoadingRewarded = true

    val request = AdRequest.Builder().build()
    RewardedAd.load(
      activity,
      unitId,
      request,
      object : RewardedAdLoadCallback() {
        override fun onAdLoaded(ad: RewardedAd) {
          isLoadingRewarded = false
          rewardedRetryAttempt = 0
          rewardedAd = ad
          if (pendingType == "rewarded" && pendingUnitId == unitId) {
            clearPendingWait()
            presentRewardedAd(ad, unitId)
          }
        }

        override fun onAdFailedToLoad(error: LoadAdError) {
          isLoadingRewarded = false
          rewardedAd = null
          if (pendingType == "rewarded" && pendingUnitId == unitId) {
            clearPendingWait()
            isShowingAd = false
            notifyAdClosed(false)
          }
          scheduleRewardedRetry(unitId)
        }
      }
    )
  }

  private fun scheduleRewardedRetry(unitId: String) {
    if (activity.isFinishing || activity.isDestroyed) return
    val idx = rewardedRetryAttempt.coerceAtMost(RETRY_DELAYS_MS.lastIndex)
    val delay = RETRY_DELAYS_MS[idx]
    rewardedRetryAttempt++
    val runnable = Runnable { preloadRewarded(unitId) }
    rewardedRetryRunnable?.let { mainHandler.removeCallbacks(it) }
    rewardedRetryRunnable = runnable
    mainHandler.postDelayed(runnable, delay)
  }

  private fun presentInterstitialAd(ad: InterstitialAd, unitId: String) {
    if (activity.isFinishing || activity.isDestroyed) {
      isShowingAd = false
      notifyAdClosed(false)
      return
    }
    isShowingAd = true
    interstitialAd = null

    ad.fullScreenContentCallback = object : FullScreenContentCallback() {
      override fun onAdShowedFullScreenContent() {
        notifyAdOpened()
      }

      override fun onAdDismissedFullScreenContent() {
        isShowingAd = false
        preloadInterstitial(unitId)
        notifyAdClosed(true)
      }

      override fun onAdFailedToShowFullScreenContent(adError: AdError) {
        isShowingAd = false
        preloadInterstitial(unitId)
        notifyAdClosed(false)
      }
    }
    ad.show(activity)
  }

  private fun presentRewardedAd(ad: RewardedAd, unitId: String) {
    if (activity.isFinishing || activity.isDestroyed) {
      isShowingAd = false
      notifyAdClosed(false)
      return
    }
    isShowingAd = true
    rewardedAd = null
    var rewardEarned = false

    ad.fullScreenContentCallback = object : FullScreenContentCallback() {
      override fun onAdShowedFullScreenContent() {
        notifyAdOpened()
      }

      override fun onAdDismissedFullScreenContent() {
        isShowingAd = false
        preloadRewarded(unitId)
        notifyAdClosed(rewardEarned)
      }

      override fun onAdFailedToShowFullScreenContent(adError: AdError) {
        isShowingAd = false
        preloadRewarded(unitId)
        notifyAdClosed(false)
      }
    }
    ad.show(activity) {
      rewardEarned = true
    }
  }

  private fun notifyAdOpened() {
    mainHandler.post {
      webViewRef?.get()?.evaluateJavascript(
        "window.__onNativeAdOpened && window.__onNativeAdOpened();",
        null
      )
    }
  }

  private fun notifyAdClosed(completed: Boolean) {
    mainHandler.post {
      webViewRef?.get()?.evaluateJavascript(
        "window.__onNativeAdClosed && window.__onNativeAdClosed($completed);",
        null
      )
    }
  }
}
