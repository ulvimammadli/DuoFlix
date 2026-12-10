package com.blue.dualsub

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.io.File

class MainActivity : Activity() {

    private class Entry(val label: String, val file: File?, val kind: Int) // 0 = up, 1 = dir, 2 = video

    private val videoExt = setOf("mkv", "mp4", "m4v", "avi", "mov", "webm", "ts", "m2ts", "wmv", "mpg", "mpeg")
    private val subExt = setOf("srt", "vtt")

    private lateinit var list: ListView
    private lateinit var title: TextView
    private lateinit var adapter: ArrayAdapter<String>
    private var current: File? = null
    private var entries: List<Entry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (32 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad * 2, pad, pad * 2, pad)
        }
        title = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.LTGRAY)
            setPadding(0, 0, 0, pad / 2)
        }
        adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, ArrayList<String>()) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.textSize = 22f
                return v
            }
        }
        list = ListView(this).apply {
            adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, pos, _ -> onEntry(entries[pos]) }
        }
        root.addView(title)
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
        list.requestFocus()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (current != null) goUp() else super.onBackPressed()
    }

    private fun roots(): List<Pair<String, File>> {
        val out = ArrayList<Pair<String, File>>()
        val sm = getSystemService(StorageManager::class.java)
        for (v in sm.storageVolumes) {
            val dir: File? = if (Build.VERSION.SDK_INT >= 30) v.directory else null
            if (dir != null && v.state == Environment.MEDIA_MOUNTED) out.add(v.getDescription(this) to dir)
        }
        if (out.isEmpty()) {
            File("/storage").listFiles()?.filter { it.name != "self" && it.canRead() }?.forEach { out.add(it.name to it) }
        }
        return out
    }

    private fun goUp() {
        val cur = current ?: return
        val parent = cur.parentFile
        current = if (parent == null || roots().any { it.second == cur }) null else parent
        refresh()
    }

    private fun refresh() {
        val cur = current
        val es = ArrayList<Entry>()
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            title.text = "Storage permission is needed. Allow it, or enable it in Settings > Apps > DualSub Player."
        } else if (cur == null) {
            title.text = "Select storage (plug in your USB stick)"
            roots().forEach { es.add(Entry("[Storage] ${it.first}", it.second, 1)) }
        } else {
            title.text = cur.absolutePath
            es.add(Entry(".. (up)", null, 0))
            val kids = cur.listFiles()
                ?.filter { !it.name.startsWith(".") }
                ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                ?: emptyList()
            for (f in kids) {
                if (f.isDirectory) es.add(Entry("[DIR] ${f.name}", f, 1))
                else if (f.extension.lowercase() in videoExt) es.add(Entry(f.name, f, 2))
            }
        }
        entries = es
        adapter.clear()
        adapter.addAll(es.map { it.label })
        adapter.notifyDataSetChanged()
    }

    private fun onEntry(e: Entry) {
        when (e.kind) {
            0 -> goUp()
            1 -> { current = e.file; refresh(); list.setSelection(0) }
            2 -> startVideo(e.file!!)
        }
    }

    private fun matches(name: String, words: String) =
        Regex("(^|[^a-z])($words)([^a-z]|$)").containsMatchIn(name.lowercase())

    private fun startVideo(video: File) {
        val dir = video.parentFile
        val all = dir?.listFiles { f -> f.isFile && f.extension.lowercase() in subExt }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        if (all.isEmpty()) {
            launch(video, null, null)
            return
        }
        val base = video.nameWithoutExtension.lowercase()
        val related = all.filter { it.name.lowercase().startsWith(base) }.ifEmpty { all }
        val ordered = related + all.filter { it !in related }
        val pl = related.firstOrNull { matches(it.nameWithoutExtension, "pl|pol|polish|polski") }
        val en = related.firstOrNull { matches(it.nameWithoutExtension, "en|eng|english") }

        if (pl != null && en != null) {
            AlertDialog.Builder(this)
                .setTitle(video.name)
                .setMessage("Subtitle 1: ${pl.name}\nSubtitle 2: ${en.name}")
                .setPositiveButton("Play") { _, _ -> launch(video, pl, en) }
                .setNegativeButton("Choose subtitles") { _, _ -> manual(video, ordered) }
                .show()
        } else {
            manual(video, ordered)
        }
    }

    private fun manual(video: File, subs: List<File>) {
        pick("Subtitle 1 (e.g. Polish)", subs) { s1 ->
            pick("Subtitle 2 (e.g. English)", subs) { s2 -> launch(video, s1, s2) }
        }
    }

    private fun pick(title: String, subs: List<File>, cb: (File?) -> Unit) {
        val names = arrayOf("(none)") + subs.map { it.name }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(names) { _, which -> cb(if (which == 0) null else subs[which - 1]) }
            .show()
    }

    private fun launch(video: File, s1: File?, s2: File?) {
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("video", video.absolutePath)
            putExtra("sub1", s1?.absolutePath)
            putExtra("sub2", s2?.absolutePath)
        })
    }
}
