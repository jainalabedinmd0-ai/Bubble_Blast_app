package com.example

import android.content.Context

/**
 * Centralized AdMob Ad Placement Configuration.
 *
 * Reads all AdMob IDs generated from admob_ads/admob_ids.properties so AndroidManifest.xml,
 * AdMobManager, and the WebView game all share a single source of truth.
 * Strictly Interstitial & Rewarded ads only (no banner ads anywhere).
 */
object AdMobConfig {
  fun appId(context: Context): String =
    context.getString(R.string.admob_app_id).trim()

  fun interstitialAdUnitId(context: Context): String =
    context.getString(R.string.admob_interstitial_id).trim()

  fun rewardedAdUnitId(context: Context): String =
    context.getString(R.string.admob_rewarded_id).trim()
}
