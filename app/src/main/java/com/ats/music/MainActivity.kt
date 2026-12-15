package com.ats.music

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private sealed class Row {
        class S(val song: Song) : Row()
        class F(val name: String, val songs: List<Song>) : Row()
    }

    private lateinit var list: RecyclerView
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var btnUp: View
    private lateinit var permBox: View
    private lateinit var search: TextInputEditText
    private lateinit var tabs: MaterialButtonToggleGroup
    private lateinit var mini: View

    private var all: List<Song> = emptyList()
    private var rows: List<Row> = emptyList()
    private var shownSongs: List<Song> = emptyList()
    private var folder: String? = null

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private val permName =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        list = findViewById(R.id.list)
        title = findViewById(R.id.title)
        subtitle = findViewById(R.id.subtitle)
        btnUp = findViewById(R.id.btnUp)
        permBox = findViewById(R.id.permBox)
        search = findViewById(R.id.search)
        tabs = findViewById(R.id.tabs)
        mini = findViewById(R.id.mini)

        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        tabs.check(R.id.tabSongs)
        tabs.addOnButtonCheckedListener { _, _, checked -> if (checked) { folder = null; render() } }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { render() }
        })
        findViewById<View>(R.id.btnPerm).setOnClickListener { askPerm() }
        btnUp.setOnClickListener { folder = null; render() }
        findViewById<View>(R.id.btnShuffle).setOnClickListener {
            val l = if (shownSongs.isNotEmpty()) shownSongs else all
            if (l.isNotEmpty()) play(l, l.indices.random(), shuffle = true)
        }
        mini.setOnClickListener { startActivity(Intent(this, NowPlayingActivity::class.java)) }
        findViewById<View>(R.id.miniPlay).setOnClickListener {
            controller?.let { if (it.isPlaying) it.pause() else it.play() }
        }
        findViewById<View>(R.id.miniNext).setOnClickListener { controller?.seekToNext() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (folder != null) { folder = null; render() }
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        load()
    }

    override fun onStart() {
        super.onStart()
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, MusicService::class.java))).buildAsync()
        future = f
        f.addListener({
            val c = try { f.get() } catch (_: Exception) { return@addListener }
            controller = c
            c.addListener(listener)
            updateMini()
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        future = null; controller = null
        super.onStop()
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { updateMini() }
    }

    private fun updateMini() {
        val c = controller
        if (c == null || c.mediaItemCount == 0) { mini.visibility = View.GONE; return }
        mini.visibility = View.VISIBLE
        val m: MediaMetadata = c.mediaMetadata
        findViewById<TextView>(R.id.miniTitle).text = m.title ?: ""
        findViewById<TextView>(R.id.miniArtist).text = m.artist ?: ""
        findViewById<TextView>(R.id.miniPlay).text = if (c.isPlaying || c.playWhenReady) "❚❚" else "▶"
        val id = c.currentMediaItem?.mediaId?.toLongOrNull()
        val s = all.firstOrNull { it.id == id }
        val art = findViewById<ImageView>(R.id.miniArt)
        val b = s?.let { Songs.cachedArt(it) }
        if (b != null) { art.setPadding(0, 0, 0, 0); art.setImageBitmap(b) }
        else { val p = (10 * resources.displayMetrics.density).toInt(); art.setPadding(p, p, p, p); art.setImageResource(R.drawable.ic_note) }
    }

    // ---------- गाणी ----------

    private fun hasPerm() = ContextCompat.checkSelfPermission(this, permName) == PackageManager.PERMISSION_GRANTED

    private fun askPerm() {
        val perms = ArrayList<String>().apply {
            add(permName)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permLauncher.launch(perms.toTypedArray())
    }

    private fun load() {
        if (!hasPerm()) {
            permBox.visibility = View.VISIBLE
            if (all.isEmpty()) askPerm()
            return
        }
        permBox.visibility = View.GONE
        lifecycleScope.launch {
            all = withContext(Dispatchers.IO) { Songs.load(this@MainActivity) }
            render()
        }
    }

    private fun render() {
        val q = search.text?.toString()?.trim()?.lowercase().orEmpty()
        val filtered = if (q.isEmpty()) all else all.filter {
            it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) || it.album.lowercase().contains(q)
        }
        val f = folder
        when {
            f != null -> {
                shownSongs = filtered.filter { it.folder == f }
                rows = shownSongs.map { Row.S(it) }
                title.text = f; btnUp.visibility = View.VISIBLE
            }
            tabs.checkedButtonId == R.id.tabFolders -> {
                shownSongs = filtered
                rows = filtered.groupBy { it.folder }.map { (k, v) -> Row.F(k, v) }.sortedByDescending { it.songs.size }
                title.text = getString(R.string.app_name); btnUp.visibility = View.GONE
            }
            tabs.checkedButtonId == R.id.tabRecent -> {
                shownSongs = filtered.sortedByDescending { it.added }
                rows = shownSongs.map { Row.S(it) }
                title.text = getString(R.string.app_name); btnUp.visibility = View.GONE
            }
            else -> {
                shownSongs = filtered
                rows = filtered.map { Row.S(it) }
                title.text = getString(R.string.app_name); btnUp.visibility = View.GONE
            }
        }
        subtitle.text = "${shownSongs.size} गाणी · स्क्रीन लॉक केली तरी चालू राहतात"
        adapter.notifyDataSetChanged()
    }

    private fun play(songs: List<Song>, index: Int, shuffle: Boolean = false) {
        val c = controller ?: run { toast("Player तयार होत आहे, पुन्हा टॅप करा"); return }
        c.shuffleModeEnabled = shuffle
        c.setMediaItems(songs.map { it.toMediaItem() }, index, 0)
        c.prepare()
        c.play()
    }

    private fun songMenu(s: Song) {
        val c = controller
        val items = arrayOf("पुढे वाजवा (या गाण्यानंतर)", "रांगेच्या शेवटी जोडा")
        MaterialAlertDialogBuilder(this)
            .setTitle(s.title)
            .setItems(items) { _, w ->
                if (c == null || c.mediaItemCount == 0) { play(listOf(s), 0); return@setItems }
                if (w == 0) c.addMediaItem(c.currentMediaItemIndex + 1, s.toMediaItem())
                else c.addMediaItem(s.toMediaItem())
                toast("रांगेत जोडले")
            }
            .show()
    }

    // ---------- Adapter ----------

    private class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val art: ImageView = v.findViewById(R.id.art)
        val icon: ImageView = v.findViewById(R.id.icon)
        val name: TextView = v.findViewById(R.id.name)
        val info: TextView = v.findViewById(R.id.info)
        val dur: TextView = v.findViewById(R.id.dur)
    }

    private val adapter = object : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = rows.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_song, parent, false))

        override fun onBindViewHolder(h: Holder, position: Int) {
            when (val r = rows[position]) {
                is Row.S -> {
                    val s = r.song
                    h.name.text = s.title
                    h.info.text = if (s.album.isNotBlank()) "${s.artist} · ${s.album}" else s.artist
                    h.dur.text = Songs.fmt(s.duration)
                    h.icon.setImageResource(R.drawable.ic_note)
                    bindArt(h, s)
                    h.itemView.setOnClickListener { play(shownSongs, shownSongs.indexOf(s)) }
                    h.itemView.setOnLongClickListener { songMenu(s); true }
                }
                is Row.F -> {
                    h.name.text = r.name
                    h.info.text = "${r.songs.size} गाणी"
                    h.dur.text = ""
                    h.icon.setImageResource(android.R.drawable.ic_menu_agenda)
                    h.art.setImageBitmap(null)
                    h.itemView.setOnClickListener { folder = r.name; render(); list.scrollToPosition(0) }
                    h.itemView.setOnLongClickListener { play(r.songs, 0); true }
                }
            }
        }
    }

    private fun bindArt(h: Holder, s: Song) {
        h.art.tag = s.id
        val c = Songs.cachedArt(s)
        if (c != null || Songs.hasNoArt(s)) { h.art.setImageBitmap(c); return }
        h.art.setImageBitmap(null)
        lifecycleScope.launch {
            val b = withContext(Dispatchers.IO) { Songs.art(this@MainActivity, s) }
            if (h.art.tag == s.id) h.art.setImageBitmap(b)
        }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
}
