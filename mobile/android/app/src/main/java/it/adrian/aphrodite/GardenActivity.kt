package it.adrian.aphrodite

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CalendarContract
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.*
import android.widget.*
import org.json.JSONObject
import org.json.JSONTokener

/** The app uses one web context for login, device keys, chat and calls. */
class GardenActivity : Activity() {
    private val origin = "https://" + BuildConfig.HOST
    private val script by lazy { assets.open("garden.js").bufferedReader().use { it.readText().trim() } }
    private lateinit var browser: WebView
    private lateinit var overlay: FrameLayout
    private lateinit var chrome: BrowserChrome
    private lateinit var phone: PhoneAlerts
    private var generation = 0
    private var agenda = false
    private val ink = Color.rgb(32, 25, 52)
    private val dim = Color.rgb(94, 88, 112)
    private val violet = Color.rgb(81, 69, 188)
    private val paper = Color.rgb(247, 246, 251)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        browser = WebView(this)
        if (BuildConfig.HOST.endsWith(".invalid")) {
            setContentView(label("Configura aphroditeHost con il dominio HTTPS della VPS.", 18))
            return
        }
        chrome = BrowserChrome(this, browser) { uri -> sameHost(uri) }
        browser.apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.javaScriptCanOpenWindowsAutomatically = false
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
            webChromeClient = chrome
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                    !sameHost(request.url)

