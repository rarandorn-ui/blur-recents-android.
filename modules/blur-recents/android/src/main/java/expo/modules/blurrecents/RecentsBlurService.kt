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
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.ImageView
import java.util.Locale
import kotlin.math.abs

// Jeda singkat agar layar Recents dan kartunya sudah tergambar sebelum dicek
private const val SETTLE_DELAY_MS = 150L

// Kalau layar Recents baru terbuka tapi kartunya belum terbaca, coba lagi beberapa kali
private val FOLLOW_UP_DELAYS_MS = longArrayOf(250L, 500L, 900L)

// Saat Recents tidak tampil, event perubahan isi layar (mis. dari Home) ditahan dulu
private const val IDLE_CONTENT_MIN_INTERVAL_MS = 1000L

// Selama Recents tampil, cek ulang berkala supaya kartu yang bergeser / baru muncul tetap terblur
private const val WATCHDOG_INTERVAL_MS = 400L
private const val WATCHDOG_MAX_TICKS = 25

// Jeda sebelum mencoba screenshot lagi kalau percobaan pertama gagal
private const val SCREENSHOT_RETRY_DELAY_MS = 250L
private const val MAX_SCREENSHOT_ATTEMPTS = 2

// Radius sudut kartu di Recents, dalam dp
private const val CARD_CORNER_DP = 16f

// Batas kartu yang dicari dalam satu layar Recents
private const val MAX_OVERLAYS = 8

// Batas penelusuran pohon aksesibilitas
private const val MAX_NODES = 5000
private const val MAX_NODE_DEPTH = 80

// Batas ukuran kartu Recents (proporsi layar). Longgar: beberapa launcher memakai
// kartu lebih kecil atau lebih pipih dari biasanya.
private const val MIN_CARD_WIDTH_RATIO = 0.28f
private const val MIN_CARD_HEIGHT_RATIO = 0.28f
private const val MAX_CARD_WIDTH_RATIO = 0.85f
private const val MAX_CARD_HEIGHT_RATIO = 0.90f
private const val MIN_CARD_ASPECT = 0.3f // tinggi / lebar minimum
private const val MAX_CARD_ASPECT = 3.0f // tinggi / lebar maksimum

// Posisi kartu dianggap sama kalau selisihnya tidak lebih dari ini (px)
private const val RECT_TOLERANCE_PX = 4

// Label app di-cache sebentar supaya tidak query PackageManager tiap event
private const val LABEL_CACHE_MS = 60_000L

// Nama kelas jendela Recents berbeda di tiap HP. Ini hanya petunjuk tambahan;
// penentuan utama tetap dari isi jendela (kartu app yang tampil).
private val RECENTS_CLASS_HINTS = listOf(
  "recents", "overview", "quickstep", "taskview",
  "taskswitcher", "appswitcher", "multitask", "recentapps", "smoothswitch"
)

private data class TaskCard(val rect: Rect, val packages: List<String>, val label: String)

private class NodeSnap(val rect: Rect, val texts: List<String>, val cls: String, val depth: Int)

class RecentsBlurService : AccessibilityService() {
  private val handler = Handler(Looper.getMainLooper())
  private var lastNoisyEventLogAt = 0L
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

  // label huruf kecil -> daftar package (satu label bisa dipakai beberapa package,
  // mis. dua entri "Free Fire" terpisah)
  private var labelToPackages: Map<String, List<String>> = emptyMap()
  private var labelMapAt = 0L

  private var followUpIndex = 0
  private var watchdogTicks = 0
  private var lastEvaluateAt = 0L
  private var recentsActive = false
  private var lastEvalSignature = ""
  private var lastCardsLog = ""

  private val evaluateRunnable = Runnable { evaluate() }

