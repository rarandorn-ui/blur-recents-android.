package expo.modules.blurrecents

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.content.Context
import android.graphics.Bitmap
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

// Cadangan untuk Android 11: overlay gelap tanpa screenshot
private val OVERLAY_COLOR: Int = 0xE6000000L.toInt()

class RecentsBlurService : AccessibilityService() {
  private val handler = Handler(Looper.getMainLooper())
  private var overlay: View? = null
  private var pending = false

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
    handler.postDelayed({ takeScreenshotAndBlur() }, SCREENSHOT_DELAY_MS)
  }

  private fun takeScreenshotAndBlur() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
      pending = false
      return
    }

    takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
      override fun onSuccess(result: ScreenshotResult) {
        val buffer = result.hardwareBuffer
        val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
          ?.copy(Bitmap.Config.ARGB_8888, false)
        buffer.close()
        pending = false
        showOverlay(bitmap)
      }

      override fun onFailure(errorCode: Int) {
        pending = false
      }
    })
  }

  private fun showOverlay(bitmap: Bitmap?) {
    removeOverlay()
    val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    val radius = radiusPx()

    val view = ImageView(this).apply {
      scaleType = ImageView.ScaleType.FIT_XY
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && bitmap != null && radius > 0f) {
        setImageBitmap(bitmap)
        setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
      } else {
        setBackgroundColor(OVERLAY_COLOR)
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
    wm.addView(view, params)
    overlay = view
  }

  private fun removeOverlay() {
    handler.removeCallbacksAndMessages(null)
    pending = false
    val view = overlay ?: return
    overlay = null
    val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    runCatching { wm.removeView(view) }
  }

  private fun hasSelectedApps(): Boolean =
    prefs().getStringSet(KEY_SELECTED_APPS, emptySet())?.isNotEmpty() == true

  private fun radiusPx(): Float =
    readIntensity() * BLUR_DP_PER_STEP * resources.displayMetrics.density

  private fun readIntensity(): Int =
    prefs().getInt(KEY_INTENSITY, DEFAULT_INTENSITY)

  private fun prefs() =
    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
