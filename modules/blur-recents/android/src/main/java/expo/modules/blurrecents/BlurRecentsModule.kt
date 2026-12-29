package expo.modules.blurrecents

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

private const val PREFS_NAME = "blur_recents"
private const val KEY_INTENSITY = "intensity"
private const val DEFAULT_INTENSITY = 60

// Radius blur dalam dp untuk setiap 1 poin intensitas. Intensitas 100 berarti 50 dp.
private const val BLUR_DP_PER_STEP = 0.5f

// Cadangan untuk Android 10 dan 11: overlay gelap. Intensitas 100 berarti opacity 90%.
private const val OVERLAY_TAG = "blur_recents_overlay"
private const val OVERLAY_MAX_ALPHA = 0.9f

class BlurRecentsModule : Module() {
  private var enabled = false
  private var obscured = false

  override fun definition() = ModuleDefinition {
    Name("BlurRecents")

    Function("enable") {
      enabled = true
    }

    Function("disable") {
      enabled = false
      appContext.currentActivity?.let { applyObscured(it, false) }
    }

    Function("isEnabled") {
      enabled
    }

    Function("setIntensity") { value: Int ->
      val clamped = value.coerceIn(0, 100)
      prefs()?.edit()?.putInt(KEY_INTENSITY, clamped)?.apply()

      // Jika app sedang di background, terapkan langsung ke tampilan
      appContext.currentActivity?.let { activity ->
        if (obscured) {
          activity.runOnUiThread { applyBlur(activity.window.decorView, clamped) }
        }
      }
    }

    Function("getIntensity") {
      readIntensity()
    }

    // Dipanggil saat app pindah ke background, sebelum layar Recents diambil
    OnActivityEntersBackground {
      if (enabled) {
        appContext.currentActivity?.let { applyObscured(it, true) }
      }
    }

    // Dipanggil saat app kembali ke depan
    OnActivityEntersForeground {
      appContext.currentActivity?.let { applyObscured(it, false) }
    }
  }

  private fun prefs() =
    appContext.reactContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private fun readIntensity(): Int =
    prefs()?.getInt(KEY_INTENSITY, DEFAULT_INTENSITY) ?: DEFAULT_INTENSITY

  private fun applyObscured(activity: Activity, isObscured: Boolean) {
    activity.runOnUiThread {
      val window = activity.window
      val decor = window.decorView
      obscured = isObscured

      if (isObscured) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        applyBlur(decor, readIntensity())
      } else {
        applyBlur(decor, 0)
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
      }

      // API ini baru ada di Android 13 (API 33)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        activity.setRecentsScreenshotEnabled(!isObscured)
      }
    }
  }

  private fun applyBlur(view: View, intensity: Int) {
    // Android 12 ke atas: blur sungguhan dengan RenderEffect
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      if (intensity <= 0) {
        view.setRenderEffect(null)
        return
      }
      val radiusPx = intensity * BLUR_DP_PER_STEP * view.resources.displayMetrics.density
      view.setRenderEffect(
        RenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
      )
      return
    }

    // Android 10 dan 11: cadangan berupa overlay gelap
    val decor = view as? ViewGroup ?: return
    if (intensity <= 0) {
      removeOverlay(decor)
      return
    }
    val alpha = (intensity / 100f) * OVERLAY_MAX_ALPHA
    val overlay = decor.findViewWithTag<View>(OVERLAY_TAG) ?: createOverlay(decor)
    overlay.setBackgroundColor(Color.argb((alpha * 255).toInt(), 0, 0, 0))
  }

  private fun createOverlay(decor: ViewGroup): View {
    val overlay = View(decor.context).apply {
      tag = OVERLAY_TAG
      isClickable = true
      layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT
      )
    }
    decor.addView(overlay)
    return overlay
  }

  private fun removeOverlay(decor: ViewGroup) {
    decor.findViewWithTag<View>(OVERLAY_TAG)?.let { decor.removeView(it) }
  }
}
