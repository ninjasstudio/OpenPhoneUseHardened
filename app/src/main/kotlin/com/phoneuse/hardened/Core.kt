package com.phoneuse.hardened

import android.app.Application
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

internal fun json(vararg fields: Pair<String, Any?>) = JSONObject().apply {
    for ((key, value) in fields) put(key, value)
}

internal fun JSONArray.strings() = List(length()) { getString(it) }
internal val routes = listOf("OPENAI", "GEMINI")

class PhoneUse : Application() {
    override fun onCreate() {
        super.onCreate()
        Core.initialize(getSharedPreferences("history", MODE_PRIVATE))
    }
}

internal object Core {
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()
    private lateinit var prefs: SharedPreferences
    private const val HISTORY = "history.v1"
    private val changes = setOf("Begin", "Finish", "Cancel", "Block", "CheckTap", "Tapped", "Remember", "Clear")
    var listener: (() -> Unit)? = null
    var saving = false
        private set
    var warning = ""
        private set

    fun initialize(storage: SharedPreferences) {
        prefs = storage
        saving = prefs.getBoolean("enabled", false)
        if (!saving) return
        val sealed = prefs.getString("data", null) ?: return
        try {
            call("Restore", "data" to Vault.open(HISTORY, sealed))
        } catch (_: Exception) {
            saving = false
            warning = "Saved history unavailable. Clear history to discard the unreadable copy."
        }
    }

    // Serialize writes so an older snapshot can never overwrite a clear or disable.
    @Synchronized fun persist(enabled: Boolean) {
        saving = enabled
        warning = ""
        save()
    }

    private fun save(clear: Boolean = false) {
        val enabled = saving
        writer.execute {
            try {
                val data = if (!enabled || clear) null else Vault.seal(HISTORY, call("Export").getString("data"))
                check(prefs.edit().putBoolean("enabled", enabled).putString("data", data).commit())
            } catch (_: Exception) {
                main.post {
                    warning = "History storage failed. Changes may be lost or old data retained."
                    listener?.invoke()
                }
            }
        }
    }

    // Coalesce partial captions. Persist the final transcript on Cancel, never media or SDP.
    private val captions = Runnable { listener?.invoke() }

    fun call(op: String, vararg fields: Pair<String, Any?>): JSONObject {
        val request = json(*fields).put("op", op).toString().toByteArray()
        val reply = JSONObject(String(Native.dispatch(request), Charsets.UTF_8))
        if (op == "LiveEvent" && !main.hasCallbacks(captions)) main.postDelayed(captions, 250)
        if (op in changes) {
            synchronized(this) {
                if (saving || op == "Clear") save(op == "Clear")
            }
            main.post { listener?.invoke() }
        }
        check(!reply.has("error")) { reply.getString("error") }
        return reply
    }

    fun start(plan: JSONObject) = call("Start", "plan" to plan, "now" to SystemClock.elapsedRealtime()).getLong("run")
}
