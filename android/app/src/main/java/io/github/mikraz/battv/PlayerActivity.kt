package io.github.mikraz.battv

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/**
 * Player a tutto schermo con ExoPlayer: legge HLS, TS, MP4 e MKV. Indietro chiude e torna alla lista.
 * Parte da EXTRA_START e alla chiusura restituisce il punto raggiunto e la durata, per riprendere gli episodi.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TITLE = "title"
        const val EXTRA_START = "start"
        const val EXTRA_POS = "pos"
        const val EXTRA_DUR = "dur"
        const val RESULT_ERROR = 2
    }

    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    /** Punto raggiunto: serve se l'app va in secondo piano (tasto Home) e poi torna */
    private var lastPos = -1L
    private var lastDur = -1L

    /* ---- Dirette: flusso TS continuo, ricollegamento automatico se si blocca ---- */
    private val ui = Handler(Looper.getMainLooper())
    private var isLive = false
    private var original = ""
    private var current = ""
    private var reconnects = ArrayDeque<Long>()
    private var stuckSince = 0L
    private var lastLivePos = -1L
    private var posStill = 0L

    /** Canale Xtream in HLS (.../live/utente/password/123.m3u8): lo stesso canale come flusso TS continuo */
    private fun tsVariant(u: String): String? {
        val m = Regex("^(.*/live/[^/]+/[^/]+/[^/?]+)\\.m3u8?(\\?.*)?$", RegexOption.IGNORE_CASE).find(u) ?: return null
        return m.groupValues[1] + ".ts" + m.groupValues[2]
    }

    private fun itemFor(u: String): MediaItem = MediaItem.Builder().setUri(u).apply {
        if (Regex("\\.m3u8?(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(u)) setMimeType(MimeTypes.APPLICATION_M3U8)
    }.build()

    /** Riapre la diretta dal punto live. Se si blocca troppe volte in un minuto, torna alla pagina */
    private fun reconnect(why: String) {
        val p = player ?: return
        val now = SystemClock.elapsedRealtime()
        while (reconnects.isNotEmpty() && now - reconnects.first() > 60_000) reconnects.removeFirst()
        if (reconnects.size >= 6) { close(RESULT_ERROR); return }
        reconnects.addLast(now)
        stuckSince = 0L; lastLivePos = -1L; posStill = 0L
        p.setMediaItem(itemFor(current))
        p.prepare()
        p.play()
    }

    /** Controllo ogni 2 secondi: diretta ferma in caricamento o immagine immobile da troppo tempo → ricollega */
    private val watchdog = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (isLive && p.playWhenReady) {
                val now = SystemClock.elapsedRealtime()
                when (p.playbackState) {
                    Player.STATE_BUFFERING -> {
                        if (stuckSince == 0L) stuckSince = now
                        else if (now - stuckSince > 15_000) reconnect("buffering")
                    }
                    Player.STATE_READY -> {
                        stuckSince = 0L
                        val pos = p.currentPosition
                        if (pos == lastLivePos) { if (posStill == 0L) posStill = now else if (now - posStill > 10_000) reconnect("ferma") }
                        else { lastLivePos = pos; posStill = 0L }
                    }
                    else -> stuckSince = 0L
                }
            }
            ui.postDelayed(this, 2_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view = PlayerView(this).apply {
            keepScreenOn = true
            controllerShowTimeoutMs = 3000
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
        }
        setContentView(view)
        intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }?.let {
            Toast.makeText(this, it, Toast.LENGTH_SHORT).show()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = close(RESULT_OK)
        })
    }

    override fun onStart() {
        super.onStart()
        val url = intent.getStringExtra(EXTRA_URL) ?: return finish()

        val http = OkHttpDataSource.Factory(Net.http).setUserAgent(Net.UA)
        val sources = DefaultMediaSourceFactory(this).setDataSourceFactory(DefaultDataSource.Factory(this, http))
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        val p = ExoPlayer.Builder(this, renderers).setMediaSourceFactory(sources).build()

        original = url
        isLive = url.contains("/live/", ignoreCase = true)
        // Le dirette Xtream in HLS si ripetono e si bloccano: si prova prima il flusso TS continuo
        current = (if (isLive) tsVariant(url) else null) ?: url
        val item = itemFor(current)

        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Diretta rimasta indietro: riparte dal punto live invece di chiudere
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    p.seekToDefaultPosition(); p.prepare(); return
                }
                // Il provider non dà il flusso TS: si torna al canale HLS originale
                if (isLive && current != original) { current = original; reconnect("ts non disponibile"); return }
                // Diretta caduta per un problema di rete: si ricollega da sola
                if (isLive && error.errorCode in 2000..2999) { ui.postDelayed({ reconnect("rete") }, 1_500); return }
                // Altrimenti torna alla pagina, che prova il server aggiornato dal DNS
                close(RESULT_ERROR)
            }

            override fun onPlaybackStateChanged(state: Int) {
                // Episodio o film finito: torna alla lista segnandolo come visto
                // Diretta: se il server chiude il flusso si riapre invece di fermarsi
                if (state == Player.STATE_ENDED && isLive) { reconnect("fine flusso"); return }
                if (state == Player.STATE_ENDED && p.duration != C.TIME_UNSET) {
                    lastPos = p.duration; lastDur = p.duration
                    close(RESULT_OK)
                }
            }
        })
        val start = if (isLive) 0L else if (lastPos >= 0) lastPos else intent.getLongExtra(EXTRA_START, 0L)
        if (start > 0) p.setMediaItem(item, start) else p.setMediaItem(item)
        p.playWhenReady = true
        p.prepare()
        view.player = p
        view.requestFocus()
        player = p
        ui.removeCallbacks(watchdog); ui.postDelayed(watchdog, 2_000)
    }

    /** Chiude restituendo alla pagina il punto raggiunto */
    private fun close(code: Int) {
        player?.let { p ->
            if (p.playbackState != Player.STATE_ENDED) lastPos = p.currentPosition
            if (p.duration != C.TIME_UNSET) lastDur = p.duration
        }
        setResult(code, Intent().putExtra(EXTRA_POS, lastPos.coerceAtLeast(0L)).putExtra(EXTRA_DUR, lastDur))
        finish()
    }

    override fun onStop() {
        super.onStop()
        ui.removeCallbacksAndMessages(null)
        player?.let { p ->
            if (!isFinishing) {
                lastPos = p.currentPosition
                if (p.duration != C.TIME_UNSET) lastDur = p.duration
            }
            view.player = null
            p.release()
        }
        player = null
    }
}
