package expo.modules.blurrecents

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.ImageView

// Jeda singkat agar layar Recents sudah tergambar sebelum screenshot diambil
private const val SCREENSHOT_DELAY_MS = 200L

class RecentsBlurService : AccessibilityService() {
  private val handler = Handler(Looper.getMainLooper())
  private var overlay: View? = null
  private var pending = false

  // Dinaikkan saat Recents ditinggalkan, supaya screenshot yang masih berjalan dibatalkan
  private var requestToken = 0

  override fun onAccessibilityEvent(event: AccessibilityEvent) {
    if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

    if (isRecentsWindow(event)) {
      onRecentsOpened()
    } else {
      // Pengguna membuka app lain, menutup Recents, atau pindah layar
      removeOverlay()
    }
  }

  override fun onInterrupt() {
    removeOverlay()
  }

  override fun onUnbind(intent: Intent?): Boolean {
    removeOverlay()
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    removeOverlay()
    super.onDestroy()
  }

  // Nama jendela Recents berbeda di tiap HP, jadi dicocokkan dari nama kelasnya
  private fun isRecentsWindow(event: AccessibilityEvent): Boolean {
    val cls = event.className?.toString() ?: return false
    return cls.contains("Recents", ignoreCase = true) ||
      cls.contains("Overview", ignoreCase = true) ||
      cls.contains("quickstep", ignoreCase = true)
  }

  private fun onRecentsOpened() {
    if (overlay != null || pending || !hasSelectedApps()) return
    pending = true
    val token = ++requestToken
    handler.postDelayed({ takeScreenshotAndBlur(token) }, SCREENSHOT_DELAY_MS)
  }

  private fun takeScreenshotAndBlur(token: Int) {
    if (token != requestToken) {
      pending = false
      return
    }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
      pending = false
      return
    }

    takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
      override fun onSuccess(result: ScreenshotResult) {
        val buffer = result.hardwareBuffer
        val bitmap = runCatching {
          Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
            ?.copy(Bitmap.Config.ARGB_8888, false)
        }.getOrNull()
        buffer.close()
        // Jangan pasang overlay jika Recents sudah ditutup saat screenshot diambil
        if (token != requestToken) return
        pending = false
        showOverlay(bitmap)
      }

      override fun onFailure(errorCode: Int) {
        if (token != requestToken) return
        pending = false
        // Screenshot gagal: tetap tutup dengan overlay gelap seperti Android 11
        showOverlay(null)
      }
    })
  }

  private fun showOverlay(bitmap: Bitmap?) {
    removeOverlay()
    val intensity = readIntensity().coerceIn(0, 100)
    if (intensity <= 0) return

    val radius = intensity * BLUR_DP_PER_STEP * resources.displayMetrics.density
    val view = ImageView(this).apply {
      scaleType = ImageView.ScaleType.FIT_XY
      if (bitmap != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        setImageBitmap(bitmap)
        setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
      } else {
        val alpha = (intensity / 100f) * OVERLAY_MAX_ALPHA
        setBackgroundColor(Color.argb((alpha * 255).toInt(), 0, 0, 0))
      }
    }

    // FLAG_NOT_TOUCHABLE: sentuhan tetap sampai ke Recents, jadi kartu app tetap bisa dipilih
    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.MATCH_PARENT,
      WindowManager.LayoutParams.MATCH_PARENT,
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
      PixelFormat.TRANSLUCENT
    )
    val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    overlay = runCatching {
      wm.addView(view, params)
      view
    }.getOrNull()
  }

  private fun removeOverlay() {
    requestToken++
    handler.removeCallbacksAndMessages(null)
    pending = false
    val view = overlay ?: return
    overlay = null
    val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    runCatching { wm.removeView(view) }
  }

  private fun hasSelectedApps(): Boolean =
    prefs().getStringSet(KEY_SELECTED_APPS, emptySet())?.isNotEmpty() == true

  private fun readIntensity(): Int =
    prefs().getInt(KEY_INTENSITY, DEFAULT_INTENSITY)

  private fun prefs() =
    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
