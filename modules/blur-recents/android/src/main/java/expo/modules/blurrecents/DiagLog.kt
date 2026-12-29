package expo.modules.blurrecents

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Penampung log tag "BlurRecents" supaya bisa dibaca dari layar Diagnostik
 * tanpa perlu PC. 400 baris terakhir disimpan di memori dan ditulis ke file
 * kecil di penyimpanan aplikasi agar tetap ada walau aplikasi ditutup.
 *
 * Isi log hanya status layanan dan hasil deteksi kartu, tidak pernah isi
 * layar aplikasi lain.
 */
object DiagLog {
  const val TAG = "BlurRecents"
  const val MAX_LINES = 400
  private const val FILE_NAME = "blur_recents_log.txt"
  private const val MAX_FILE_BYTES = 48 * 1024

  private val lock = Any()
  private val lines = ArrayDeque<String>()
  private var file: File? = null
  private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

  fun init(context: Context) {
    val app = context.applicationContext
    synchronized(lock) {
      if (file != null) return
      val f = File(app.filesDir, FILE_NAME)
      file = f
      runCatching {
        if (f.exists()) {
          f.readLines(Charsets.UTF_8)
            .filter { it.isNotEmpty() }
            .takeLast(MAX_LINES)
            .forEach { lines.addLast(it) }
        }
      }
    }
  }

  fun d(msg: String) {
    Log.d(TAG, msg)
    append('D', msg)
  }

  fun i(msg: String) {
    Log.i(TAG, msg)
    append('I', msg)
  }

  fun w(msg: String) {
    Log.w(TAG, msg)
    append('W', msg)
  }

  private fun append(level: Char, msg: String) {
    val clean = msg.replace('\n', ' ').trim()
    synchronized(lock) {
      val line = "${timeFormat.format(Date())} $level $clean"
      lines.addLast(line)
      while (lines.size > MAX_LINES) lines.removeFirst()
      val f = file ?: return
      runCatching {
        f.appendText(line + "\n", Charsets.UTF_8)
        if (f.length() > MAX_FILE_BYTES) {
          f.writeText(lines.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        }
      }
    }
  }

  fun read(): String = synchronized(lock) { lines.joinToString("\n") }

  fun clear() {
    synchronized(lock) {
      lines.clear()
      runCatching { file?.writeText("", Charsets.UTF_8) }
    }
  }
}
