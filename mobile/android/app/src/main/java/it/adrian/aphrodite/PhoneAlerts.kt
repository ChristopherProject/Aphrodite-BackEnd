package it.adrian.aphrodite

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.WebView
import android.widget.Toast
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject

internal class PhoneAlerts(
    private val app: Activity,
    private val browser: WebView,
    private val trusted: () -> Boolean,
    private val showWeb: () -> Unit,
    private val open: (String) -> Unit
) {
    companion object { const val PERMISSION = 73 }
    private val prefs = app.alerts
    private var sequence = 0
    private var closed = false
    private var monitoring = false
    private var audio = false
    private var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) { prefs.edit().putBoolean("enabled", value).apply() }
    private val configured get() = FirebaseApp.getApps(app).isNotEmpty()
    private val script by lazy { app.assets.open("alerts.js").bufferedReader().use { it.readText().trim() } }
    private fun toast(text: String) = Toast.makeText(app, text, Toast.LENGTH_LONG).show()

    private fun run(action: String, value: String = "", expires: Long = 0L,
                    mode: String = "", callback: (String) -> Unit) {
        if (closed) return
        if (!trusted()) return callback("web")
        val key = "window.__alerts" + ++sequence
        val args = listOf("https://" + BuildConfig.HOST, action, "fcm", value).joinToString(",") { JSONObject.quote(it) }
        fun read(left: Int) {
            if (closed) return
            if (!trusted()) return callback("web")
            browser.evaluateJavascript("(() => {const r = $key; if(r) delete $key; return r;})()") { result ->
                if (closed) return@evaluateJavascript
                if (result == "null" && left > 0) browser.postDelayed({ read(left - 1) }, 150)
                else callback(result?.trim('"') ?: "error")
            }
        }
        browser.evaluateJavascript(
            "$key = null; ($script)($args,$expires,${JSONObject.quote(mode)}).then(v => $key = v); true"
        ) { read(74) }
    }

    fun settings() {
        AlertDialog.Builder(app).setTitle("Avvisi su questo telefono")
            .setMessage(if (enabled) "Disattivare avvisi e chiamate in arrivo tramite Google?"
                else "Consenti a Google di recapitare avvisi generici e chiamate. Per rispondere, sblocca Aphrodite.")
            .setNegativeButton("Annulla", null)
            .setPositiveButton(if (enabled) "Disattiva" else "Attiva") { _, _ ->
                if (enabled) disable() else prepare()
            }.show()
    }

    private fun prepare() {
        if (!configured) return toast("Firebase non è configurato in questa versione.")
        run("prepare") { result ->
            when {
                result != "ready" -> toast(if (result == "web") "Accedi su un dispositivo personale e sblocca Aphrodite."
                    else "Avvisi non disponibili sul server.")
                Build.VERSION.SDK_INT >= 33 &&
                    app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                    app.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), PERMISSION)
                else -> permission()
            }
        }
    }

    fun permission() {
        if (!app.notices.areNotificationsEnabled()) return toast("Consenti gli avvisi nelle impostazioni di Android.")
        enabled = true
        refresh(true)
    }

    private fun disable() {
        enabled = false
        if (configured) {
            FirebaseMessaging.getInstance().isAutoInitEnabled = false
            FirebaseMessaging.getInstance().deleteToken()
        }
        app.notices.cancel(11)
        prefs.all.keys.filter { it.startsWith("ring.") }.forEach { app.notices.cancel(it.removePrefix("ring."), RING) }
        prefs.edit().clear().apply()
        run("unsubscribe") { result ->
            toast(if (result == "done") "Avvisi disattivati."
                  else "Avvisi disattivati sul telefono. Esci dalla sessione per revocarli sul server.")
        }
    }

    fun refresh(explicit: Boolean = false) {
        if (!enabled || !configured || !trusted() || closed) return
        if (!app.notices.areNotificationsEnabled()) return disable()
        val messaging = FirebaseMessaging.getInstance()
        messaging.isAutoInitEnabled = true
        messaging.token.addOnCompleteListener(app) { request ->
            if (!enabled || closed) return@addOnCompleteListener
            if (!request.isSuccessful) {
                if (explicit) toast("Registrazione Google non riuscita. Riprova.")
                return@addOnCompleteListener
            }
            val token = request.result ?: return@addOnCompleteListener
            run("subscribe", token) { result ->
                if (!enabled) return@run
                if (result == "other") disable()
                else if (explicit) toast(if (result == "done") "Avvisi attivati."
                    else "Registrazione non confermata. Riapri l’app e verifica l’accesso.")
            }
        }
    }

    fun receive(intent: Intent) {
        // GardenActivity is a public launcher. Require a fresh private challenge
        // from the immutable notification intent before matching a phone action.
        val nonce = intent.getStringExtra("nonce") ?: return
        val action = intent.getStringExtra("tap") ?: return
        val id = intent.getStringExtra("id") ?: return
        val activity = action == "garden" || action == "chat"
        val key = if (activity) "activity" else "ring.$id"
        if (!enabled || prefs.getString(key, null) != nonce) return
        prefs.edit().remove(key).apply()
        showWeb()
        if (activity) {
            val target = if (action == "garden") "/garden" else "/chat"
            if (!trusted()) open(target)
            else browser.evaluateJavascript(
                "!!(document.querySelector('.call-overlay[data-state]') || window.AphroditeRoomVideo?.active())"
            ) { busy ->
                if (!closed && !audio && busy != "true") open(target)
            }
            return
        }
        app.notices.cancel(id, RING)
        val expires = intent.getLongExtra("expires", 0L)
        val mode = intent.getStringExtra("mode") ?: return
        if (action != "answer" && action != "decline") return
        fun dispatch() {
            if (closed || !enabled || System.currentTimeMillis() >= expires) return
            run(action, id, expires, mode) { state ->
                when (state) {
                    "waiting", "web" -> browser.postDelayed({ dispatch() }, 400)
                    "manual", "error" -> toast("Verifica la chiamata nell’app.")
                    else -> Unit
                }
            }
        }
        dispatch()
    }

    fun resume() {
        if (prefs.getBoolean("refresh", false)) {
            prefs.edit().remove("refresh").apply()
            refresh()
        }
        if (!monitoring) {
            monitoring = true
            monitor()
        }
    }

    // Only start while visible and after WebRTC has obtained microphone access.
    private fun monitor() {
        if (closed || !monitoring) return
        browser.evaluateJavascript(
            "['connecting','in-call','reconnecting'].includes(document.querySelector('.call-overlay')?.dataset.state)"
        ) { value ->
            if (closed || !monitoring) return@evaluateJavascript
            val active = trusted() && value == "true"
            if (active && !audio && app.hasWindowFocus() &&
                app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                audio = runCatching { app.startForegroundService(Intent(app, OngoingCall::class.java)) != null }
                    .getOrDefault(false)
            } else if (!active && audio) stopAudio()
            if (!app.hasWindowFocus() && !audio) monitoring = false
            else browser.postDelayed({ monitor() }, 900)
        }
    }

    private fun stopAudio() {
        app.stopService(Intent(app, OngoingCall::class.java))
        audio = false
    }

    fun close() {
        closed = true
        if (audio) stopAudio()
    }
}
