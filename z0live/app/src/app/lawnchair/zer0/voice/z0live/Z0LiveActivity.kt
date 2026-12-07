package app.lawnchair.zer0.voice.z0live

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Standalone z0live companion controls: live session controls, always-on assistant readiness
 * (Default Assistant role, Standby, battery/Freecess exemption), assistant switcher, and pairing.
 * Preserves all security contracts: FLAG_SECURE, validated single-use pairing with confirmation,
 * excluded from Recents, and only a resumed, permission-granted Activity may start the microphone.
 */
class Z0LiveActivity : Activity(), Z0LiveStatus.Observer {
    private var store: Z0LiveStore? = null
    private var resumed = false
    private var autoStart = false
    private var wantsStart = false
    private var wantsStandby = false
    private var permissionInFlight = false
    private var lastSnapshot: Z0LiveStatus.Snapshot = Z0LiveStatus.get()

    private lateinit var status: TextView
    private lateinit var backendLabel: TextView
    private lateinit var start: TextView
    private lateinit var mute: TextView
    private lateinit var end: TextView
    private lateinit var standbyOnBtn: TextView
    private lateinit var standbyOffBtn: TextView
    private lateinit var readinessText: TextView
    private lateinit var defaultAssistantBtn: TextView
    private lateinit var batteryBtn: TextView
    private lateinit var activeAssistantLabel: TextView
    private lateinit var otherAssistantsContainer: LinearLayout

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        store = runCatching { Z0LiveStore(this) }.getOrNull()

