package app.lawnchair.zer0.voice.z0live

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Pure floating Orbitals orb overlay for app.zer0.z0live.
 * No full-screen chrome: just a translucent, draggable orb driven by @kvnloo/orbitals
 * (dist/orb-stage.html) and live-configurable from the Elements app via z0live.action.SET_ORB_CONFIG.
 *
 * Gestures on the orb:
 * - Single tap: start voice (if idle) or toggle mute (if active)
 * - Double tap: end session and dismiss overlay
 * - Drag: reposition orb anywhere on screen (persisted)
 * - Long press: compact menu (Configure in Elements, Switch default assistant, Standby, Pair)
 * - Tap outside orb: dismiss overlay without ending an active call
 */
class Z0LiveActivity : Activity(), Z0LiveStatus.Observer {
    private var store: Z0LiveStore? = null
    private var resumed = false
    private var autoStart = false
    private var wantsStart = false
    private var wantsStandby = false
    private var permissionInFlight = false
    private var stageLoaded = false
    private var lastSnapshot: Z0LiveStatus.Snapshot = Z0LiveStatus.get()
    private var orbConfig: Z0LiveOrbConfig = Z0LiveOrbConfig.defaults()
    private var pendingNotice: String = ""

    private lateinit var rootFrame: FrameLayout
    private lateinit var orbCluster: LinearLayout
    private lateinit var orbFrame: FrameLayout
    private lateinit var orbWebView: WebView
    private lateinit var captionPill: TextView

    /** Exported no-history trampoline; untrusted links can never authorize microphone startup. */
    class LinkActivity : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            val data = intent.data
            val assist = intent.action == Intent.ACTION_ASSIST && data == null && savedInstanceState == null
            val clean = intent(this, assist).addFlags(Z0LiveLaunch.RELAUNCH_FLAGS)
            try {
                when {
                    savedInstanceState != null -> clean.putExtra(EXTRA_BAD_LINK, true)
                    assist -> Unit
                    intent.action == Intent.ACTION_VIEW && data?.toString() == "z0live://voice" -> Unit
                    intent.action == Intent.ACTION_VIEW && data != null -> pendingPairing.offer(data.toString())
                    else -> clean.putExtra(EXTRA_BAD_LINK, true)
                }
            } catch (_: IllegalArgumentException) {
                clean.putExtra(EXTRA_BAD_LINK, true)
            }
            intent.data = null
            intent.replaceExtras(null as Bundle?)
            try {
                startActivity(clean)
            } catch (_: RuntimeException) {
                // A validated request stays process-local until the next visible opening.
            } finally {
                finish()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        store = runCatching { Z0LiveStore(this) }.getOrNull()
        orbConfig = Z0LiveOrbConfigReceiver.load(this)

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { finish() }
        }

