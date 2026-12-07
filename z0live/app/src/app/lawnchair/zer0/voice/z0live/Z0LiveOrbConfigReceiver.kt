package app.lawnchair.zer0.voice.z0live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Receives orb appearance updates from Elements (or Taku OS / CLI agents) via
 * `z0live.action.SET_ORB_CONFIG`. Strict allowlist validation lives in [Z0LiveOrbConfig];
 * this receiver never starts the microphone or opens any UI.
 */
class Z0LiveOrbConfigReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Z0LiveOrbConfig.ACTION_SET_ORB_CONFIG) return
        val current = load(context)
        val rawOrb = intent.getStringExtra(Z0LiveOrbConfig.EXTRA_ORB) ?: current.orb
        val rawTheme = intent.getStringExtra(Z0LiveOrbConfig.EXTRA_THEME) ?: current.theme
        val rawSize = intent.getIntExtra(Z0LiveOrbConfig.EXTRA_SIZE_DP, current.sizeDp)
        val follow = intent.getBooleanExtra(Z0LiveOrbConfig.EXTRA_FOLLOW_APP_THEME, current.followAppTheme)
        val next = Z0LiveOrbConfig.normalize(rawOrb, rawTheme, rawSize, follow)
        save(context, next)
        listener?.invoke(next)
    }

    companion object {
        private const val PREFS = "z0live_orb_config"
        private const val KEY_ORB = "orb"
        private const val KEY_THEME = "theme"
        private const val KEY_SIZE = "size_dp"
        private const val KEY_FOLLOW = "follow_app_theme"
        private const val KEY_POS_X = "pos_x"
        private const val KEY_POS_Y = "pos_y"

        @Volatile
        internal var listener: ((Z0LiveOrbConfig) -> Unit)? = null

        fun load(context: Context): Z0LiveOrbConfig {
            val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return Z0LiveOrbConfig.normalize(
                sp.getString(KEY_ORB, Z0LiveOrbConfig.DEFAULT_ORB),
                sp.getString(KEY_THEME, Z0LiveOrbConfig.DEFAULT_THEME),
                sp.getInt(KEY_SIZE, Z0LiveOrbConfig.DEFAULT_SIZE_DP),
                sp.getBoolean(KEY_FOLLOW, false),
            )
        }

        fun save(context: Context, cfg: Z0LiveOrbConfig) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_ORB, cfg.orb)
                .putString(KEY_THEME, cfg.theme)
                .putInt(KEY_SIZE, cfg.sizeDp)
                .putBoolean(KEY_FOLLOW, cfg.followAppTheme)
                .apply()
        }

        fun loadPosition(context: Context): Pair<Float, Float>? {
            val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!sp.contains(KEY_POS_X) || !sp.contains(KEY_POS_Y)) return null
            return sp.getFloat(KEY_POS_X, 0f) to sp.getFloat(KEY_POS_Y, 0f)
        }

        fun savePosition(context: Context, x: Float, y: Float) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putFloat(KEY_POS_X, x)
                .putFloat(KEY_POS_Y, y)
                .apply()
        }
    }
}
