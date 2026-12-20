package com.maisolo.octoeqtv

import android.app.*
import android.content.*
import android.media.audiofx.*
import android.os.*
import androidx.core.content.ContextCompat

internal fun SharedPreferences.engineMode() =
    EngineMode.from(getString("engine_mode", null), getBoolean("faithful", true))

/** Persistent user-started engine. Global and player-session routes are mutually exclusive. */
@Suppress("DEPRECATION")
class AudioService : Service(), SharedPreferences.OnSharedPreferenceChangeListener {
    inner class LocalBinder : Binder() { val service get() = this@AudioService }
    private class Effects(val eq: EqEngine, val bass: BassBoost?, val surround: Surround, val fallback: String?) {
        val bassLevel = AudioPolicy.Strength()
    }
    private val engines = linkedMapOf<Int, Effects>()
    private val sessions = SessionRegistry()
    var eq: EqEngine? = null; private set
    val bass get() = engines.values.firstOrNull()?.bass
    internal val surround get() = engines.values.firstOrNull()?.surround
    var observer: (() -> Unit)? = null
    private val prefs by lazy { getSharedPreferences("studio", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private val update = Runnable { applySettings() }
    private val settled = Runnable {
        // One delayed read after the last key event also catches delayed driver changes.
        if (!stoppedByUser && prefs.getBoolean("enabled", true)) {
            for (chain in engines.values) {
                try {
                    if (chain.eq.hasControl()) chain.eq.checkSettled()
                } catch (e: RuntimeException) {
                    applyError = "Session ${chain.eq.session} : gain non vérifié (${e.message?.take(64) ?: e.javaClass.simpleName})"
                    observer?.invoke()
                }
            }
            notifySurround()
        }
    }
    private val binder = LocalBinder()
    private var error: String? = null
    private var applyError: String? = null
    private var probeLevels: IntArray? = null
    private var lastSurroundStatus: String? = null
    private fun notifySurround() {
        val status = surround?.status()
        if (status != lastSurroundStatus) {
            lastSurroundStatus = status
            observer?.invoke()
        }
    }
    private var receiverRegistered = false
    private var stoppedByUser = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (stoppedByUser || !prefs.getBoolean("player_sessions", false)) return
            val id = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
            val owner = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: return
            if (!AudioPolicy.validSession(id, owner) || owner.length > 255) return
            when (intent.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> if (sessions.open(id, owner)) {
                    if (!createEngine(id)) sessions.forget(id)
                    updatePrimary(); applySettings(); observer?.invoke()
                }
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> if (sessions.close(id, owner)) {
                    release(engines.remove(id)); updatePrimary(); observer?.invoke()
                }
            }
        }
    }
    fun status(): String {
        val route = if (prefs.getBoolean("player_sessions", false)) "Sessions compatibles : ${engines.size}" else "Global expérimental"
        val engine = eq
        val control = engine?.let { runCatching { if (it.hasControl()) "contrôle acquis" else "contrôle indisponible" }.getOrDefault("contrôle perdu") }
        return listOfNotNull(route, engine?.label, control, engines.values.firstOrNull()?.fallback, error, applyError,
            if (engine == null && prefs.getBoolean("player_sessions", false)) "Relancer la lecture dans un lecteur compatible" else null).joinToString(" • ")
    }
    fun diagnostic() = buildString {
        append(status())
        for ((id, effects) in engines) {
            append("\nSession $id : ${effects.eq.label}\n${effects.eq.diagnostic()}")
            if (prefs.engineMode().surroundKey != null) append("\nSurround : ${effects.surround.status()}")
        }
    }
    // Temporary global curve for the listening test; never serialize it or alter the user's EQ.
    fun preview(engine: EqEngine, levels: IntArray): Boolean {
        if (engine !== eq || engine.session != 0 || stoppedByUser || !prefs.getBoolean("enabled", true)) return false
        probeLevels = levels
        applySettings()
        return applyError == null
    }
    fun endPreview() {
        if (probeLevels == null) return
        probeLevels = null
        applySettings()
    }
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel("audio", "Traitement audio", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, AudioService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "audio") else Notification.Builder(this)
        startForeground(1, builder.setSmallIcon(R.drawable.ic_octoeq).setContentTitle("OctoEQ TV • moteur audio")
            .setContentText("Compatibilité selon le lecteur et la sortie PCM • ouvrir pour régler")
            .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(null, "Arrêter", stop).build()).build())
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
        prefs.registerOnSharedPreferenceChangeListener(this)
        rebuild()
    }
    private fun createEngine(id: Int): Boolean {
        val mode = prefs.engineMode()
        val (engine, reason) = EqEngine.create(id, mode)
        error = if (engine == null) reason else null
        if (engine == null) return false
        val bass = if (mode == EngineMode.LEGACY) runCatching { BassBoost(0, id) }.getOrNull() else null
        val surround = Surround({ changed -> AndroidSurround(id, changed) }) {
            handler.post {
                if (engines[id]?.eq === engine) applySettings()
            }
        }
        val chain = Effects(engine, bass, surround, reason)
        engines[id] = chain
        listOfNotNull(engine.nativeEffect, bass).forEach { effect ->
            effect.setControlStatusListener { _, granted ->
                handler.post {
                    if (engines[id] !== chain) return@post
                    if (granted) {
                        if (effect === bass) chain.bassLevel.invalidate() else engine.invalidate()
                        applySettings()
                    }
                    observer?.invoke()
                }
            }
        }
        return true
    }
    private fun updatePrimary() { eq = engines.values.firstOrNull()?.eq }
    private fun release(effects: Effects?) {
        effects ?: return
        effects.surround.close()
        listOfNotNull(effects.eq.nativeEffect, effects.bass).forEach {
            runCatching { it.setControlStatusListener(null) }
            runCatching { it.release() }
        }
    }
    private fun rebuild() {
        probeLevels = null
        engines.values.forEach { release(it) }; engines.clear(); eq = null; error = null; applyError = null
        // Recreate only known live sessions; never layer session processing over global EQ.
        if (prefs.getBoolean("player_sessions", false)) sessions.ids().forEach { createEngine(it) }
        else { sessions.clear(); createEngine(0) }
        updatePrimary(); applySettings(); observer?.invoke()
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") {
            stoppedByUser = true
            probeLevels = null
            prefs.edit().putBoolean("enabled", false).apply()
            applySettings(); stopSelf(); return START_NOT_STICKY
        }
        stoppedByUser = false
        applySettings()
        return START_STICKY
    }
    override fun onBind(intent: Intent) = binder
    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences, key: String?) {
        if (key == "engine_mode" || key == "player_sessions") { rebuild(); return }
        if (key == null || (key != "enabled" && key != "bass" && key != prefs.engineMode().surroundKey &&
                key != TV_TRIAL && key !in eq?.gainKeys.orEmpty())) return
        handler.removeCallbacks(update); handler.postDelayed(update, 16)
        if (key == "enabled") observer?.invoke()
    }
    private fun applySettings() {
        val enabled = prefs.getBoolean("enabled", true) && !stoppedByUser
        val reference = eq ?: return
        val mode = prefs.engineMode()
        val request = SurroundRequest.forMode(mode, enabled, probeLevels != null,
            mode.surroundKey?.let { prefs.getInt(it, 0) } ?: 0, prefs.getBoolean(TV_TRIAL, false))
        val requested = probeLevels ?: IntArray(reference.frequencies.size) {
            prefs.getInt(reference.gainKeys[it], 0).coerceIn(reference.bandLevelRange[0].toInt(), reference.bandLevelRange[1].toInt())
        }
        var failure: String? = null
        for (effects in engines.values) {
            val engine = effects.eq
            try {
                val range = engine.bandLevelRange
                val levels = AudioPolicy.mapCurve(reference.frequencies, requested, engine.frequencies, range[0].toInt(), range[1].toInt())
                engine.apply(levels, enabled)
                effects.bass?.let {
                    val strength = if (probeLevels != null) 0 else prefs.getInt("bass", 0).coerceIn(0, 1000)
                    if (it.strengthSupported) effects.bassLevel.apply(strength, it::setStrength)
                    val wanted = enabled && strength > 0 && it.strengthSupported
                    if (it.enabled != wanted) check(it.setEnabled(wanted) == AudioEffect.SUCCESS)
                }
            } catch (e: RuntimeException) {
                failure = "Session ${engine.session} : " + (e.message ?: "réglage refusé (${e.javaClass.simpleName})").take(96)
            }
            effects.surround.apply(request)
        }
        notifySurround()
        if (failure != applyError) { applyError = failure; observer?.invoke() }
        handler.removeCallbacks(settled)
        if (enabled && failure == null) handler.postDelayed(settled, 350)
    }
    override fun onDestroy() {
        observer = null
        prefs.unregisterOnSharedPreferenceChangeListener(this); handler.removeCallbacksAndMessages(null)
        if (receiverRegistered) unregisterReceiver(receiver)
        engines.values.forEach { release(it) }; engines.clear(); sessions.clear(); eq = null
        super.onDestroy()
    }
}
