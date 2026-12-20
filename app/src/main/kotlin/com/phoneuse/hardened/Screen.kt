package com.phoneuse.hardened

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.os.*
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

class Screen : AccessibilityService() {
    internal class Snapshot(val owner: String, val window: Int) {
        val time = SystemClock.elapsedRealtime()
        val labels = mutableListOf<String>()
        private val nodes = mutableListOf<AccessibilityNodeInfo>()
        private var budget = 200
        fun data() = json("owner" to owner, "window" to window, "labels" to JSONArray(labels))

        fun collect(node: AccessibilityNodeInfo, depth: Int = 0) {
            check(--budget > 0 && depth <= 16)
            if (node.isPassword || node.isEditable || node.packageName?.toString() != owner) return
            val text = node.text ?: node.contentDescription
            if (node.isVisibleToUser && node.isClickable && node.isEnabled && text != null &&
                text.length in 1..80 && !Regex("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]").containsMatchIn(text)) {
                labels.add(text.toString())
                nodes.add(node)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, depth + 1) }
        }

        fun tap(index: Int) = nodes[index].performAction(AccessibilityNodeInfo.ACTION_CLICK)
        fun discardNodes() = nodes.clear()
    }

    companion object {
        private var connected: Screen? = null
        private var active: Agent? = null
        internal var preview: Snapshot? = null
        internal var armed: Pair<Snapshot, String>? = null

        internal fun start(plan: JSONObject, key: String) {
            stop()
            armed = null
            val agent = Agent(checkNotNull(connected), Provider(plan), key)
            active = agent
            agent.start()
        }

        internal fun stop(): Boolean {
            val agent = active ?: return false
            active = null
            agent.cancel()
            return true
        }
    }

    private fun capture(): Snapshot {
        val lock = getSystemService(KeyguardManager::class.java)
        check(!lock.isDeviceLocked && !lock.isKeyguardLocked && getSystemService(PowerManager::class.java).isInteractive)
        val root = checkNotNull(rootInActiveWindow)
        val owner = checkNotNull(root.packageName).toString()
        check(owner != packageName)
        return Snapshot(owner, root.windowId).apply { collect(root) }
    }

    private val shortcut = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) {
            if (stop()) return
            val pending = armed
            armed = null
            preview = null
            try {
                val current = capture()
                if (pending == null) {
                    current.discardNodes()
                    preview = current
                    startActivity(Intent(this@Screen, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    val (before, label) = pending
                    val result = Core.call("Manual", "before" to before.data(), "current" to current.data(),
                        "label" to label, "elapsed" to (current.time - before.time))
                    check(current.tap(result.getInt("index")))
                }
            } catch (_: Exception) {
                Toast.makeText(this@Screen, "Cancelled. Review the target screen again.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onServiceConnected() {
        connected = this
        accessibilityButtonController.registerAccessibilityButtonCallback(shortcut)
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { stop(); armed = null }
    override fun onDestroy() {
        stop()
        connected = null
        preview = null
        armed = null
        accessibilityButtonController.unregisterAccessibilityButtonCallback(shortcut)
        super.onDestroy()
    }

    private class Agent(val service: Screen, val provider: Provider, val key: String) {
        private val handler = Handler(Looper.getMainLooper())
        private var taps = 0

        fun start() {
            handler.postDelayed({ step() }, 1500)
            handler.postDelayed({ finish() }, 180000)
        }

        private fun finish() { if (active === this) stop() }
        fun cancel() {
            handler.removeCallbacksAndMessages(null)
            provider.cancel()
            Toast.makeText(service, "Stopped after $taps taps", Toast.LENGTH_SHORT).show()
        }

        private fun step() {
            if (active !== this) return
            val before = try { service.capture().data() } catch (_: Exception) { finish(); return }
            Thread {
                val result = try { provider.send(key, before) } catch (_: Exception) { null }
                handler.post {
                    if (active !== this) return@post
                    if (result == null || result.getBoolean("done")) finish() else applyChoice()
                }
            }.start()
        }

        private fun applyChoice() {
            try {
                val current = service.capture()
                val choice = Core.call("CheckTap", "run" to provider.run, "screen" to current.data(),
                    "now" to SystemClock.elapsedRealtime())
                val success = current.tap(choice.getInt("index"))
                if (success) taps++
                val result = Core.call("Tapped", "run" to provider.run, "success" to success)
                if (result.getBoolean("done")) finish() else handler.postDelayed({ step() }, 1500)
            } catch (_: Exception) { finish() }
        }
    }
}
