package com.secureshark.screencapture

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import expo.modules.kotlin.functions.Queues
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.util.function.Consumer

/**
 * P28a: whether this app is visible in a screen recording or share (Android 15+,
 * WindowManager.addScreenRecordingCallback). Exposes a state only: no capture content, no app list.
 * Older Android: "unknown", and JS asks for FLAG_SECURE on sensitive screens instead.
 */
class ScreenCaptureModule : Module() {
  private var activity: Activity? = null
  private var callback: Consumer<Int>? = null
  private var state = "unknown"

  private fun stateOf(value: Int) =
    if (value == WindowManager.SCREEN_RECORDING_STATE_VISIBLE) "on" else "off"

  private fun start(): Map<String, String> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
      return mapOf("state" to "unknown", "source" to "unsupported")
    }
    val current = appContext.currentActivity ?: return mapOf("state" to "unknown", "source" to "unavailable")
    if (current !== activity || callback == null) {
      stop()
      val listener = Consumer<Int> { value ->
        state = stateOf(value)
        sendEvent("onChange", mapOf("state" to state))
      }
      try {
        val initial = current.windowManager.addScreenRecordingCallback(current.mainExecutor, listener)
        activity = current
        callback = listener
        state = stateOf(initial)
      } catch (_: SecurityException) {
        return mapOf("state" to "unknown", "source" to "permission")
      } catch (_: Exception) {
        return mapOf("state" to "unknown", "source" to "unavailable")
      }
    }
    return mapOf("state" to state, "source" to "recording-callback")
  }

  private fun stop() {
    val registered = callback
    val owner = activity
    if (registered != null && owner != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
      try {
        owner.windowManager.removeScreenRecordingCallback(registered)
      } catch (_: Exception) {
      }
    }
    callback = null
    activity = null
    state = "unknown"
  }

  override fun definition() = ModuleDefinition {
    Name("SecureSharkScreenCapture")
    Events("onChange")
    AsyncFunction("start") { start() }.runOnQueue(Queues.MAIN)
    AsyncFunction("stop") { stop() }.runOnQueue(Queues.MAIN)
    AsyncFunction("setSecure") { on: Boolean ->
      val window = appContext.currentActivity?.window ?: return@AsyncFunction false
      if (on) {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
      } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
      }
      true
    }.runOnQueue(Queues.MAIN)
    OnDestroy { stop() }
  }
}