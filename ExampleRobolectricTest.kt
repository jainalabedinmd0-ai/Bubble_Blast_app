package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Bubble Blast", appName)
  }

  @Test
  fun `admob config ids are loaded`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertTrue(AdMobConfig.appId(context).startsWith("ca-app-pub-"))
    assertTrue(AdMobConfig.interstitialAdUnitId(context).startsWith("ca-app-pub-"))
    assertTrue(AdMobConfig.rewardedAdUnitId(context).startsWith("ca-app-pub-"))
  }
}
