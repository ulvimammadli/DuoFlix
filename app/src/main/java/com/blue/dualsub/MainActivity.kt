package com.blue.dualsub

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * Home shell: navigation rail + swappable content screens.
 * Storage access, library scanning and playback launching live in Media.kt / PlayLauncher.kt.
 */
class MainActivity : Activity() {

    lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var rail: Rail
    private lateinit var content: FrameLayout
    private lateinit var screens: List<Screen>
    private var current = -1
    private var switchRunnable: Runnable? = null
    private var rootsKey = ""
    private var resumed = false

    private val poll = object : Runnable {
        override fun run() {
            if (resumed) rescan(false)
            handler.postDelayed(this, 4000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        root.clipChildren = false

        content = FrameLayout(this)
        content.clipChildren = false
        root.addView(content, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH).apply { leftMargin = dp(88) })

        screens = listOf(
            HomeScreen(this),
            VideosScreen(this),
            FoldersScreen(this),
            UsbScreen(this),
            RecentScreen(this),
            SettingsScreen(this)
        )

        rail = Rail(
            this,
            listOf(
                R.drawable.ic_home to "Home",
                R.drawable.ic_video to "Videos",
                R.drawable.ic_folder to "Folders",
                R.drawable.ic_usb to "USB Drives",
                R.drawable.ic_history to "Recently Played",
                R.drawable.ic_tune to "Settings"
            ),
            onFocused = { onRailFocus(it) },
            onClick = { go(it) }
        )
        root.addView(rail, FrameLayout.LayoutParams(dp(88), Ui.MATCH))
        setContentView(root)

        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { oldFocus, newFocus ->
            rail.setExpanded(newFocus != null && inRail(newFocus))
            if (current >= 0) screens[current].onFocusMoved(oldFocus, newFocus)
        }

        var start = savedInstanceState?.getInt("section") ?: 0
        val restoring = AppState.restoreSection >= 0
        if (restoring) {
            start = AppState.restoreSection
            AppState.restoreSection = -1
        }
        start = start.coerceIn(0, screens.size - 1)
        select(start)
        if (savedInstanceState != null || restoring) content.post { focusContent() }
        if (!hasStoragePermission()) requestStorage()
        handler.postDelayed(poll, 1500)
    }

    // ---------- storage ----------

    private fun runtimeGranted(): Boolean =
        if (Build.VERSION.SDK_INT >= 33) checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun allFilesGranted(): Boolean =
        BuildConfig.ALL_FILES && Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    /** True once the app can read videos (and, normally, subtitles) from storage. */
    fun hasStoragePermission(): Boolean = allFilesGranted() || runtimeGranted()

    /** True when nothing limits file access (All files access, or the compatible build). */
    fun hasFullAccess(): Boolean = allFilesGranted() || (!BuildConfig.ALL_FILES && runtimeGranted())

    /**
     * Asks for access. First the normal system permission dialog (photos, media and files). If that was already
     * answered, it opens the TV's settings so "All files access" can be switched on.
     */
    fun requestStorage() {
        val runtimePerms = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        if (!runtimeGranted() && (!prefs.askedRuntime() || !BuildConfig.ALL_FILES)) {
            prefs.setAskedRuntime(true)
            requestPermissions(runtimePerms, 1)
            return
        }
        if (BuildConfig.ALL_FILES && Build.VERSION.SDK_INT >= 30) openAllFilesSettings()
    }

    /** Tries every way a TV might offer the "All files access" switch, then falls back to instructions. */
    fun openAllFilesSettings() {
        val pkg = Uri.parse("package:$packageName")
        val attempts = listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            Intent("android.intent.action.MANAGE_APP_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
        )
        for ((i, intent) in attempts.withIndex()) {
            try {
                startActivity(intent)
                if (i == 2) {
                    android.widget.Toast.makeText(
                        this, "Open Files and media > Allow management of all files", android.widget.Toast.LENGTH_LONG
                    ).show()
                }
                return
            } catch (e: Exception) {
                // try the next one
            }
        }
        showAccessHelp()
    }

    /** Shown when the TV has no direct "All files access" screen: explains the manual route. */
    private fun showAccessHelp() {
        AlertDialog.Builder(this)
            .setTitle("Full file access")
            .setMessage(
                "Duoflix already reads videos with normal media access. If some videos or subtitle files are missing, " +
                    "turn on full access in the TV settings:\n" +
                    "Settings > Apps > See all apps > Duoflix > Permissions > Files and media > Allow management of all files.\n\n" +
                    "If that option is not there, install the compatible build (Duoflix-compat.apk), " +
                    "or grant it once from a computer:\n" +
                    "adb shell appops set $packageName MANAGE_EXTERNAL_STORAGE allow"
            )
            .setPositiveButton("Open app settings") { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    android.widget.Toast.makeText(this, "Open Settings > Apps > Duoflix > Permissions", android.widget.Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        rescan(true)
        screens.getOrNull(current)?.onShow()
    }

    fun rescan(force: Boolean) {
        if (!hasStoragePermission()) return
        val roots = Storage.list(this).filter { it.removable || prefs.scanInternal() }
        val key = roots.joinToString("|") { it.dir.path }
        if (!force && key == rootsKey && Library.loaded) return
        rootsKey = key
        screens.forEach { it.onLibraryChanged() }
        Library.scan(roots.map { it.dir }) { screens.forEach { it.onLibraryChanged() } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("section", current)
    }

    // ---------- lifecycle ----------

    override fun onResume() {
        super.onResume()
        resumed = true
        rescan(false)
        screens.getOrNull(current)?.onResume()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(poll)
    }

    // ---------- navigation ----------

    private fun onRailFocus(i: Int) {
        switchRunnable?.let { handler.removeCallbacks(it) }
        if (i == current) return
        val r = Runnable { if (rail.itemView(i).hasFocus()) select(i) }
        switchRunnable = r
        handler.postDelayed(r, 140)
    }

    private fun select(i: Int) {
        if (i == current) return
        current = i
        rail.setSelected(i)
        val s = screens[i]
        content.removeAllViews()
        content.addView(s.root, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        s.root.animate().cancel()
        s.root.alpha = 0f
        s.root.translationX = dp(36).toFloat()
        s.root.animate().alpha(1f).translationX(0f).setStartDelay(0).setDuration(320).setInterpolator(Ui.EASE).start()
        s.onShow()
    }

    /** Switch section and move focus into it. */
    fun go(i: Int) {
        switchRunnable?.let { handler.removeCallbacks(it) }
        select(i)
        content.post { focusContent() }
    }

    fun openFolder(dir: java.io.File) {
        switchRunnable?.let { handler.removeCallbacks(it) }
        select(2)
        (screens[2] as FoldersScreen).openDir(dir, true)
    }

    fun focusContent(): Boolean {
        val pref = screens[current].preferredFocus()
        if (pref != null && pref.requestFocus()) return true
        val list = ArrayList<View>()
        screens[current].root.addFocusables(list, View.FOCUS_DOWN)
        val v = list.firstOrNull { it.isShown && it.isFocusable }
        return v?.requestFocus() ?: false
    }

    private fun railFocus() {
        rail.itemView(current).requestFocus()
    }

    private fun inRail(v: View): Boolean {
        var p: View? = v
        while (p != null) {
            if (p === rail) return true
            p = p.parent as? View
        }
        return false
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN && !screens[current].isModal()) {
            val f = currentFocus
            if (f != null) {
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && !inRail(f)) {
                    val n = f.focusSearch(View.FOCUS_LEFT)
                    if (n == null || inRail(n)) {
                        railFocus()
                        return true
                    }
                }
                if (e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && inRail(f)) {
                    focusContent()
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(e)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val f = currentFocus
        if (f != null && !inRail(f)) {
            if (screens[current].onBack()) return
            railFocus()
            return
        }
        if (current != 0) {
            switchRunnable?.let { handler.removeCallbacks(it) }
            select(0)
            railFocus()
            return
        }
        super.onBackPressed()
    }
}
