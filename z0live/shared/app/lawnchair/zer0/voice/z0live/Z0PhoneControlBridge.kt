package app.lawnchair.zer0.voice.z0live

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bridge into the z0-phone-controls control plane (package com.z0.phoneutils).
 *
 * That app owns the accessibility service, the notification listener and the system controls,
 * and exports one tool catalog over a cert-pinned ContentProvider `call` RPC:
 *
 *   call("schemas")           -> {"version":1,"tools":[OpenAI-style function tools]}
 *   call("exec", tool, args)  -> structured JSON result ({"ok":..,"status":..,"say":..})
 *
 * The companion declares those tools beside its own, so z0live sees one unified phone catalog.
 * Every call is checked here first: the provider must belong to com.z0.phoneutils and be signed
 * with the pinned z0-phone-controls key, so a look-alike app can't receive the owner's commands.
 */
object Z0PhoneControlBridge {
    const val PACKAGE = "com.z0.phoneutils"
    const val AUTHORITY = "com.z0.phoneutils.control"
    private val URI: Uri by lazy { Uri.parse("content://$AUTHORITY") }

    /** SHA-256 of the z0-phone-controls signing certificate. */
    private val PINNED_SIGNERS = setOf("f17a1ff44f43955b10d9578ece474172e7d323cd3f90c2cc62df8b1d8bf8f593")

    /**
     * Native tools the control plane supersedes when it is installed: it verifies that they
     * landed (and media_control also has prev/stop). Without the control plane the native
     * Lawnchair versions keep working.
     */
    val SUPERSEDES = setOf("go_home", "open_app", "media_control")

    private const val TTL_MS = 30_000L

    @Volatile
    private var cache: Pair<Long, JSONArray?> = 0L to null

    @Volatile
    private var signerOverride: Set<String>? = null

    /** Tests only: pin a different signer set. */
    @JvmStatic
    fun pinForTest(signers: Set<String>?) {
        signerOverride = signers
        cache = 0L to null
    }

    @JvmStatic
    fun invalidate() {
        cache = 0L to null
    }

    /** Tool schemas from the control plane, or an empty array when it is absent or untrusted. */
    @JvmStatic
    fun schemas(context: Context): JSONArray {
        val (stamp, tools) = cache
        if (tools != null && now() - stamp < TTL_MS) return tools
        val fresh = try {
            if (!trusted(context)) JSONArray()
            else {
                val raw = context.contentResolver.call(URI, "schemas", null, null)?.getString("result")
                val parsed = JSONObject(raw ?: "{}")
                require(parsed.optInt("version") >= 1) { "unknown catalog version" }
                val out = JSONArray()
                val list = parsed.optJSONArray("tools") ?: JSONArray()
                for (i in 0 until list.length()) {
                    val tool = list.getJSONObject(i)
                    if (!validName(tool.optString("name")) || tool.optJSONObject("parameters") == null) continue
                    // Realtime session tools accept exactly these keys; x-z0-lane stays on the phone.
                    out.put(JSONObject()
                        .put("type", "function")
                        .put("name", tool.getString("name"))
                        .put("description", tool.optString("description"))
                        .put("parameters", tool.getJSONObject("parameters")))
                }
                out
            }
        } catch (e: RuntimeException) {
            JSONArray()
        } catch (e: org.json.JSONException) {
            JSONArray()
        }
        cache = now() to fresh
        return fresh
    }

    private fun now(): Long = System.nanoTime() / 1_000_000

    @JvmStatic
    fun names(context: Context): Set<String> {
        val tools = schemas(context)
        return (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }.toSet()
    }

    @JvmStatic
    fun handles(context: Context, name: String): Boolean = name in names(context)

    /** Blocking binder call; never on the main thread. Always returns a structured result. */
    @JvmStatic
    fun execute(context: Context, name: String, args: JSONObject): JSONObject = try {
        require(trusted(context)) { "z0 phone controls are not installed or not trusted" }
        val extras = Bundle().apply { putString("args", args.toString()) }
        val raw = context.contentResolver.call(URI, "exec", name, extras)?.getString("result")
            ?: throw IllegalStateException("no result")
        JSONObject(raw)
    } catch (e: SecurityException) {
        invalidate()
        fail("untrusted", e)
    } catch (e: IllegalArgumentException) {
        invalidate()
        fail("unavailable", e)
    } catch (e: RuntimeException) {
        invalidate()
        fail("failed", e)
    } catch (e: org.json.JSONException) {
        fail("failed", e)
    }

    private fun fail(status: String, e: Exception) = JSONObject()
        .put("ok", false)
        .put("status", status)
        .put("error", (e.message ?: e.javaClass.simpleName).take(200))

    private fun validName(name: String) = Regex("[a-z][a-z0-9_]{1,63}").matches(name)

    /** The provider must be com.z0.phoneutils's and signed by the pinned key. */
    @JvmStatic
    fun trusted(context: Context): Boolean = try {
        val pm = context.packageManager
        val info = pm.resolveContentProvider(AUTHORITY, 0)
        val pins = signerOverride ?: PINNED_SIGNERS
        info != null && info.packageName == PACKAGE && certSha256(pm, PACKAGE).any { it in pins }
    } catch (e: RuntimeException) {
        false
    }

    @JvmStatic
    fun certSha256(pm: PackageManager, pkg: String): List<String> = try {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        val signing = info.signingInfo ?: return emptyList()
        val certs = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        certs.orEmpty().map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    } catch (e: PackageManager.NameNotFoundException) {
        emptyList()
    }
}
