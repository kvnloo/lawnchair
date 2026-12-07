package app.lawnchair.zer0.voice.z0live

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Other voice assistants on the phone, for when the owner wants something other than z0live for a moment
 * or wants to switch the system Default Digital Assistant. Discovers both VoiceInteractionService holders
 * and ACTION_ASSIST activities (Google/Gemini, ChatGPT, Claude, Bixby, Hermes, ...).
 */
object Z0LiveAssistants {
    private const val ACTION_VOICE_INTERACTION_SERVICE = "android.service.voice.VoiceInteractionService"

    data class Assistant(val pkg: String, val label: String)

    fun currentDefaultPackage(context: Context): String? {
        val resolver = context.contentResolver
        val raw = Settings.Secure.getString(resolver, "assistant")
            ?.takeIf { it.isNotBlank() }
            ?: Settings.Secure.getString(resolver, "voice_interaction_service")
                ?.takeIf { it.isNotBlank() }
            ?: return null
        return ComponentName.unflattenFromString(raw.trim())?.packageName
    }

    fun labelForPackage(context: Context, pkg: String): String = when (pkg) {
        "app.zer0.z0live" -> "z0live"
        "com.google.android.googlequicksearchbox" -> "Google / Gemini"
        "com.openai.chatgpt" -> "ChatGPT"
        "com.anthropic.claude" -> "Claude"
        "io.github.kvnloo.z0agent" -> "Hermes"
        else -> try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    fun others(context: Context): List<Assistant> {
        val pm = context.packageManager
        val byPkg = LinkedHashMap<String, Assistant>()
        for (ri in pm.queryIntentServices(Intent(ACTION_VOICE_INTERACTION_SERVICE), 0)) {
            val pkg = ri.serviceInfo?.packageName ?: continue
            if (pkg != context.packageName && !byPkg.containsKey(pkg)) {
                byPkg[pkg] = Assistant(pkg, labelForPackage(context, pkg))
            }
        }
        for (ri in pm.queryIntentActivities(Intent(Intent.ACTION_ASSIST), 0)) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg != context.packageName && !byPkg.containsKey(pkg)) {
                byPkg[pkg] = Assistant(pkg, labelForPackage(context, pkg))
            }
        }
        return byPkg.values.sortedBy {
            when (it.pkg) {
                "com.google.android.googlequicksearchbox" -> "01"
                "com.openai.chatgpt" -> "02"
                "com.anthropic.claude" -> "03"
                else -> "10_${it.label.lowercase()}"
            }
        }
    }

    /** Opens [pkg]'s assistant. False when the app is gone or refuses the request. */
    fun open(context: Context, pkg: String): Boolean {
        val assist = Intent(Intent.ACTION_ASSIST).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(assist)
            return true
        } catch (_: RuntimeException) {
        }
        val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return false
        return try {
            context.startActivity(launch)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    /** Android's own "digital assistant app" setting, to change the default for good. */
    fun openDefaultSetting(context: Context) {
        val intents = listOf(
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        )
        for (i in intents) {
            try {
                context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: RuntimeException) {
            }
        }
    }
}
