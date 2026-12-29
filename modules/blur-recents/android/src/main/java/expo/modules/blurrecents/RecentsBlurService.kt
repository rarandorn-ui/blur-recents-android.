package expo.modules.blurrecents

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import java.util.Locale

private const val TAG = "BlurRecents"

// Jeda singkat agar layar Recents dan kartunya sudah tergambar sebelum dicek
private const val SETTLE_DELAY_MS = 180L

// Jeda sebelum mencoba screenshot lagi kalau percobaan pertama gagal
private const val SCREENSHOT_RETRY_DELAY_MS = 250L
private const val MAX_SCREENSHOT_ATTEMPTS = 2

// Radius sudut kartu di Recents, dalam dp
private const val CARD_CORNER_DP = 16f

// Batas kartu yang dicari dalam satu layar Recents
private const val MAX_OVERLAYS = 8

// Batas penelusuran pohon aksesibilitas
private const val MAX_NODES = 600
private const val MAX_NODE_DEPTH = 40

// Kartu Recents tegak: minimal 30% lebar layar dan 22% tinggi layar
private const val MIN_CARD_WIDTH_RATIO = 0.30f
private const val MIN_CARD_HEIGHT_RATIO = 0.22f

// Label app di-cache sebentar supaya tidak query PackageManager tiap event
private const val LABEL_CACHE_MS = 60_000L

// Nama kelas jendela Recents berbeda di tiap HP. Ini hanya petunjuk tambahan;
// penentuan utama tetap dari isi jendela (kartu app yang tampil).
private val RECENTS_CLASS_HINTS = listOf(
  "recents", "overview", "quickstep", "taskview",
  "taskswitcher", "appswitcher", "multitask", "recentapps", "smoothswitch"
)

private data class TaskCard(val rect: Rect, val packageName: String, val label: String)

private class NodeSnap(val rect: Rect, val texts: List<String>)

private class LabelMatch(val packageName: String, val label: String, val exact: Boolean)

class RecentsBlurService : AccessibilityService() {
  private val handler = Handler(Looper.getMainLooper())
  private val overlayViews = mutableListOf<View>()
  private var overlaysShownFor: List<TaskCard> = emptyList()

  // Target yang sedang menunggu screenshot selesai
  private var pendingTargets: List<TaskCard>? = null

  // Dinaikkan tiap kali overlay dibersihkan atau diganti, supaya hasil screenshot
  // (atau retry) yang masih berjalan bisa dibatalkan
  private var captureToken = 0

  private var lastRecentsPackage: String? = null

  private var homePackage: String? = null
  private var homeResolved = false

  private var labelMap: Map<String, String> = emptyMap() // label huruf kecil -> package
  private var labelMapAt = 0L

  private val evaluateRunnable = Runnable { evaluate() }