        val scroll = ScrollView(this).apply {
            setBackgroundColor(0xFF0B0D12.toInt())
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(44), dp(20), dp(32))
        }

        root.addView(TextView(this).apply {
            text = getString(R.string.z0live_title)
            setTextColor(0xFFF9FAFB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.DEFAULT_BOLD
        })
        backendLabel = TextView(this).apply {
            setTextColor(0xFF9CA3AF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(4), 0, dp(18))
        }
        root.addView(backendLabel)

        // --- 1. Voice Session Card ---
        val sessionCard = makeCard()
        sessionCard.addView(sectionTitle(getString(R.string.z0live_voice)))
        status = TextView(this).apply {
            setTextColor(0xFFE5E7EB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(8), 0, dp(14))
        }
        sessionCard.addView(status)

        val callRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        start = pillButton(getString(R.string.z0live_start), 0xFF38BDF8.toInt(), 0xFF05131B.toInt()) {
            requestStart(false)
        }
        mute = pillButton(getString(R.string.z0live_mute), 0xFF1F2430.toInt(), 0xFFE5E7EB.toInt()) {
            Z0LiveService.toggleMute(this)
        }
        end = pillButton(getString(R.string.z0live_end), 0xFF3B1D24.toInt(), 0xFFFCA5A5.toInt()) {
            Z0LiveService.end(this)
        }
        callRow.addView(start, weightedLp(endMarginDp = 8))
        callRow.addView(mute, weightedLp(endMarginDp = 8))
        callRow.addView(end, weightedLp(endMarginDp = 0))
        sessionCard.addView(callRow)
        root.addView(sessionCard, cardLp())

        // --- 2. Always-On Assistant Card ---
        val alwaysOnCard = makeCard()
        alwaysOnCard.addView(sectionTitle(getString(R.string.z0live_always_on_heading)))
        readinessText = TextView(this).apply {
            setTextColor(0xFFE5E7EB.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(dp(5).toFloat(), 1f)
            setPadding(0, dp(8), 0, dp(12))
        }
        alwaysOnCard.addView(readinessText)

        val standbyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        standbyOnBtn = pillButton(getString(R.string.z0live_standby_on), 0xFF818CF8.toInt(), 0xFF0B0A1F.toInt()) {
            requestStart(true)
        }
        standbyOffBtn = pillButton(getString(R.string.z0live_standby_off), 0xFF1F2430.toInt(), 0xFFE5E7EB.toInt()) {
            Z0LiveService.off(this@Z0LiveActivity)
            refreshReadiness()
        }
        standbyRow.addView(standbyOnBtn, weightedLp(endMarginDp = 8))
        standbyRow.addView(standbyOffBtn, weightedLp(endMarginDp = 0))
        alwaysOnCard.addView(standbyRow)

        batteryBtn = pillButton(getString(R.string.z0live_allow_battery), 0xFF2B2416.toInt(), 0xFFFCD34D.toInt()) {
            requestIgnoreBatteryOptimizations()
        }
        alwaysOnCard.addView(batteryBtn, stackedBtnLp())
        root.addView(alwaysOnCard, cardLp())

        // --- 3. Switch Default Assistant Card ---
        val switcherCard = makeCard()
        switcherCard.addView(sectionTitle(getString(R.string.z0live_other_assistants)))
        activeAssistantLabel = TextView(this).apply {
            setTextColor(0xFF9CA3AF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(6), 0, dp(12))
        }
        switcherCard.addView(activeAssistantLabel)

        defaultAssistantBtn = pillButton(
            getString(R.string.z0live_default_assistant),
            0xFF1F2937.toInt(),
            0xFF38BDF8.toInt(),
        ) {
            Z0LiveAssistants.openDefaultSetting(this)
        }
        switcherCard.addView(defaultAssistantBtn)

        otherAssistantsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        switcherCard.addView(otherAssistantsContainer)
        root.addView(switcherCard, cardLp())

        // --- 4. Pairing Card ---
        val pairCard = makeCard()
        pairCard.addView(sectionTitle(getString(R.string.z0live_pairing)))
        val link = EditText(this).apply {
            hint = getString(R.string.z0live_pair_hint)
            setHintTextColor(0xFF6B7280.toInt())
            setTextColor(0xFFF3F4F6.toInt())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = pillBg(0xFF0E1118.toInt(), strokeColor = 0xFF262D3D.toInt())
        }
        pairCard.addView(link, stackedBtnLp())
        pairCard.addView(
            pillButton(getString(R.string.z0live_pair_review), 0xFF1F2430.toInt(), 0xFFE5E7EB.toInt()) {
                val text = link.text.toString()
                link.setText("")
                try {
                    pendingPairing.offer(text)
                    consumePairing()
                } catch (_: IllegalArgumentException) {
                    showMessage(R.string.z0live_pair_invalid)
                }
            },
            stackedBtnLp(),
        )
        root.addView(pairCard, cardLp())

        scroll.addView(root)
        setContentView(scroll)
        captureIntent(intent, savedInstanceState == null)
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
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        Z0LiveService.noteActivity(this)
        refreshReadiness()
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
        Z0LiveStatus.remove(this)
        super.onStop() // Dismiss/background is not an End command.
    }

    override fun onChanged(value: Z0LiveStatus.Snapshot) {
        lastSnapshot = value
        val text = listOf(value.status, value.caption, value.error).filter { it.isNotBlank() }.joinToString("\n")
        status.text = text.ifEmpty { getString(R.string.z0live_ready) }
        setButtonEnabled(start, !value.active)
        setButtonEnabled(mute, value.active)
        setButtonEnabled(end, value.active)
        mute.text = getString(if (value.muted) R.string.z0live_unmute else R.string.z0live_mute)
        refreshReadiness()
    }

    private fun refreshReadiness() {
        val pairing = runCatching { store?.pairing() }.getOrNull()
        val host = pairing?.let { Uri.parse(it.backendUrl).host }.orEmpty()
        backendLabel.text = if (host.isNotEmpty()) {
            getString(R.string.z0live_paired_backend, host)
        } else {
            getString(R.string.z0live_pair_first)
        }

        val isDefault = Z0LiveAssistantService.isDefaultAssistant(this)
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val optedIn = Z0LiveService.gesturesOptedIn(this)
        val standbyLive = Z0LiveService.standbyEnabled()
        val pm = getSystemService(PowerManager::class.java)
        val batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(packageName) == true

        readinessText.text = buildString {
            append(if (isDefault) "✓  Default Assistant: z0live\n" else "✗  Default Assistant: not z0live\n")
            append(
                when {
                    standbyLive -> "✓  Always-on Standby: active\n"
                    optedIn -> "●  Always-on Standby: armed (resumes on gesture)\n"
                    else -> "○  Always-on Standby: off\n"
                },
            )
            append(if (batteryUnrestricted) "✓  Battery / Freecess: unrestricted\n" else "✗  Battery / Freecess: restricted\n")
            append(if (hasMic) "✓  Microphone: granted" else "✗  Microphone: required")
        }

        batteryBtn.visibility = if (batteryUnrestricted) View.GONE else View.VISIBLE
        defaultAssistantBtn.text = getString(
            if (isDefault) R.string.z0live_default_assistant else R.string.z0live_set_default_assistant,
        )

        val currentPkg = Z0LiveAssistants.currentDefaultPackage(this)
        val currentName = currentPkg?.let { Z0LiveAssistants.labelForPackage(this, it) } ?: "None"
        activeAssistantLabel.text = "Current system default: $currentName"

        otherAssistantsContainer.removeAllViews()
        for (other in Z0LiveAssistants.others(this)) {
            val chip = pillButton(other.label, 0xFF1C212D.toInt(), 0xFFE5E7EB.toInt()) {
                if (lastSnapshot.active) {
                    wantsStart = false
                    autoStart = false
                    Z0LiveService.end(this@Z0LiveActivity)
                }
                if (Z0LiveAssistants.open(this@Z0LiveActivity, other.pkg)) {
                    finish()
                } else {
                    showMessage(R.string.z0live_assistant_failed)
                }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(6) }
            otherAssistantsContainer.addView(chip, lp)
        }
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
            refreshReadiness()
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
        continueStart() // Notifications are optional; the call still starts without them.
    }

    private fun consumePairing() {
        if (!resumed || isFinishing || isDestroyed) return
        val value = pendingPairing.take() ?: return
        val saved = store ?: return showMessage(R.string.z0live_storage_error)
        autoStart = false
        wantsStart = false
        AlertDialog.Builder(this)
            .setTitle(R.string.z0live_pair_confirm)
            .setMessage(Uri.parse(value.backendUrl).host.orEmpty())
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.z0live_pair_action) { _, _ ->
                if (Z0LiveStatus.get().active) Z0LiveService.end(this)
                try {
                    saved.pair(value)
                    showMessage(R.string.z0live_pair_saved)
                    refreshReadiness()
                } catch (_: RuntimeException) {
                    showMessage(R.string.z0live_save_error)
                }
            }
            .show()
    }

    private fun showMessage(message: Int) {
        if (::status.isInitialized) status.text = getString(message)
    }

    private fun makeCard() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = pillBg(0xFF151922.toInt(), radiusDp = 16, strokeColor = 0xFF262D3D.toInt())
    }

    private fun sectionTitle(label: String) = TextView(this).apply {
        text = label
        setTextColor(0xFFF3F4F6.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.DEFAULT_BOLD
    }

    private fun pillButton(label: String, bgColor: Int, fgColor: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(fgColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(11), dp(12), dp(11))
        background = pillBg(bgColor)
        setOnClickListener { onClick() }
    }

    private fun setButtonEnabled(view: TextView, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else 0.42f
    }

    private fun pillBg(color: Int, radiusDp: Int = 12, strokeColor: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != 0) setStroke(dp(1), strokeColor)
    }

    private fun cardLp() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { bottomMargin = dp(14) }

    private fun stackedBtnLp() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(8) }

    private fun weightedLp(endMarginDp: Int) = LinearLayout.LayoutParams(
        0,
        LinearLayout.LayoutParams.WRAP_CONTENT,
        1f,
    ).apply { marginEnd = dp(endMarginDp) }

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
        private val pendingPairing = PendingPairing()

        @JvmStatic
        fun intent(context: Context, startNow: Boolean): Intent = Intent(context, Z0LiveActivity::class.java)
            .setAction(INTERNAL_ACTION).putExtra(EXTRA_START_NOW, startNow).addFlags(Z0LiveLaunch.CALL_FLAGS)
    }
}