  override fun onServiceConnected() {
    super.onServiceConnected()
    DiagLog.init(applicationContext)
    DiagLog.i("layanan tersambung (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent) {
    val pkg = event.packageName?.toString().orEmpty()
    val cls = event.className?.toString().orEmpty()

    when (event.eventType) {
      AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
        logEventThrottled("WINDOWS_CHANGED", pkg, cls)
        scheduleEvaluate(SETTLE_DELAY_MS)
      }

      AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
        if (pkg == packageName) {
          // Kembali ke aplikasi ini: Recents sudah ditinggalkan, jangan tinggalkan overlay
          clearOverlays()
          return
        }
        followUpIndex = 0
        watchdogTicks = 0
        DiagLog.d("event WINDOW_STATE_CHANGED pkg=$pkg cls=$cls")
        // Jangan mengandalkan daftar package/kelas: sebagian HP (mis. Vivo) mengirim
        // event jendela lain saat Recents terbuka. Selalu evaluasi ulang; isi pohon
        // jendela yang menentukan apakah Recents sedang tampil atau tidak.
        scheduleEvaluate(SETTLE_DELAY_MS)
      }

      AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
        if (pkg == packageName) return
        if (!shouldTrackContentChanges(pkg, cls)) return
        logEventThrottled("WINDOW_CONTENT_CHANGED", pkg, cls)
        // Saat Recents tidak tampil, jangan menelusuri pohon tiap event: cukup sesekali
        val idle = overlayViews.isEmpty() && pendingTargets == null && !recentsActive
        val since = SystemClock.uptimeMillis() - lastEvaluateAt
        val delay = if (idle) maxOf(SETTLE_DELAY_MS, IDLE_CONTENT_MIN_INTERVAL_MS - since) else SETTLE_DELAY_MS
        scheduleEvaluate(delay)
      }
    }
  }

  private fun shouldTrackContentChanges(pkg: String, cls: String): Boolean {
    if (overlayViews.isNotEmpty() || pendingTargets != null) return true
    if (pkg.isNotEmpty() && pkg == homePackageName()) return true
    if (pkg.isNotEmpty() && pkg == lastRecentsPackage) return true
    if (pkg == "com.android.systemui") return true
    return looksLikeRecentsClass(cls)
  }

  // Event yang ramai (mis. saat menggeser kartu) dicatat paling sering 2x per detik
  private fun logEventThrottled(label: String, pkg: String, cls: String) {
    val now = SystemClock.uptimeMillis()
    if (now - lastNoisyEventLogAt < 500L) return
    lastNoisyEventLogAt = now
    DiagLog.d("event $label pkg=$pkg cls=$cls")
  }

  override fun onInterrupt() {
    DiagLog.i("layanan diinterupsi")
    clearOverlays()
  }

  override fun onUnbind(intent: Intent?): Boolean {
    DiagLog.i("layanan dilepas")
    handler.removeCallbacksAndMessages(null)
    clearOverlays()
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    handler.removeCallbacksAndMessages(null)
    clearOverlays()
    super.onDestroy()
  }

  private fun scheduleEvaluate(delayMs: Long) {
    handler.removeCallbacks(evaluateRunnable)
    handler.postDelayed(evaluateRunnable, delayMs)
  }

  private fun evaluate() {
    lastEvaluateAt = SystemClock.uptimeMillis()
    val selected = selectedApps()
    if (!readEnabled()) {
      // "Aktifkan blur" dimatikan: jangan pernah menampilkan blur
      logSummary("evaluate: blur nonaktif")
      clearOverlays()
      return
    }
    if (selected.isEmpty()) {
      logSummary("evaluate: belum ada app yang dipilih")
      clearOverlays()
      return
    }
    if (readIntensity().coerceIn(0, 100) <= 0) {
      logSummary("evaluate: intensitas 0, blur tidak dipasang")
      clearOverlays()
      return
    }

    refreshLabelMap()
    if (labelToPackages.isEmpty()) {
      logSummary("evaluate: daftar label app kosong")
      clearOverlays()
      return
    }

    val dm = resources.displayMetrics
    val sw = dm.widthPixels
    val sh = dm.heightPixels
    val selectedLabels = labelToPackages
      .filterValues { pkgs -> pkgs.any { it in selected } }
      .keys

    val roots = candidateRoots()
    val parts = ArrayList<String>()
    var foundCards: List<TaskCard> = emptyList()
    var recentsHint = false

    for ((tag, root) in roots) {
      val pkg = root.packageName?.toString().orEmpty()
      if (pkg == packageName) {
        parts += "[$tag pkg=$pkg (app sendiri, dilewati)]"
        continue
      }
      val snaps = ArrayList<NodeSnap>()
      val hint = collectSnaps(root, snaps, 0)
      val cardDiag = ArrayList<String>()
      val cards = findTaskCardsByAnchors(snaps, sw, sh, selectedLabels, cardDiag)
      val hitNodes = snaps.filter { s ->
        isOnScreen(s.rect, sw, sh) && s.texts.any { t -> selectedLabels.any { lbl -> textMatchesLabel(t, lbl) } }
      }
      var info = "[$tag pkg=$pkg nodes=${snaps.size} hint=${hint || pkg == homePackageName() || pkg == lastRecentsPackage} cards=${cards.size}"
      if (hitNodes.isNotEmpty()) {
        info += " labels=" + hitNodes.take(6).joinToString {
          "'${it.texts.firstOrNull().orEmpty()}'@${it.rect.toShortString()}"
        }
      }
      if (cardDiag.isNotEmpty()) {
        // Jangkar yang ketemu + kotak kartu yang dipilih (termasuk daftar ancestor)
        info += " anc=" + cardDiag.take(4).joinToString(" | ")
      } else if (cards.isEmpty() && hint) {
        // Contoh struktur pohon untuk diagnosis kalau kartu tidak terbaca
        info += " tree=" + snaps.filter { it.depth <= 2 && it.rect.width() * it.rect.height() > sw * sh / 100 }
          .take(8)
          .joinToString { "${it.cls.substringAfterLast('.')}@${it.rect.toShortString()}" }
      }
      info += "]"
      parts += info

      recentsHint = recentsHint || hint || pkg == homePackageName() || pkg == lastRecentsPackage
      if (cards.isNotEmpty()) {
        foundCards = cards
        lastRecentsPackage = pkg
        break
      }
    }

    recentsActive = foundCards.isNotEmpty()
    val targets = foundCards.filter { card -> card.packages.any { it in selected } }
    logSummary(
      "evaluate: enabled=true selected=${selected.size} kartu=${foundCards.size} target=${targets.size} " +
        parts.joinToString(" ")
    )

    if (roots.isEmpty()) {
      clearOverlays()
      followUpIndex = 0
      return
    }

    if (foundCards.isEmpty()) {
      watchdogTicks = 0
      clearOverlays()
      maybeFollowUp(recentsHint)
      return
    }

    followUpIndex = 0
    val cardsLog = "Recents (${lastRecentsPackage}): ${foundCards.size} kartu terbaca, ${targets.size} dipilih: " +
      foundCards.joinToString { "${it.label}@${it.rect.toShortString()}" }
    if (cardsLog != lastCardsLog) {
      lastCardsLog = cardsLog
      DiagLog.i(cardsLog)
    }

    if (targets.isEmpty()) {
      clearOverlays()
      scheduleWatchdog()
      return
    }

    val alreadyShown = sameTargets(overlaysShownFor, targets)
    val alreadyPending = pendingTargets?.let { sameTargets(it, targets) } == true
    if (alreadyShown || alreadyPending) {
      scheduleWatchdog()
      return
    }
    capture(targets)
    scheduleWatchdog()
  }

  private fun maybeFollowUp(recentsHint: Boolean) {
    if (!recentsHint) {
      followUpIndex = 0
      return
    }
    if (followUpIndex < FOLLOW_UP_DELAYS_MS.size) {
      val delay = FOLLOW_UP_DELAYS_MS[followUpIndex]
      followUpIndex++
      DiagLog.d("kartu belum terbaca, coba lagi dalam ${delay}ms")
      scheduleEvaluate(delay)
    } else {
      followUpIndex = 0
    }
  }

  private fun scheduleWatchdog() {
    if (watchdogTicks >= WATCHDOG_MAX_TICKS) return
    watchdogTicks++
    scheduleEvaluate(WATCHDOG_INTERVAL_MS)
  }

  private fun sameTargets(a: List<TaskCard>, b: List<TaskCard>): Boolean {
    if (a.size != b.size) return false
    for (i in a.indices) {
      val x = a[i]
      val y = b[i]
      if (x.label != y.label || x.packages != y.packages) return false
      if (abs(x.rect.left - y.rect.left) > RECT_TOLERANCE_PX) return false
      if (abs(x.rect.top - y.rect.top) > RECT_TOLERANCE_PX) return false
      if (abs(x.rect.right - y.rect.right) > RECT_TOLERANCE_PX) return false
      if (abs(x.rect.bottom - y.rect.bottom) > RECT_TOLERANCE_PX) return false
    }
    return true
  }

  private fun logSummary(sig: String) {
    if (sig == lastEvalSignature) return
    lastEvalSignature = sig
    DiagLog.i(sig)
  }

  // Pohon jendela aktif, plus jendela aplikasi lain (kalau tersedia) sebagai cadangan
  private fun candidateRoots(): List<Pair<String, AccessibilityNodeInfo>> {
    val out = ArrayList<Pair<String, AccessibilityNodeInfo>>()
    val active = runCatching { rootInActiveWindow }.getOrNull()
    if (active != null) out += "aktif" to active

    val wins = runCatching { windows }.getOrNull().orEmpty()
    var added = 0
    for (w in wins) {
      if (added >= 4) break
      val type = runCatching { w.type }.getOrDefault(AccessibilityWindowInfo.TYPE_APPLICATION)
      if (type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
      val r = runCatching { w.root }.getOrNull() ?: continue
      if (active != null && r == active) continue
      if (out.any { it.second == r }) continue
      out += "jendela(typen=$type)" to r
      added++
    }
    return out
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
    DiagLog.d("capture: percobaan $attempt, ${targets.size} kartu, intensitas=$intensity")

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
          DiagLog.d("screenshot ok ${bitmap.width}x${bitmap.height}")
          showBlurOverlays(targets, bitmap, intensity)
        }
      }

      override fun onFailure(errorCode: Int) {
        DiagLog.w("Screenshot gagal (kode $errorCode), percobaan $attempt")
        if (token != captureToken) return
        retryOrDim(targets, attempt, token, "kode $errorCode")
      }
    }

    runCatching {
      takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, callback)
    }.onFailure {
      DiagLog.w("takeScreenshot error: ${it.message}")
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
    DiagLog.w("Screenshot tetap gagal ($reason); pakai lapisan gelap di kartu terpilih")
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
      }.getOrNull()
      if (crop == null) {
        DiagLog.w(
          "potong kartu gagal: ${card.label}@${card.rect.toShortString()} " +
            "crop=${cropRect.toShortString()} screenshot=${bitmap.width}x${bitmap.height}"
        )
        continue
      }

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
    DiagLog.i(
      "blur: ${shown.size}/${targets.size} overlay terpasang, radius=${radius.toInt()}px " +
        shown.joinToString { "${it.label}@${it.rect.toShortString()}" }
    )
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
    DiagLog.i("lapisan gelap: ${shown.size}/${targets.size} overlay terpasang")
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
      DiagLog.w("Gagal memasang overlay: ${it.javaClass.simpleName}: ${it.message}")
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

  // Kartu dicari dari jangkar: node berteks yang cocok dengan nama app yang dipilih
  // (mis. judul "ADM" di atas kartu). Teks lain seperti "terjemahan layar" tidak
  // pernah dianggap sebagai kartu.
  private fun findTaskCardsByAnchors(
    snaps: List<NodeSnap>,
    sw: Int,
    sh: Int,
    selectedLabels: Set<String>,
    diag: MutableList<String>
  ): List<TaskCard> {
    val candidates = ArrayList<Triple<Int, Int, TaskCard>>() // (dekat atas layar, keyakinan, kartu)
    for (anchor in snaps) {
      if (anchor.texts.isEmpty()) continue
      if (!isOnScreen(anchor.rect, sw, sh)) continue
      // Label terpilih yang cocok dengan teks jangkar (cocok persis dulu, lalu awalan terpanjang)
      val matchedLabel = selectedLabels
        .filter { lbl -> anchor.texts.any { t -> textMatchesLabel(t, lbl) } }
        .sortedWith(
          compareByDescending<String> { lbl ->
            anchor.texts.any { t -> t.trim().lowercase(Locale.ROOT) == lbl }
          }.thenByDescending { it.length }
        )
        .firstOrNull() ?: continue
      val pkgs = labelToPackages[matchedLabel] ?: continue
      val upList = ancestorsOf(anchor, snaps).joinToString(",") {
        "${it.cls.substringAfterLast('.')}@${it.rect.toShortString()}"
      }
      val pick = cardRectForAnchor(anchor, snaps, sw, sh)
      if (pick == null) {
        diag += "'${anchor.texts.first()}'@${anchor.rect.toShortString()}->tidak ada kotak up=$upList"
        continue
      }
      val rect = pick.first
      val conf = pick.second
      val how = pick.third
      diag += "'${anchor.texts.first()}'@${anchor.rect.toShortString()}->$how@${rect.toShortString()} up=$upList"
      val nearTop = if (anchor.rect.centerY() < sh * 0.25f) 1 else 0
      candidates += Triple(nearTop, conf, TaskCard(rect, pkgs, matchedLabel))
    }

    // Jangkar di bagian atas layar didahulukan; lalu keyakinan kotak lebih tinggi menang.
    // Kartu yang tumpang tindih hanya diambil sekali.
    val result = ArrayList<TaskCard>()
    val ordered = candidates.sortedWith(
      compareByDescending<Triple<Int, Int, TaskCard>> { it.first }.thenByDescending { it.second }
    )
    for ((_, _, card) in ordered) {
      if (result.size >= MAX_OVERLAYS) continue
      if (result.any { overlapFraction(it.rect, card.rect) >= 0.5f }) continue
      result += card
    }
    return result
  }

  // Kotak kartu untuk sebuah jangkar, berurutan dari yang paling pasti:
  // 1) ancestor yang ukurannya seperti kartu, 2) wadah besar yang memuat jangkar,
  // 3) perkiraan geometri dari posisi judul di bagian atas layar.
  private fun cardRectForAnchor(anchor: NodeSnap, snaps: List<NodeSnap>, sw: Int, sh: Int): Triple<Rect, Int, String>? {
    val anchorArea = anchor.rect.width().toLong() * anchor.rect.height()
    val ancestors = snaps.filter { s ->
      s.depth < anchor.depth &&
        s.rect.width() > 0 && s.rect.height() > 0 &&
        s.rect.width().toLong() * s.rect.height() >= anchorArea &&
        s.rect.contains(anchor.rect.centerX(), anchor.rect.centerY()) &&
        isOnScreen(s.rect, sw, sh)
    }
    // 1. Ancestor seukuran kartu Recents: ambil yang paling kecil (terdekat)
    val cardAnc = ancestors
      .filter { isTaskCardBounds(it.rect, sw, sh) }
      .minByOrNull { it.rect.width().toLong() * it.rect.height() }
    if (cardAnc != null) return Triple(Rect(cardAnc.rect), 3, "ancestor")

    // 2. Wadah besar yang memuat jangkar (batas sedikit dilonggarkan, bukan seluruh layar)
    val holder = ancestors
      .filter { isCardContainer(it.rect, sw, sh) }
      .minByOrNull { it.rect.width().toLong() * it.rect.height() }
    if (holder != null) return Triple(Rect(holder.rect), 2, "wadah")

    // 3. Perkiraan geometri: hanya untuk judul kartu di bagian atas layar.
    //    Ukuran mengikuti kartu Recents Redmi/Vivo 720x1600: kiri 16,5%, kanan 83,5%,
    //    atas = bawah judul + 1,7% layar, tinggi 67% layar.
    val cy = anchor.rect.centerY()
    if (cy in 0 until (sh * 0.25f).toInt() && anchor.rect.width() < sw * 0.5f) {
      val top = anchor.rect.bottom + (sh * 0.017f).toInt()
      val bottom = minOf((sh * 0.95f).toInt(), top + (sh * 0.67f).toInt())
      val r = Rect((sw * 0.165f).toInt(), top, (sw * 0.835f).toInt(), bottom)
      if (isTaskCardBounds(r, sw, sh)) return Triple(r, 1, "perkiraan")
    }
    return null
  }

  // Daftar ancestor terdekat sebuah node (yang memuat titik tengahnya), untuk log diagnosa
  private fun ancestorsOf(anchor: NodeSnap, snaps: List<NodeSnap>): List<NodeSnap> =
    snaps.filter { s ->
      s.depth < anchor.depth && s.rect.width() > 0 && s.rect.height() > 0 &&
        s.rect.contains(anchor.rect.centerX(), anchor.rect.centerY())
    }.sortedBy { it.rect.width().toLong() * it.rect.height() }.take(4)

  private fun overlapFraction(a: Rect, b: Rect): Float {
    val inter = Rect(a)
    if (!inter.intersect(b)) return 0f
    val area = minOf(a.width().toLong() * a.height(), b.width().toLong() * b.height())
    if (area <= 0) return 0f
    return inter.width().toLong() * inter.height() / area.toFloat()
  }

  // Node yang benar-benar ada di layar: kotak valid dan sebagian besar tidak terpotong
  private fun isOnScreen(r: Rect, sw: Int, sh: Int): Boolean {
    if (r.width() <= 0 || r.height() <= 0) return false
    if (r.centerX() !in 0..sw || r.centerY() !in 0..sh) return false
    val inter = Rect(r)
    if (!inter.intersect(0, 0, sw, sh)) return false
    val area = r.width().toLong() * r.height()
    return inter.width().toLong() * inter.height() >= area / 2
  }

  private fun isTaskCardBounds(r: Rect, sw: Int, sh: Int): Boolean {
    val w = r.width()
    val h = r.height()
    if (w <= 0 || h <= 0) return false
    if (w < sw * MIN_CARD_WIDTH_RATIO || h < sh * MIN_CARD_HEIGHT_RATIO) return false
    if (w > sw * MAX_CARD_WIDTH_RATIO || h > sh * MAX_CARD_HEIGHT_RATIO) return false
    val aspect = h.toFloat() / w
    if (aspect < MIN_CARD_ASPECT || aspect > MAX_CARD_ASPECT) return false
    if (r.right <= 0 || r.bottom <= 0 || r.left >= sw || r.top >= sh) return false
    return true
  }

  // Wadah besar yang masih masuk akal sebagai kotak kartu (bukan latar/root satu layar)
  private fun isCardContainer(r: Rect, sw: Int, sh: Int): Boolean {
    val w = r.width()
    val h = r.height()
    if (w < sw * MIN_CARD_WIDTH_RATIO || h < sh * MIN_CARD_HEIGHT_RATIO) return false
    if (w > sw * 0.95f || h > sh * 0.92f) return false
    val aspect = h.toFloat() / w
    if (aspect < MIN_CARD_ASPECT || aspect > MAX_CARD_ASPECT) return false
    if (w.toLong() * h >= sw.toLong() * sh * 0.85) return false
    return true
  }

  private fun textMatchesLabel(raw: String, label: String): Boolean {
    val text = raw.trim().lowercase(Locale.ROOT)
    if (text == label) return true
    if (!text.startsWith(label)) return false
    val next = text[label.length]
    return !next.isLetterOrDigit()
  }

  // Mengembalikan true kalau pohon ini terlihat seperti jendela Recents/launcher
  private fun collectSnaps(
    node: AccessibilityNodeInfo,
    out: MutableList<NodeSnap>,
    depth: Int
  ): Boolean {
    if (out.size >= MAX_NODES) return false
    var sawHint = false
    val r = Rect()
    node.getBoundsInScreen(r)
    val cls = node.className?.toString().orEmpty()
    val texts = ArrayList<String>(2)
    val t = node.text?.toString()?.trim()
    if (!t.isNullOrEmpty()) texts += t
    val d = node.contentDescription?.toString()?.trim()
    if (!d.isNullOrEmpty() && d != t) texts += d
    out += NodeSnap(r, texts, cls, depth)
    if (looksLikeRecentsClass(cls)) sawHint = true

    if (depth >= MAX_NODE_DEPTH) return sawHint
    val count = node.childCount
    for (i in 0 until count) {
      if (out.size >= MAX_NODES) break
      val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
      if (collectSnaps(child, out, depth + 1)) sawHint = true
    }
    return sawHint
  }

  private fun refreshLabelMap() {
    val now = SystemClock.uptimeMillis()
    if (labelToPackages.isNotEmpty() && now - labelMapAt < LABEL_CACHE_MS) return

    val pm = packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolved = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
    val map = HashMap<String, MutableList<String>>()
    for (ri in resolved) {
      val pkg = ri.activityInfo?.packageName ?: continue
      if (pkg == packageName) continue
      val label = runCatching { ri.loadLabel(pm).toString().trim() }.getOrNull().orEmpty()
      if (label.length < 2) continue
      val key = label.lowercase(Locale.ROOT)
      val list = map[key] ?: ArrayList<String>().also { map[key] = it }
      if (!list.contains(pkg)) list += pkg
    }
    if (map.isNotEmpty()) {
      labelToPackages = map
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

  private fun readEnabled(): Boolean =
    prefs().getBoolean(KEY_ENABLED, false)

  private fun readIntensity(): Int =
    prefs().getInt(KEY_INTENSITY, DEFAULT_INTENSITY)

  private fun prefs() =
    getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
