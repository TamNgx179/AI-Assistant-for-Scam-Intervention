package com.secureshark.callobserver

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.kotlin.functions.Queues

/** Exposes a state only. No microphone, phone number, call log or media content. */
class CallObserverModule : Module() {
  private var callback: TelephonyCallback? = null
  private var observed: Int? = null
  private val context get() = appContext.reactContext
  private fun phoneAllowed() = context?.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
  private fun state(): Map<String,String> {
    val ctx = context ?: return mapOf("state" to "unknown", "source" to "unavailable")
    val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    if (audio?.mode == AudioManager.MODE_IN_COMMUNICATION || audio?.mode == AudioManager.MODE_IN_CALL)
      return mapOf("state" to "active", "source" to "audio")
    if (!phoneAllowed()) return mapOf("state" to "unknown", "source" to "permission")
    val phone = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
      ?: return mapOf("state" to "unknown", "source" to "unavailable")
    val value = if (Build.VERSION.SDK_INT >= 31) observed else {
      @Suppress("DEPRECATION")
      try { phone.callState } catch (_: SecurityException) { null }
    }
    return mapOf("state" to when (value) {
      TelephonyManager.CALL_STATE_RINGING, TelephonyManager.CALL_STATE_OFFHOOK -> "active"
      TelephonyManager.CALL_STATE_IDLE -> "inactive"
      else -> "unknown"
    }, "source" to "phone")
  }
  private fun stop() {
    if (Build.VERSION.SDK_INT >= 31) callback?.let { cb ->
      try { (context?.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager)?.unregisterTelephonyCallback(cb) }
      catch (_: Exception) { }
    }
    callback=null; observed=null
  }
  override fun definition() = ModuleDefinition {
    Name("SecureSharkCallObserver")
    AsyncFunction("start") {
      stop()
      if (Build.VERSION.SDK_INT >= 31 && phoneAllowed()) {
        val ctx=context
        val phone=ctx?.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        if (ctx!=null && phone!=null) {
          val cb=object: TelephonyCallback(), TelephonyCallback.CallStateListener {
            override fun onCallStateChanged(value:Int) { observed=value }
          }
          try { phone.registerTelephonyCallback(ctx.mainExecutor,cb);callback=cb } catch (_: Exception) { }
        }
      }
      state()
    }.runOnQueue(Queues.MAIN)
    AsyncFunction("snapshot") { state() }.runOnQueue(Queues.MAIN)
    AsyncFunction("stop") { stop() }.runOnQueue(Queues.MAIN)
    OnDestroy { stop() }
  }
}
