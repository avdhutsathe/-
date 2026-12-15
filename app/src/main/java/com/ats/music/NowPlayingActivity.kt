@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.ats.music

import android.content.ComponentName
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerControlView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** मोठा player: album art, seek, shuffle, repeat, sleep timer. */
class NowPlayingActivity : AppCompatActivity() {

    private lateinit var art: ImageView
    private lateinit var nTitle: TextView
    private lateinit var nArtist: TextView
    private lateinit var sleepText: TextView
    private lateinit var controls: PlayerControlView

    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var pendingUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_now)
        art = findViewById(R.id.bigArt)
        nTitle = findViewById(R.id.nTitle)
        nArtist = findViewById(R.id.nArtist)
        sleepText = findViewById(R.id.sleepText)
        controls = findViewById(R.id.controls)
        nTitle.isSelected = true
        findViewById<TextView>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnSleep).setOnClickListener { sleepDialog() }
        pendingUri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data
        showSleep()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            pendingUri = intent.data
            controller?.let { playExternal(it) }
        }
    }

    override fun onStart() {
        super.onStart()
        val f = MediaController.Builder(this, SessionToken(this, ComponentName(this, MusicService::class.java))).buildAsync()
        future = f
        f.addListener({
            val c = try { f.get() } catch (_: Exception) { return@addListener }
            controller = c
            controls.player = c
            controls.show()
            c.addListener(listener)
            if (pendingUri != null) playExternal(c) else showMeta(c.mediaMetadata)
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        controller?.removeListener(listener)
        controls.player = null
        future?.let { MediaController.releaseFuture(it) }
        future = null; controller = null
        super.onStop()
    }

    private val listener = object : Player.Listener {
        override fun onMediaMetadataChanged(m: MediaMetadata) { showMeta(m) }
    }

    /** File manager / WhatsApp मधून आलेले गाणे. */
    private fun playExternal(c: MediaController) {
        val u = pendingUri ?: return
        pendingUri = null
        var name = u.lastPathSegment ?: "गाणे"
        try {
            contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cur -> if (cur.moveToFirst()) cur.getString(0)?.let { name = it.substringBeforeLast('.') } }
        } catch (_: Exception) { }
        val mi = MediaItem.Builder()
            .setMediaId(u.toString())
            .setUri(u)
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(u).build())
            .setMediaMetadata(MediaMetadata.Builder().setTitle(name).build())
            .build()
        c.setMediaItem(mi)
        c.prepare()
        c.play()
    }

    private fun showMeta(m: MediaMetadata) {
        nTitle.text = m.title ?: ""
        nArtist.text = listOfNotNull(m.artist, m.albumTitle).filter { it.isNotBlank() }.joinToString(" · ")
        val bytes = m.artworkData
        val uri = m.artworkUri
        lifecycleScope.launch {
            val b = withContext(Dispatchers.IO) {
                try {
                    if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    else if (uri != null) contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    else null
                } catch (_: Exception) { null }
            }
            if (b != null) {
                art.setPadding(0, 0, 0, 0)
                art.setImageBitmap(b)
            } else {
                val p = (70 * resources.displayMetrics.density).toInt()
                art.setPadding(p, p, p, p)
                art.setImageResource(R.drawable.ic_note)
            }
        }
    }

    private fun sleepDialog() {
        val opts = listOf(0, 15, 30, 45, 60, 90)
        val labels = opts.map { if (it == 0) "Sleep timer बंद" else "$it मिनिटांनी थांबवा" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("⏾ Sleep timer")
            .setItems(labels) { _, w -> MusicService.setSleep(opts[w]); showSleep() }
            .show()
    }

    private fun showSleep() {
        val at = MusicService.sleepAt
        sleepText.text = if (at > System.currentTimeMillis()) {
            val min = ((at - System.currentTimeMillis()) / 60000) + 1
            "⏾ सुमारे $min मिनिटांनी गाणे थांबेल"
        } else ""
    }
}
