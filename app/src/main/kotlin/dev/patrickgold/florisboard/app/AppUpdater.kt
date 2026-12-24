package dev.patrickgold.florisboard.app

// Marko, 24.12.2026 (TU1): "please add feature to TTT in every run to check if there is new version available and auto
// update". From MANTRA_MANIFEST kits/android-updater (24.12.2026: no question asked). What differs from the kit, because
// this app is a KEYBOARD and he may never open its settings:
//   - a run is the keyboard coming up (FlorisImeService.onStartInputView) as well as the settings screen;
//   - everything works from a Context, no activity needed; the network at most once in ten minutes (UpdateRule);
//   - the install waits for 30 quiet seconds AND for a take, a sending, a reading or an open box to be over;
//   - after the update the settings are NOT opened over the app he writes in: a notification (or a toast) says it;
//   - release tags are build-N, versionCode 1000 + N.

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.dictate.DictateController
import dev.patrickgold.florisboard.dictate.MaReSession
import dev.patrickgold.florisboard.dictate.MaReader
import dev.patrickgold.florisboard.dictate.MaStyleBox
import dev.patrickgold.florisboard.dictate.audio.VoicedGuard
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

object AppUpdater {
    private const val REPO = "markoboskoauroville/TTT"   // the app's PUBLIC repo with APK releases
    private const val PKG = "com.mantraproductions.tttlight"   // the released app; a .debug or .test copy never updates
    private const val ACTION = "$PKG.UPDATE_STATUS"
    private const val APP = "TTT"
    private const val TAG = "AppUpdater"
    private const val METERED_MAX = 20 * 1000 * 1000L   // a bigger APK waits for Wi-Fi, or for a touch on the number
    private const val NOTE_ID = 4801

    private val ui = Handler(Looper.getMainLooper())
    private val now get() = SystemClock.elapsedRealtime()
    private val installed = BuildConfig.VERSION_CODE.toLong()

    private val _news = MutableStateFlow("")
    /** What is going on, for the version line at the top of the settings; empty = nothing. */
    val news: StateFlow<String> = _news.asStateFlow()

    @Volatile private var busy = false
    @Volatile private var hurry = false                 // he touched the number while an install was waiting
    @Volatile private var lastCheck: Long? = null
    @Volatile private var lastTouch = 0L
    @Volatile private var onScreen = false              // the keyboard or the settings can be seen
    @Volatile private var pending: Pair<Long, File>? = null   // waiting for "Allow from this source"
    @Volatile private var confirm: Intent? = null       // Android wants its own confirm, and nothing of ours was on screen
    private val clear = Runnable { _news.value = "" }

    private fun prefs(c: Context) = c.getSharedPreferences("updater", Context.MODE_PRIVATE)

    // ---- the runs ----

    /** FlorisImeService.onStartInputView: returns at once, the work is on its own thread. */
    fun keyboardShown(c: Context) = run(c.applicationContext)

    /** FlorisImeService.onWindowHidden. */
    fun keyboardHidden() { onScreen = false }

    /** FlorisAppActivity.onCreate. */
    fun checkAtStart(a: Activity) {
        val p = prefs(a)
        val last = p.getLong("lastRun", 0L)
        p.edit().putLong("lastRun", installed).apply()
        if (last in 1 until installed) say("updated from ${UpdateRule.shown(last)}", 10_000)
    }

    /** FlorisAppActivity.onResume (also right after onCreate). */
    fun resume(a: Activity) = run(a.applicationContext)

    /** Every touch on the keyboard or the settings. */
    fun touched() { lastTouch = now }

    private fun run(c: Context) {
        onScreen = true
        touched()                                       // he has just come: his fingers are about to work
        confirm?.let { confirm = null; open(c, it); return }
        val p = pending
        if (p != null && c.packageManager.canRequestPackageInstalls()) {   // back from "Allow from this source"
            pending = null
            work { install(c, p.first, p.second, byTouch = true) }
            return
        }
        if (UpdateRule.due(lastCheck, now)) check(c, false)
    }

    // ---- look, download, install ----

    /** byTouch = he touched the number: everything found is shown, nothing waits. */
    fun check(context: Context, byTouch: Boolean) {
        val c = context.applicationContext
        if (c.packageName != PKG) return
        if (busy) { if (byTouch) hurry = true; return }
        lastCheck = now
        work(byTouch) { look(c, byTouch) }
    }

    private fun work(byTouch: Boolean = false, what: () -> Unit) {
        if (busy) return
        busy = true
        hurry = byTouch
        thread(name = "updater", priority = Thread.MIN_PRIORITY) {
            try { what() } catch (e: Exception) {
                Log.w(TAG, "failed: $e")
                say(if (byTouch) "update failed, touch to try again" else "", 10_000)
            } finally { busy = false }
        }
    }