        orbCluster = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.TRANSPARENT)
        }

        val orbPx = dp(orbConfig.sizeDp)
        orbFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
        }

        orbWebView = WebView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                blockNetworkLoads = true
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                override fun onPageFinished(view: WebView?, url: String?) {
                    stageLoaded = true
                    pushOrbStageConfig(orbConfig)
                    pushOrbStagePhase(lastSnapshot)
                }
            }
        }
        orbFrame.addView(
            orbWebView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var dragStartRawX = 0f
        var dragStartRawY = 0f
        var clusterStartX = 0f
        var clusterStartY = 0f
        var dragging = false

        val detector = GestureDetector(
            this,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    if (lastSnapshot.active) {
                        Z0LiveService.toggleMute(this@Z0LiveActivity)
                    } else {
                        requestStart(false)
                    }
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (lastSnapshot.active) Z0LiveService.end(this@Z0LiveActivity)
                    finish()
                    return true
                }

                override fun onLongPress(e: MotionEvent) {
                    if (!dragging) showOrbMenu()
                }
            },
        )

        val touchOverlay = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnTouchListener { _, ev ->
                detector.onTouchEvent(ev)
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        dragStartRawX = ev.rawX
                        dragStartRawY = ev.rawY
                        clusterStartX = orbCluster.x
                        clusterStartY = orbCluster.y
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - dragStartRawX
                        val dy = ev.rawY - dragStartRawY
                        if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            dragging = true
                        }
                        if (dragging) {
                            val maxX = (rootFrame.width - orbCluster.width).coerceAtLeast(0).toFloat()
                            val maxY = (rootFrame.height - orbCluster.height).coerceAtLeast(0).toFloat()
                            orbCluster.x = (clusterStartX + dx).coerceIn(0f, maxX)
                            orbCluster.y = (clusterStartY + dy).coerceIn(0f, maxY)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            Z0LiveOrbConfigReceiver.savePosition(this@Z0LiveActivity, orbCluster.x, orbCluster.y)
                            dragging = false
                        }
                    }
                }
                true
            }
        }
        orbFrame.addView(
            touchOverlay,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
        )

        orbCluster.addView(orbFrame, LinearLayout.LayoutParams(orbPx, orbPx))

        captionPill = TextView(this).apply {
            setTextColor(0xFFF3F4F6.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(260)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                setColor(0xCC0B0D12.toInt())
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0x44FFFFFF)
            }
            visibility = View.GONE
        }
        val pillLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(6) }
        orbCluster.addView(captionPill, pillLp)

        val clusterLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply { bottomMargin = dp(84) }
        rootFrame.addView(orbCluster, clusterLp)

        setContentView(rootFrame)

        rootFrame.post {
            val saved = Z0LiveOrbConfigReceiver.loadPosition(this)
            if (saved != null) {
                val maxX = (rootFrame.width - orbCluster.width).coerceAtLeast(0).toFloat()
                val maxY = (rootFrame.height - orbCluster.height).coerceAtLeast(0).toFloat()
                orbCluster.x = saved.first.coerceIn(0f, maxX)
                orbCluster.y = saved.second.coerceIn(0f, maxY)
            }
        }

        loadStageHtml()
        captureIntent(intent, savedInstanceState == null)
    }

    private fun loadStageHtml() {
        val raw = runCatching {
            assets.open("orb-stage.html").bufferedReader().use { it.readText() }
        }.getOrNull() ?: return
        val initScript = "<script>window.__Z0_ORB_INIT__=${orbConfig.toStageConfigJson()};</script>"
        val injected = raw.replace("<script>", "$initScript<script>")
        orbWebView.loadDataWithBaseURL("about:blank", injected, "text/html", "utf-8", null)
    }

    private fun applyOrbConfig(next: Z0LiveOrbConfig) {
        orbConfig = next
        val px = dp(next.sizeDp)
        orbFrame.layoutParams = LinearLayout.LayoutParams(px, px)
        pushOrbStageConfig(next)
    }

    private fun pushOrbStageConfig(cfg: Z0LiveOrbConfig) {
        if (!stageLoaded) return
        orbWebView.evaluateJavascript("window.Z0Orb&&window.Z0Orb.setConfig(${cfg.toStageConfigJson()});", null)
    }

    private fun pushOrbStagePhase(snapshot: Z0LiveStatus.Snapshot) {
        if (!stageLoaded) return
        val phase = Z0LiveOrbConfig.mapVoicePhase(snapshot.status, snapshot.active, snapshot.muted, snapshot.error)
        val level = if (phase == "speaking") 0.65f else if (phase == "listening") 0.3f else 0.0f
        orbWebView.evaluateJavascript("window.Z0Orb&&window.Z0Orb.setState('$phase')&&window.Z0Orb.setLevel($level);", null)
        orbFrame.alpha = if (snapshot.muted && snapshot.active) 0.55f else 1.0f
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureIntent(intent, true)
        if (resumed) consumePairing()
        if (resumed && autoStart) {
            autoStart = false
            requestStart(false)
        }
    }

    private fun captureIntent(incoming: Intent, allowStart: Boolean) {
        val internal = incoming.data == null && incoming.action == INTERNAL_ACTION
        // adb/broker fallback: `am start -n app.zer0.z0live/<this> --ez autostart true [--es gesture triple_tap]`.
        val shellStart = BuildConfig.DEBUG && incoming.data == null && incoming.getBooleanExtra("autostart", false)
        val gesture = incoming.getStringExtra("gesture")
        if (shellStart && gesture == "triple_tap") Z0LiveService.end(this)
        if (shellStart && gesture != "triple_tap" && Z0LiveStatus.get().active) Z0LiveService.toggleMute(this)
        autoStart = !Z0LiveStatus.get().active && allowStart &&
            ((internal && incoming.getBooleanExtra(EXTRA_START_NOW, false)) || (shellStart && gesture != "triple_tap"))
        if (incoming.getBooleanExtra(EXTRA_BAD_LINK, false) || incoming.data != null) {
            autoStart = false
            showMessage(R.string.z0live_pair_invalid)
        }
        incoming.data = null
        incoming.replaceExtras(null as Bundle?)
        setIntent(intent(this, false))
    }

    override fun onStart() {
        super.onStart()
        Z0LiveStatus.observe(this)
        Z0LiveOrbConfigReceiver.listener = { cfg -> runOnUiThread { applyOrbConfig(cfg) } }
        val latest = Z0LiveOrbConfigReceiver.load(this)
        if (latest.toStageConfigJson() != orbConfig.toStageConfigJson()) {
            applyOrbConfig(latest)
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        Z0LiveService.noteActivity(this)
        consumePairing()
        if (autoStart) {
            autoStart = false
            requestStart(false)
        } else if (wantsStart && !permissionInFlight) {
            continueStart()
        }
    }

    override fun onPause() {
        Z0LiveService.noteInactive(this)
        resumed = false
        super.onPause()
    }

    override fun onStop() {
        wantsStart = false
        autoStart = false
        Z0LiveOrbConfigReceiver.listener = null
        Z0LiveStatus.remove(this)
        super.onStop() // Dismiss/background is not an End command.
    }

    override fun onDestroy() {
        orbWebView.destroy()
        super.onDestroy()
    }

    override fun onChanged(value: Z0LiveStatus.Snapshot) {
        lastSnapshot = value
        pushOrbStagePhase(value)
        val text = when {
            value.error.isNotBlank() -> value.error
            value.caption.isNotBlank() -> value.caption
            pendingNotice.isNotBlank() -> pendingNotice
            value.active && value.muted -> "Muted · tap orb to unmute"
            value.active && value.status.isNotBlank() -> value.status
            else -> ""
        }
        if (text.isBlank()) {
            captionPill.visibility = View.GONE
        } else {
            captionPill.text = text
            captionPill.visibility = View.VISIBLE
        }
    }

    private fun showOrbMenu() {
        val standbyOn = Z0LiveService.standbyEnabled() || Z0LiveService.gesturesOptedIn(this)
        val pm = getSystemService(PowerManager::class.java)
        val batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(packageName) == true
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += "Configure orb in Elements" to { openElementsOrbConfig() }
        actions += "Cycle orb (${orbConfig.orb} · ${orbConfig.theme})" to { cycleOrbStyleLocally() }
        actions += "Switch default assistant" to { Z0LiveAssistants.openDefaultSetting(this) }
        actions += (if (standbyOn) "Always-on Standby: ON (turn off)" else "Enable always-on Standby") to {
            if (standbyOn) Z0LiveService.off(this) else requestStart(true)
        }
        if (!batteryUnrestricted) {
            actions += getString(R.string.z0live_allow_battery) to { requestIgnoreBatteryOptimizations() }
        }
        actions += "Pair backend" to { showPairingDialog() }
        if (lastSnapshot.active) {
            actions += getString(R.string.z0live_end) to {
                Z0LiveService.end(this)
                finish()
            }
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.z0live_title))
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .show()
    }

    private fun openElementsOrbConfig() {
        val deepLink = Intent(Intent.ACTION_VIEW, Uri.parse("t3code://settings/orb"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        for (pkg in ELEMENTS_PACKAGES) {
            try {
                startActivity(Intent(deepLink).setPackage(pkg))
                finish()
                return
            } catch (_: RuntimeException) {
            }
            val launch = packageManager.getLaunchIntentForPackage(pkg)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (launch != null) {
                try {
                    startActivity(launch)
                    finish()
                    return
                } catch (_: RuntimeException) {
                }
            }
        }
        cycleOrbStyleLocally()
    }

    private fun cycleOrbStyleLocally() {
        val orbs = Z0LiveOrbConfig.VALID_ORBS.toList()
        val nextOrb = orbs[(orbs.indexOf(orbConfig.orb) + 1) % orbs.size]
        val nextTheme = when (nextOrb) {
            "jarvis-orb" -> "jarvis"
            "ice-orb" -> "canvas"
            else -> "talk"
        }
        val next = Z0LiveOrbConfig.normalize(nextOrb, nextTheme, orbConfig.sizeDp, false)
        Z0LiveOrbConfigReceiver.save(this, next)
        applyOrbConfig(next)
    }

    private fun showPairingDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.z0live_pair_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.z0live_pairing)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.z0live_pair_review) { _, _ ->
                val text = input.text.toString()
                try {
                    pendingPairing.offer(text)
                    consumePairing()
                } catch (_: IllegalArgumentException) {
                    showMessage(R.string.z0live_pair_invalid)
                }
            }
            .show()
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:$packageName"))
        try {
            startActivity(intent)
        } catch (_: RuntimeException) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: RuntimeException) {
                showMessage(R.string.z0live_settings_unavailable)
            }
        }
    }

    private fun requestStart(standby: Boolean) {
        val saved = store
        if (!resumed || saved == null) {
            showMessage(R.string.z0live_storage_error)
            return
        }
        if (!standby && Z0LiveStatus.get().active) return
        if (runCatching { saved.pairing() }.getOrNull() == null) {
            showMessage(R.string.z0live_pair_first)
            return
        }
        wantsStart = true
        wantsStandby = standby
        continueStart()
    }

    private fun continueStart() {
        if (!resumed || !wantsStart || permissionInFlight) return
        val missing = buildList {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (missing.isNotEmpty()) {
            permissionInFlight = true
            requestPermissions(missing.toTypedArray(), PERMISSION_REQUEST)
            return
        }
        wantsStart = false
        try {
            if (wantsStandby) Z0LiveService.standby(this) else Z0LiveService.start(this)
            pendingNotice = ""
        } catch (_: RuntimeException) {
            showMessage(R.string.z0live_start_failed)
        }
        wantsStandby = false
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != PERMISSION_REQUEST) return
        permissionInFlight = false
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!mic) {
            wantsStart = false
            showMessage(R.string.z0live_mic_required)
            return
        }
        continueStart()
    }

    private fun consumePairing() {
        if (!resumed || isFinishing || isDestroyed) return
        val value = pendingPairing.take() ?: return
        val saved = store ?: return showMessage(R.string.z0live_storage_error)
        autoStart = false
        wantsStart = false
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.z0live_pair_confirm)
            .setMessage(Uri.parse(value.backendUrl).host.orEmpty())
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.z0live_pair_action) { _, _ ->
                if (Z0LiveStatus.get().active) Z0LiveService.end(this)
                try {
                    saved.pair(value)
                    showMessage(R.string.z0live_pair_saved)
                } catch (_: RuntimeException) {
                    showMessage(R.string.z0live_save_error)
                }
            }
            .show()
    }

    private fun showMessage(message: Int) {
        pendingNotice = getString(message)
        if (::captionPill.isInitialized) {
            captionPill.text = pendingNotice
            captionPill.visibility = View.VISIBLE
        }
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()

    companion object {
        private const val INTERNAL_ACTION = "app.lawnchair.zer0.voice.z0live.OPEN"
        private const val EXTRA_START_NOW = "app.lawnchair.zer0.voice.z0live.START_NOW"
        private const val EXTRA_BAD_LINK = "app.lawnchair.zer0.voice.z0live.BAD_LINK"
        private const val PERMISSION_REQUEST = 301
        private val ELEMENTS_PACKAGES = listOf("com.t3tools.t3code.z0live", "com.t3tools.t3code")
        private val pendingPairing = PendingPairing()

        @JvmStatic
        fun intent(context: Context, startNow: Boolean): Intent = Intent(context, Z0LiveActivity::class.java)
            .setAction(INTERNAL_ACTION).putExtra(EXTRA_START_NOW, startNow).addFlags(Z0LiveLaunch.CALL_FLAGS)
    }
}
