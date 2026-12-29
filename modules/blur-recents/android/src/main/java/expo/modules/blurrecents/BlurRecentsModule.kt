package expo.modules.blurrecents

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

internal const val PREFS_NAME = "blur_recents"
internal const val KEY_ENABLED = "enabled"
internal const val KEY_INTENSITY = "intensity"
internal const val KEY_SELECTED_APPS = "selected_apps"
internal const val DEFAULT_INTENSITY = 60

// Radius blur dalam dp untuk setiap 1 poin intensitas. Intensitas 100 berarti 50 dp.
internal const val BLUR_DP_PER_STEP = 0.5f

// Cadangan untuk Android 11: overlay gelap. Intensitas 100 berarti opacity 90%.
private const val OVERLAY_TAG = "blur_recents_overlay"
internal const val OVERLAY_MAX_ALPHA = 0.9f

class BlurRecentsModule : Module() {
  @Volatile
  private var obscured = false

  override fun definition() = ModuleDefinition {
    Name("BlurRecents")

    Function("enable") {
      prefs()?.edit()?.putBoolean(KEY_ENABLED, true)?.apply()
    }

    Function("disable") {
      prefs()?.edit()?.putBoolean(KEY_ENABLED, false)?.apply()
      appContext.currentActivity?.let { applyObscured(it, false) }
    }

    Function("isEnabled") {
      readEnabled()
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

    Function("getInstalledApps") {
      val ctx = appContext.reactContext ?: return@Function emptyList<Map<String, String>>()
      val pm = ctx.packageManager
      val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
      pm.queryIntentActivities(intent, 0)
        .filter { it.activityInfo.packageName != ctx.packageName }
        .map { mapOf("packageName" to it.activityInfo.packageName, "label" to it.loadLabel(pm).toString()) }
        .distinctBy { it["packageName"] }
        .sortedBy { it["label"] }
    }

    Function("getSelectedApps") {
      readSelectedApps().toList()
    }

    Function("setSelectedApps") { packages: List<String> ->
      prefs()?.edit()?.putStringSet(KEY_SELECTED_APPS, packages.toSet())?.apply()
    }

    Function("isAccessibilityEnabled") {
      val ctx = appContext.reactContext ?: return@Function false
      isServiceEnabled(ctx)
    }

    Function("openAccessibilitySettings") {
      appContext.reactContext?.startActivity(
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      )
    }

    // ---- Layar Diagnostik: log terakhir, ringkasan status, salin & bagikan ----

    Function("getDiagLog") {
      appContext.reactContext?.let { DiagLog.init(it) }
      DiagLog.read()
    }

    Function("clearDiagLog") {
      DiagLog.clear()
    }

    Function("getDiagInfo") {
      val ctx = appContext.reactContext
      val versionName = ctx?.let {
        runCatching { it.packageManager.getPackageInfo(it.packageName, 0).versionName }.getOrNull()
      } ?: "?"
      mapOf<String, Any>(
        "appVersion" to versionName,
        "androidRelease" to Build.VERSION.RELEASE,
        "sdk" to Build.VERSION.SDK_INT,
        "serviceEnabled" to (ctx?.let { isServiceEnabled(it) } ?: false),
        "canTakeScreenshot" to (ctx?.let { serviceCanTakeScreenshot(it) } ?: false)
      )
    }

    Function("copyText") { text: String ->
      val ctx = appContext.reactContext ?: return@Function false
      val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return@Function false
      runCatching { cm.setPrimaryClip(ClipData.newPlainText("Blur Recents", text)) }.isSuccess
    }

    Function("shareText") { title: String, text: String ->
      val ctx = appContext.reactContext ?: return@Function false
      val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, text)
      }
      val chooser = Intent.createChooser(send, title).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      runCatching { ctx.startActivity(chooser) }.isSuccess
    }

    // Dipanggil saat app pindah ke background, sebelum layar Recents diambil
    OnActivityEntersBackground {
      if (readEnabled()) {
        appContext.currentActivity?.let { applyObscured(it, true) }
      }
    }

    // Dipanggil saat app kembali ke depan
    OnActivityEntersForeground {
      appContext.currentActivity?.let { applyObscured(it, false) }
    }
  }

  private fun isServiceEnabled(ctx: Context): Boolean {
    val enabledServices = Settings.Secure.getString(
      ctx.contentResolver,
      Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    val service = ComponentName(ctx, RecentsBlurService::class.java)
    return enabledServices.split(':').any { entry ->
      ComponentName.unflattenFromString(entry.trim()) == service
    }
  }

  // Apakah layanan RecentsBlurService yang aktif benar-benar bisa mengambil
  // screenshot di HP ini (kapabilitasnya diberikan saat izin Accessibility aktif)
  private fun serviceCanTakeScreenshot(ctx: Context): Boolean {
    return runCatching {
      val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        ?: return@runCatching false
      val services = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
      val mine = services.firstOrNull { info ->
        val si = info.resolveInfo?.serviceInfo
        si != null && si.packageName == ctx.packageName && si.name.endsWith("RecentsBlurService")
      } ?: return@runCatching false
      (mine.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT) != 0
    }.getOrDefault(false)
  }

  private fun prefs() =
    appContext.reactContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  private fun readEnabled(): Boolean =
    prefs()?.getBoolean(KEY_ENABLED, false) ?: false

  private fun readIntensity(): Int =
    prefs()?.getInt(KEY_INTENSITY, DEFAULT_INTENSITY) ?: DEFAULT_INTENSITY

  private fun readSelectedApps(): Set<String> =
    prefs()?.getStringSet(KEY_SELECTED_APPS, emptySet()) ?: emptySet()

  private fun applyObscured(activity: Activity, isObscured: Boolean) {
    activity.runOnUiThread {
      val decor = activity.window.decorView
      obscured = isObscured
      applyBlur(decor, if (isObscured) readIntensity() else 0)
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

    // Android 11: cadangan berupa overlay gelap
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