  override fun onAccessibilityEvent(event: AccessibilityEvent) {
    val pkg = event.packageName?.toString().orEmpty()
    if (pkg == packageName) return

    when (event.eventType) {
      AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
        val cls = event.className?.toString().orEmpty()
        if (pkg == homePackageName() || looksLikeRecentsClass(cls)) {
          scheduleEvaluate()
        } else {
          // Pengguna pindah ke app lain / layar lain: Recents sudah ditinggalkan
          handler.removeCallbacks(evaluateRunnable)
          clearOverlays()
        }
      }

      AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
        // Isi layar Recents berubah (kartu digeser, posisi berubah): perbarui overlay
        if (pkg == homePackageName() || pkg == lastRecentsPackage) {
          scheduleEvaluate()
        }
      }
    }
  }

  override fun onInterrupt() {
    clearOverlays()
  }

  override fun onUnbind(intent: Intent?): Boolean {
    handler.removeCallbacksAndMessages(null)
    clearOverlays()
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    handler.removeCallbacksAndMessages(null)
    clearOverlays()
    super.onDestroy()
  }

  private fun scheduleEvaluate() {
    handler.removeCallbacks(evaluateRunnable)
    handler.postDelayed(evaluateRunnable, SETTLE_DELAY_MS)
  }

  private fun evaluate() {
    val root = rootInActiveWindow
    if (root == null) {
      clearOverlays()
      return
    }
    val pkg = root.packageName?.toString().orEmpty()
    if (pkg == packageName) return

    val selected = selectedApps()
    if (selected.isEmpty()) {
      clearOverlays()
      return
    }

    val dm = resources.displayMetrics
    val cards = findTaskCards(root, dm.widthPixels, dm.heightPixels)

    if (cards.isEmpty()) {
      // Bukan layar Recents (mis. masih di Home) atau kartu tidak terbaca
      clearOverlays()
      return
    }

    lastRecentsPackage = pkg
    val targets = cards.filter { it.packageName in selected }
    Log.d(
      TAG,
      "Recents ($pkg): ${cards.size} kartu terbaca, ${targets.size} dipilih: " +
        cards.joinToString { "${it.label}@${it.rect.toShortString()}" }
    )

    if (targets.isEmpty()) {
      clearOverlays()
      return
    }
    if (overlaysShownFor == targets || pendingTargets == targets) return
    capture(targets)
  }

  private fun capture(targets: List<TaskCard>, attempt: Int = 1) {
    val token = if (attempt <= 1) ++captureToken else captureToken
    if (attempt <= 1) {
      removeOverlayViews()
      overlaysShownFor = emptyList()
      pendingTargets = targets
    }

    val intensity = readIntensity().coerceIn(0, 100)
    if (intensity <= 0 || targets.isEmpty()) {
      pendingTargets = null
      return
    }

    // Di bawah Android 12 belum ada RenderEffect: kartu terpilih digelapkan
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
      showDimOverlays(targets, intensity)
      return
    }

    if (token != captureToken) return
    val callback = object : TakeScreenshotCallback {
      override fun onSuccess(result: ScreenshotResult) {
        if (token != captureToken) return
        val bitmap = runCatching {
          val buffer = result.hardwareBuffer
          try {
            Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
              ?.copy(Bitmap.Config.ARGB_8888, false)
          } finally {
            buffer.close()
          }
        }.getOrNull()

        if (bitmap == null) {
          retryOrDim(targets, attempt, token, "bitmap kosong")
        } else {
          showBlurOverlays(targets, bitmap, intensity)
        }
      }

      override fun onFailure(errorCode: Int) {
        Log.w(TAG, "Screenshot gagal (kode $errorCode), percobaan $attempt")
        if (token != captureToken) return
        retryOrDim(targets, attempt, token, "kode $errorCode")
      }
    }

    runCatching {
      takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, callback)
    }.onFailure {
      retryOrDim(targets, attempt, token, it.message ?: "gagal")
    }
  }

  private fun retryOrDim(targets: List<TaskCard>, attempt: Int, token: Int, reason: String) {
    if (token != captureToken) return
    if (attempt < MAX_SCREENSHOT_ATTEMPTS) {
      handler.postDelayed({
        if (token == captureToken) capture(targets, attempt + 1)
      }, SCREENSHOT_RETRY_DELAY_MS)
      return
    }
    Log.w(TAG, "Screenshot tetap gagal ($reason); pakai lapisan gelap di kartu terpilih")
    showDimOverlays(targets, readIntensity())
  }

  // Blur sungguhan (Android 12 ke atas): potongan screenshot kartu terpilih diblur
  // sesuai intensitas, lalu dipasang tepat di atas kartu itu saja
  private fun showBlurOverlays(targets: List<TaskCard>, bitmap: Bitmap, intensity: Int) {
    removeOverlayViews()
    val dm = resources.displayMetrics
    val density = dm.density
    val radius = intensity * BLUR_DP_PER_STEP * density
    val corner = CARD_CORNER_DP * density
    val sx = bitmap.width.toFloat() / dm.widthPixels
    val sy = bitmap.height.toFloat() / dm.heightPixels
    val outline = roundedOutline(corner)

    val shown = ArrayList<TaskCard>()
    for (card in targets) {
      if (shown.size >= MAX_OVERLAYS) break
      val visible = Rect(card.rect)
      if (!visible.intersect(0, 0, dm.widthPixels, dm.heightPixels)) continue
      if (visible.width() <= 0 || visible.height() <= 0) continue

      val cropRect = Rect(
        (visible.left * sx).toInt(),
        (visible.top * sy).toInt(),
        (visible.right * sx).toInt(),
        (visible.bottom * sy).toInt()
      )
      if (!cropRect.intersect(0, 0, bitmap.width, bitmap.height)) continue
      if (cropRect.width() <= 0 || cropRect.height() <= 0) continue

      val crop = runCatching {
        Bitmap.createBitmap(bitmap, cropRect.left, cropRect.top, cropRect.width(), cropRect.height())
      }.getOrNull() ?: continue

      val view = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_XY
        setImageBitmap(crop)
        setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        outlineProvider = outline
        clipToOutline = true
      }
      if (addOverlay(view, visible)) shown += card
    }
    overlaysShownFor = shown
    pendingTargets = null
  }

  // Cadangan Android 11 / saat screenshot gagal: kartu terpilih digelapkan
  // sesuai slider. Kartu lain tetap jelas.
  private fun showDimOverlays(targets: List<TaskCard>, intensity: Int) {
    removeOverlayViews()
    val value = intensity.coerceIn(0, 100)
    if (value <= 0) {
      overlaysShownFor = emptyList()
      pendingTargets = null
      return
    }
    val density = resources.displayMetrics.density
    val corner = CARD_CORNER_DP * density
    val alpha = ((value / 100f) * OVERLAY_MAX_ALPHA * 255).toInt()

    val shown = ArrayList<TaskCard>()
    for (card in targets) {
      if (shown.size >= MAX_OVERLAYS) break
      val bg = GradientDrawable().apply {
        setColor(Color.argb(alpha, 0, 0, 0))
        cornerRadius = corner
      }
      val view = View(this).apply { background = bg }
      if (addOverlay(view, card.rect)) shown += card
    }
    overlaysShownFor = shown
    pendingTargets = null
  }

  private fun addOverlay(view: View, rect: Rect): Boolean {
    if (rect.width() <= 0 || rect.height() <= 0) return false
    // FLAG_NOT_TOUCHABLE: sentuhan tetap sampai ke Recents, kartu tetap bisa dipilih
    val params = WindowManager.LayoutParams(
      rect.width(),
      rect.height(),
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
      PixelFormat.TRANSLUCENT
    ).apply {
      gravity = Gravity.TOP or Gravity.START
      x = rect.left
      y = rect.top
    }
    return runCatching {
      windowManager().addView(view, params)
      overlayViews += view
      true
    }.getOrElse {
      Log.w(TAG, "Gagal memasang overlay: ${it.message}")
      false
    }
  }

  private fun removeOverlayViews() {
    if (overlayViews.isEmpty()) return
    val wm = windowManager()
    for (view in overlayViews) {
      runCatching { wm.removeView(view) }
    }
    overlayViews.clear()
  }

  private fun clearOverlays() {
    captureToken++
    pendingTargets = null
    overlaysShownFor = emptyList()
    removeOverlayViews()
  }

  private fun windowManager() =
    getSystemService(Context.WINDOW_SERVICE) as WindowManager

  private fun roundedOutline(radiusPx: Float) = object : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
      val r = minOf(radiusPx, minOf(view.width, view.height) / 2f)
      outline.setRoundRect(0, 0, view.width, view.height, r)
    }
  }

  // ---- Pembacaan kartu app di layar Recents lewat pohon aksesibilitas ----

  private fun findTaskCards(root: AccessibilityNodeInfo, sw: Int, sh: Int): List<TaskCard> {
    refreshLabelMap()
    if (labelMap.isEmpty()) return emptyList()

    val snaps = ArrayList<NodeSnap>()
    collectSnaps(root, snaps, 0)
    if (snaps.isEmpty()) return emptyList()

    // 1. Calon kartu: node yang ukurannya seperti kartu Recents dan bukan kontainer
    val cardRects = ArrayList<Rect>()
    for (snap in snaps) {
      val r = snap.rect
      if (!isTaskCardBounds(r, sw, sh)) continue
      if (hasSmallerCardInside(snaps, r, sw, sh)) continue
      if (cardRects.none { it == r }) cardRects += Rect(r)
    }
    if (cardRects.isEmpty()) return emptyList()

    // 2. Cocokkan tiap kartu dengan app lewat teks di dalam / tepat di sekitar kartu
    val result = ArrayList<TaskCard>()
    for (r in cardRects) {
      val match = matchCardLabel(r, snaps, sw, sh) ?: continue
      result += TaskCard(Rect(r), match.packageName, match.label)
    }
    return result
  }

  private fun isTaskCardBounds(r: Rect, sw: Int, sh: Int): Boolean {
    val w = r.width()
    val h = r.height()
    if (w <= 0 || h <= 0) return false
    if (w < sw * MIN_CARD_WIDTH_RATIO || h < sh * MIN_CARD_HEIGHT_RATIO) return false
    // Kontainer layar penuh (RecentsView, recycler) bukan kartu
    if (w > sw * 0.95f && h > sh * 0.5f) return false
    // Kartu Recents berbentuk tegak (lebih tinggi daripada lebar)
    if (h < w * 0.9f) return false
    // Sebagian besar harus masih di dalam layar
    if (r.right <= 0 || r.bottom <= 0 || r.left >= sw || r.top >= sh) return false
    return true
  }

  private fun hasSmallerCardInside(snaps: List<NodeSnap>, rect: Rect, sw: Int, sh: Int): Boolean {
    val area = rect.width().toLong() * rect.height()
    for (other in snaps) {
      val q = other.rect
      if (q == rect) continue
      val qArea = q.width().toLong() * q.height()
      if (qArea >= area * 0.85) continue
      if (!isTaskCardBounds(q, sw, sh)) continue
      if (rect.contains(q)) return true
    }
    return false
  }

  private fun matchCardLabel(card: Rect, snaps: List<NodeSnap>, sw: Int, sh: Int): LabelMatch? {
    val expanded = Rect(card)
    expanded.inset(-(sw * 0.05f).toInt(), -(sh * 0.03f).toInt())
    expanded.top -= (sh * 0.06f).toInt()

    var bestScore = Int.MAX_VALUE
    var best: LabelMatch? = null

    for (snap in snaps) {
      if (snap.texts.isEmpty()) continue
      val r = snap.rect
      val inCore = card.contains(r.centerX(), r.centerY())
      if (!inCore && !expanded.contains(r.centerX(), r.centerY())) continue
      for (text in snap.texts) {
        val m = matchLabel(text) ?: continue
        val score = (if (inCore) 0 else 2) + (if (m.exact) 0 else 1)
        if (score < bestScore || (score == bestScore && m.label.length > (best?.label?.length ?: 0))) {
          bestScore = score
          best = m
        }
      }
    }
    return best
  }

  private fun matchLabel(raw: String): LabelMatch? {
    val text = raw.trim().lowercase(Locale.ROOT)
    if (text.length < 2) return null

    // Cocok persis, mis. "Chrome" atau "WhatsApp"
    labelMap[text]?.let { return LabelMatch(it, text, true) }

    // Cocok dengan keterangan tambahan, mis. "Chrome, 1 dari 3"
    var bestLabel: String? = null
    for (label in labelMap.keys) {
      if (label.length < 2 || label.length >= text.length) continue
      if (!text.startsWith(label)) continue
      val next = text[label.length]
      if (next.isLetterOrDigit()) continue
      if (bestLabel == null || label.length > bestLabel.length) bestLabel = label
    }
    val label = bestLabel ?: return null
    val pkg = labelMap[label] ?: return null
    return LabelMatch(pkg, label, false)
  }

  private fun collectSnaps(node: AccessibilityNodeInfo, out: MutableList<NodeSnap>, depth: Int) {
    if (out.size >= MAX_NODES) return
    val r = Rect()
    node.getBoundsInScreen(r)
    val texts = ArrayList<String>(2)
    val t = node.text?.toString()?.trim()
    if (!t.isNullOrEmpty()) texts += t
    val d = node.contentDescription?.toString()?.trim()
    if (!d.isNullOrEmpty() && d != t) texts += d
    out += NodeSnap(r, texts)

    if (depth >= MAX_NODE_DEPTH) return
    val count = node.childCount
    for (i in 0 until count) {
      if (out.size >= MAX_NODES) return
      val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
      collectSnaps(child, out, depth + 1)
    }
  }

  private fun refreshLabelMap() {
    val now = SystemClock.uptimeMillis()
    if (labelMap.isNotEmpty() && now - labelMapAt < LABEL_CACHE_MS) return

    val pm = packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
    val map = HashMap<String, String>()
    for (ri in resolved) {
      val pkg = ri.activityInfo?.packageName ?: continue
      if (pkg == packageName) continue
      val label = runCatching { ri.loadLabel(pm).toString().trim() }.getOrNull().orEmpty()
      if (label.length < 2) continue
      val key = label.lowercase(Locale.ROOT)
      if (!map.containsKey(key)) map[key] = pkg
    }
    if (map.isNotEmpty()) {
      labelMap = map
      labelMapAt = now
    }
  }

  private fun homePackageName(): String? {
    if (!homeResolved) {
      val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
      homePackage = runCatching {
        packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
          ?.activityInfo?.packageName
      }.getOrNull()
      homeResolved = homePackage != null
    }
    return homePackage
  }

  private fun looksLikeRecentsClass(cls: String): Boolean {
    if (cls.isEmpty()) return false
    val lower = cls.lowercase(Locale.ROOT)
    return RECENTS_CLASS_HINTS.any { lower.contains(it) }
  }

  private fun selectedApps(): Set<String> =
    prefs().getStringSet(KEY_SELECTED_APPS, emptySet())?.toSet().orEmpty()

  private fun readIntensity(): Int =
    prefs().getInt(KEY_INTENSITY, DEFAULT_INTENSITY)

  private fun prefs() =
    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