    private fun look(c: Context, byTouch: Boolean) {
        if (byTouch) say("checking…")
        // ?t= : GitHub's cache gives the first reader after a release the OLD answer; its own address gets past it
        val h = URL("https://api.github.com/repos/$REPO/releases/latest?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
        h.connectTimeout = 8000; h.readTimeout = 8000
        h.setRequestProperty("Accept", "application/vnd.github+json")
        if (h.responseCode != 200) throw Exception("release info ${h.responseCode}")
        val j = JSONObject(h.inputStream.bufferedReader().use { it.readText() })
        val tag = j.optString("tag_name")
        val dir = File(c.cacheDir, "update").apply { mkdirs() }
        val v = UpdateRule.newer(tag, installed)
        // only the build about to be installed is kept (58 MB each)
        dir.listFiles()?.forEach { if (v == null || it.name != "v$v.apk") it.delete() }
        if (v == null) {
            Log.i(TAG, "build ${UpdateRule.shown(installed)} is the newest (Latest is $tag)")
            if (byTouch) say("up to date", 6000)
            return
        }
        val p = prefs(c)
        if (!byTouch && !UpdateRule.mayTry(v, p.getLong("triedBuild", 0), p.getLong("triedAt", 0), System.currentTimeMillis())) {
            Log.i(TAG, "$tag was not let in a short while ago, later again"); return
        }
        val assets = j.getJSONArray("assets")
        val o = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") }
            ?: throw Exception("$tag has no APK")
        val size = o.getLong("size")
        val apk = File(dir, "v$v.apk")
        if (!apk.exists() || apk.length() != size) {
            if (!byTouch && size > METERED_MAX && metered(c)) {
                say("→ ${UpdateRule.shown(v)} · waits for Wi-Fi (%.0f MB), touch to fetch now".format(size / 1e6)); return
            }
            download(v, o.getString("browser_download_url"), apk, size)
        }
        install(c, v, apk, byTouch)
    }

    private fun metered(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val nc = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun download(v: Long, url: String, to: File, size: Long) {
        val part = File(to.path + ".part")
        val h = URL(url).openConnection() as HttpURLConnection
        h.connectTimeout = 10_000; h.readTimeout = 30_000
        var done = 0L; var shown = -1L
        h.inputStream.use { i -> part.outputStream().use { o ->
            val b = ByteArray(64 * 1024)
            while (true) {
                val n = i.read(b); if (n < 0) break
                o.write(b, 0, n); done += n
                val tenth = done * 10 / size
                if (tenth != shown) { shown = tenth; say("→ ${UpdateRule.shown(v)} · ${tenth * 10} %") }
            }
        } }
        if (part.length() != size || !part.renameTo(to)) { part.delete(); throw Exception("download incomplete") }
    }

    /** Something of his would be lost or cut off if the app were replaced now. */
    private fun working(): Boolean {
        val s = DictateController.state.value
        val dictation = s !is DictateController.UiState.Idle && s !is DictateController.UiState.Promo &&
            !(s is DictateController.UiState.Error && s.neutral)
        return dictation || VoicedGuard.inTake || MaReader.state != MaReader.State.IDLE ||
            MaStyleBox.visible || MaReSession.visible || MaReSession.thinking
    }

    private fun install(c: Context, v: Long, apk: File, byTouch: Boolean) {
        if (byTouch) hurry = true
        var told = false
        while (working() || (!hurry && !UpdateRule.quiet(lastTouch, now, working = false))) {   // a touch skips the pause, never a take
            if (!told) { told = true; say("→ ${UpdateRule.shown(v)} · ready, installs when you pause") }
            Thread.sleep(1000)
        }
        prefs(c).edit().putLong("triedBuild", v).putLong("triedAt", System.currentTimeMillis()).putLong("from", installed).commit()
        if (!c.packageManager.canRequestPackageInstalls()) {   // Android's own switch, once in the life of the app
            pending = v to apk
            say("switch on \"Allow from this source\"")
            val page = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))
            if (onScreen) open(c, page) else confirm = page
            return
        }
        say("→ ${UpdateRule.shown(v)} · installing")
        val pi = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("app.apk", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            ContextCompat.registerReceiver(c, object : BroadcastReceiver() {
                override fun onReceive(x: Context, i: Intent) {
                    val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
                    Log.i(TAG, "install status $st ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {   // Android wants its own confirm after all
                        @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                        // Android lets us open it only while something of ours is on screen; else at the next run
                        if (onScreen) open(x, ask) else confirm = ask
                        return
                    }
                    runCatching { x.unregisterReceiver(this) }
                    if (st != PackageInstaller.STATUS_SUCCESS) say("not installed, touch to try again", 10_000)
                }
            }, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
            s.commit(PendingIntent.getBroadcast(c, id, Intent(ACTION).setPackage(c.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
        }
    }

    private fun open(c: Context, i: Intent) {
        Log.i(TAG, "opening ${i.action}")
        runCatching { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Log.w(TAG, "not opened: $it") }
    }

    /** forMs > 0: afterwards the number alone again. */
    private fun say(what: String, forMs: Long = 0) {
        ui.removeCallbacks(clear)
        _news.value = what
        if (forMs > 0) ui.postDelayed(clear, forMs)
        if (what.isNotEmpty()) Log.i(TAG, "build ${UpdateRule.shown(installed)} $what")
    }

    /** "Updated to build N", from [UpdatedReceiver]. */
    fun sayUpdated(c: Context) {
        val from = prefs(c).getLong("from", 0L)
        if (from !in 1 until installed) return          // installed by hand: he knows
        prefs(c).edit().remove("from").apply()
        val text = "$APP updated to build ${UpdateRule.shown(installed)}"
        Log.i(TAG, "$text from ${UpdateRule.shown(from)}")
        val nm = c.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) { Toast.makeText(c, text, Toast.LENGTH_LONG).show(); return }
        nm.createNotificationChannel(NotificationChannel("update", "Updates", NotificationManager.IMPORTANCE_LOW))
        nm.notify(NOTE_ID, Notification.Builder(c, "update").setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(text).setContentText("From build ${UpdateRule.shown(from)}. Everything you set is still here.")
            .setAutoCancel(true).build())
    }
}

/** Manifest: MY_PACKAGE_REPLACED, android:exported="false". */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) AppUpdater.sayUpdated(c) }
}