                override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
                    showWeb()
                    chrome.clear()
                }

                override fun onPageFinished(view: WebView, url: String) {
                    phone.refresh()
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) toast("Connessione non disponibile. Riprova da Web.")
                }
            }
        }
        val stack = column().apply {
            setBackgroundColor(paper)
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
                    val padding = insets.getInsets(types)
                    view.setPadding(padding.left, padding.top, padding.right, padding.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                }
                insets
            }
        }
        val frame = FrameLayout(this)
        overlay = FrameLayout(this).apply { setBackgroundColor(paper); visibility = View.GONE }
        frame.addView(browser, MATCH_PARENT, MATCH_PARENT)
        frame.addView(overlay, MATCH_PARENT, MATCH_PARENT)
        stack.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val bar = LinearLayout(this).apply { setPadding(dp(6), dp(4), dp(6), dp(4)); setBackgroundColor(ink) }
        fun tab(title: String, perform: () -> Unit) {
            val item = button(title, false, perform).apply {
                setTextColor(Color.WHITE)
                setBackgroundColor(ink)
                setPadding(0, 0, 0, 0)
                textSize = 14f
            }
            bar.addView(item, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        tab("Esplora") { agenda = false; load() }
        tab("Agenda") { agenda = true; load() }
        tab("Chat") { navigate("/chat") }
        tab("Web") { navigate("/garden") }
        phone = PhoneAlerts(this, browser, ::trusted, ::showWeb, ::navigate)
        tab("Avvisi") { phone.settings() }
        stack.addView(bar)
        setContentView(stack)
        navigate("/")
        phone.receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (::phone.isInitialized) phone.receive(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::phone.isInitialized) phone.resume()
    }

    private fun sameHost(uri: Uri): Boolean =
        uri.scheme == "https" && uri.host == BuildConfig.HOST && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443)

    private fun trusted() = browser.url?.let { sameHost(Uri.parse(it)) } == true

    private fun showWeb() {
        generation++
        overlay.removeAllViews()
        overlay.visibility = View.GONE
        browser.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    private fun navigate(path: String) {
        showWeb()
        browser.loadUrl(origin + path)
    }

    // Only native actions initiate requests. There is no Java interface exposed to the page.
    private fun load(action: String = "list", id: String = "", enabled: Boolean = false) {
        if (!trusted()) {
            navigate("/")
            return
        }
        val round = ++generation
        overlay.removeAllViews()
        overlay.visibility = View.VISIBLE
        overlay.isClickable = true
        browser.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        overlay.addView(ProgressBar(this), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        val slot = "window.__garden" + round
        val args = listOf(origin, action, id).joinToString(",") { JSONObject.quote(it) }
        val view = if (agenda) "calendar" else "explore"
        browser.evaluateJavascript(
            "$slot = null; ($script)($args,$enabled,'$view').then(v => $slot = v); true"
        ) { poll(round, slot, 130) }
    }

    private fun poll(round: Int, slot: String, left: Int) {
        if (generation != round || !trusted()) return
        browser.evaluateJavascript("(() => {const v = $slot; if(v) delete $slot; return v;})()") { raw ->
            if (generation != round) return@evaluateJavascript
            if (raw == "null" && left > 0) {
                browser.postDelayed({ poll(round, slot, left - 1) }, 200)
                return@evaluateJavascript
            }
            val result = runCatching { JSONObject(JSONTokener(raw).nextValue() as String) }.getOrNull() ?: JSONObject()
            when (result.optString("status")) {
                "ok" -> { render(result); guard(round) }
                "room" -> navigate("/groups?room=" + Uri.encode(result.getString("roomId")))
                "login" -> navigate("/login")
                "web" -> { showWeb(); toast("Accedi o sblocca Aphrodite per continuare.") }
                else -> { showWeb(); toast("Aggiorna Esplora per verificare la disponibilità.") }
            }
        }
    }

    private fun guard(round: Int) {
        browser.postDelayed({
            if (generation == round) {
                browser.evaluateJavascript(
                    "!!(window.APHRODITE?.meId && window.DevicePrivacy?.locked === false && " +
                        "!document.querySelector('.call-overlay[data-state=incoming]'))"
                ) { ok ->
                    if (round == generation) {
                        if (ok == "true" && trusted()) guard(round) else showWeb()
                    }
                }
            }
        }, 800)
    }

    private fun render(model: JSONObject) {
        val content = column().apply { setPadding(dp(18), dp(14), dp(18), dp(24)) }
        content.addView(label("APHRODITE    /    OPEN GARDEN", 12, violet, true))
        content.addView(label(if (agenda) "La tua agenda" else "Esplora", 34, ink, true))
        content.addView(label(if (agenda) "Prenotazioni, attese e incontri passati." else "Qualcosa da fare insieme.", 16, dim))
        val controls = LinearLayout(this)
        fun control(title: String, perform: () -> Unit) {
            controls.addView(button(title, false, perform), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        control("Aggiorna") { load() }
        control("Interessi") { navigate("/garden?view=preferences") }
        control("Organizza") { navigate("/garden?view=create") }
        content.addView(controls)
        val community = LinearLayout(this)
        fun shortcut(title: String, path: String) {
            community.addView(button(title, false) { navigate(path) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        shortcut("Persone incontrate", "/garden?view=met")
        shortcut("Gruppi e progetti", "/garden?view=clubs#gardenClubs")
        content.addView(community)
        content.addView(button("Altre azioni", false) {
            val paths = arrayOf("/garden?view=evening", "/garden?view=quick", "/profile")
            AlertDialog.Builder(this).setTitle("Open Garden")
                .setItems(arrayOf("Chi c’è stasera?", "Proposta veloce", "Il mio profilo")) { _, choice ->
                    navigate(paths[choice])
                }.show()
        })
        if (!agenda) {
            val round = generation
            val active = !model.isNull("tonight")
            content.addView(label(if (active) model.getString("tonight") else
                "Un avviso privato fino a mezzanotte, per ogni zona e interesse. Non prenota posti.", 15, dim))
            content.addView(button(if (active) "Disattiva l’avviso di stasera" else "Avviso privato per un posto", !active) {
                if (active) load("tonight", enabled = false)
                else AlertDialog.Builder(this).setTitle("Quali posti ti interessano?")
                    .setItems(arrayOf("Anche quelli per chi viene da solo", "Solo posti ordinari")) { _, choice ->
                        if (round == generation) load(if (choice == 0) "tonightSolo" else "tonight", enabled = true)
                    }.show()
            }, MATCH_PARENT, WRAP_CONTENT)
            content.addView(button("Filtra per zona e interesse", false) { navigate("/garden") })
        }
        if (model.getBoolean("checkIn")) content.addView(
            button("Racconta com’è andata · Facoltativo", false) { navigate("/garden?view=survey") })
        val rows = model.getJSONArray("events")
        // A pilot can have hundreds of dates. Build a small batch at a time.
        var index = 0
        val more = button("Mostra altri incontri", false) {}
        fun appendPage() {
            content.removeView(more)
            val end = minOf(index + 12, rows.length())
            while (index < end) {
                content.addView(card(rows.getJSONObject(index++)), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(15)
                })
            }
            if (index < rows.length()) content.addView(more, MATCH_PARENT, WRAP_CONTENT)
        }
        more.setOnClickListener { appendPage() }
        appendPage()
        if (rows.length() == 0) content.addView(label(
            if (agenda) "Non hai ancora prenotato. Trova un incontro in Esplora."
            else "Nessun incontro in programma. Attiva un avviso per stasera.", 18))
        overlay.removeAllViews()
        overlay.addView(ScrollView(this).apply { addView(content) }, MATCH_PARENT, MATCH_PARENT)
    }

    private fun card(e: JSONObject) = column().apply {
        val id = e.getString("id")
        background = rounded(Color.WHITE, 20)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        addView(label(e.getString("label"), 14, violet, true))
        if (!e.isNull("reliability")) addView(label(e.getString("reliability"), 14, dim))
        addView(label(e.getString("title"), 22, ink, true))
        addView(label(e.getString("task"), 16))
        addView(label(e.getString("timing"), 15, dim))
        addView(label(e.getString("extra") + "  ·  " + e.getString("status"), 14, dim))
        fun row(title: String, primary: Boolean, perform: () -> Unit) {
            addView(button(title, primary, perform), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                .apply { topMargin = dp(5) })
        }
        val followUp = !e.isNull("next")
        if (followUp) addView(label(e.getString("next"), 15, violet, true))
        e.optJSONObject("booking")?.let { booking ->
            val onlySolo = booking.getBoolean("onlySolo")
            val solo = if (booking.getBoolean("soloAvailable")) {
                CheckBox(context).apply {
                    text = if (onlySolo) "Solo per chi viene da solo" else "Vengo da solo"
                    isChecked = onlySolo
                    isEnabled = !onlySolo
                    setTextColor(ink)
                    minHeight = dp(48)
                }.also { addView(it) }
            } else null
            val action = if (followUp) "Prenota il prossimo incontro" else "Prenota un posto"
            row(if (onlySolo) "$action come singolo" else action, true) {
                load(if (onlySolo || solo?.isChecked == true) "joinSolo" else "join", booking.getString("id"))
            }
        }
        e.optJSONObject("wait")?.let { wait ->
            val watching = wait.getBoolean("watching")
            val onlySolo = wait.getBoolean("onlySolo")
            if (watching) {
                addView(label(if (wait.getBoolean("solo")) "In attesa anche come singolo" else "In attesa di un posto ordinario", 15))
                row("Esci dalla lista d’attesa", false) { load("waitlist", id, false) }
            } else {
                val solo = if (onlySolo) null else CheckBox(context).apply {
                    text = "Includi posti per chi viene da solo"
                    setTextColor(ink)
                    minHeight = dp(48)
                }.also { addView(it) }
                row(if (onlySolo) "Avvisami per un posto ordinario" else "Avvisami se si libera un posto", false) {
                    load(if (solo?.isChecked == true) "waitSolo" else "waitlist", id, true)
                }
            }
        }
        if (e.getBoolean("canAttend")) row("Entra nel gruppo", true) { load("attend", id) }
        if (e.getBoolean("joined") && e.getBoolean("upcoming")) {
            val next = !e.getBoolean("remind")
            row(if (next) "Attiva promemoria" else "Disattiva promemoria", false) { load("reminder", id, next) }
            e.optJSONObject("calendar")?.let { dates ->
                row("Aggiungi al calendario", false) { calendar(e.getString("title"), dates) }
            }
        }
        if (e.getBoolean("joined") && e.getBoolean("active") && !e.getBoolean("host")) {
            row("Libera il posto", false) {
                val round = generation
                AlertDialog.Builder(this@GardenActivity).setTitle("Vuoi lasciare l’incontro?")
                    .setNegativeButton("Resta", null).setPositiveButton("Lascia") { _, _ ->
                        if (generation == round) load("leave", id)
                    }.show()
            }
        }
        row(e.getString("details"), false) { navigate("/garden?event=" + Uri.encode(id)) }
    }

    private fun calendar(title: String, dates: JSONObject) {
        val insert = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
            putExtra(CalendarContract.Events.TITLE, title)
            putExtra(CalendarContract.Events.EVENT_LOCATION, dates.getString("area"))
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, dates.getLong("start"))
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, dates.getLong("end"))
        }
        try {
            startActivity(insert)
        } catch (_: android.content.ActivityNotFoundException) {
            toast("Nessuna app calendario disponibile.")
        }
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun label(title: String, size: Int, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = title
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(0, dp(5), 0, dp(5))
    }
    private fun button(title: String, primary: Boolean, perform: () -> Unit) = Button(this).apply {
        isAllCaps = false
        text = title
        minHeight = dp(48)
        setTextColor(if (primary) Color.WHITE else violet)
        background = rounded(if (primary) violet else Color.TRANSPARENT, 14)
        setOnClickListener { perform() }
    }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    @Deprecated("Compatibility back navigation")
    override fun onBackPressed() {
        when {
            !::overlay.isInitialized -> finish()
            overlay.visibility == View.VISIBLE -> showWeb()
            browser.canGoBack() -> browser.goBack()
            else -> finish()
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (::phone.isInitialized && code == PhoneAlerts.PERMISSION) phone.permission()
        if (::chrome.isInitialized && code == BrowserChrome.MEDIA) chrome.finishPermission()
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (::chrome.isInitialized && code == BrowserChrome.FILE) chrome.finishFile(result, data)
    }

    override fun onPause() {
        if (::overlay.isInitialized) showWeb()
        super.onPause()
    }

    override fun onDestroy() {
        if (::phone.isInitialized) phone.close()
        if (::chrome.isInitialized) chrome.clear()
        if (::browser.isInitialized) browser.destroy()
        super.onDestroy()
    }
}
