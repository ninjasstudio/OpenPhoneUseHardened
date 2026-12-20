package com.phoneuse.hardened

import android.Manifest
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.SystemClock
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.text.*
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {
    private val ink = Color.rgb(21, 40, 57)
    private val teal = Color.rgb(0, 100, 96)
    private lateinit var pages: ViewFlipper
    private lateinit var tabs: LinearLayout
    private lateinit var prompt: EditText
    private lateinit var labels: EditText
    private lateinit var mode: Spinner
    private lateinit var target: TextView
    private lateinit var reply: TextView
    private lateinit var controls: LinearLayout
    private lateinit var routines: TextView
    private lateinit var activityLog: TextView
    private lateinit var search: EditText
    private lateinit var results: LinearLayout
    private lateinit var recent: LinearLayout
    private lateinit var retention: TextView
    private lateinit var stop: Button
    private lateinit var liveStatus: TextView
    private lateinit var endLive: Button
    private var owner = ""
    private class Consent(val key: String, val share: Boolean, val at: Long)
    private var consent: Consent? = null
    private var granted: Intent? = null
    private var ready = false
    private var current: Provider? = null
    private var dialog: AlertDialog? = null
    private var detailId: Long? = null
    private var detailText: TextView? = null

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun page(): LinearLayout {
        val body = column().apply { setPadding(dp(18), dp(8), dp(18), dp(32)) }
        pages.addView(ScrollView(this).apply { addView(body) })
        return body
    }

    private fun LinearLayout.label(value: String, size: Int = 15) = TextView(this@MainActivity).also {
        it.text = value
        it.textSize = size.toFloat()
        it.setTextColor(ink)
        if (size >= 18) it.setTypeface(null, Typeface.BOLD)
        it.setPadding(0, dp(8), 0, dp(6))
        addView(it)
    }

    private fun LinearLayout.button(title: String, action: () -> Unit) = Button(this@MainActivity).also {
        it.text = title
        it.isAllCaps = false
        it.setTextColor(teal)
        it.filterTouchesWhenObscured = true
        it.setOnClickListener { action() }
        addView(it)
    }

    private fun input(title: String, limit: Int, password: Boolean = false) = EditText(this).apply {
        hint = title
        inputType = InputType.TYPE_CLASS_TEXT or if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        filters = arrayOf(InputFilter.LengthFilter(limit))
        isSaveEnabled = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val root = column()
        root.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        root.setOnApplyWindowInsetsListener { v, insets ->
            val edges = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(edges.left, edges.top, edges.right, edges.bottom)
            insets
        }
        tabs = LinearLayout(this)
        root.addView(tabs)
        listOf("Run", "History", "Tasks").forEachIndexed { index, name ->
            tabs.button(name) { showPage(index) }.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        endLive = root.button("End live call") { LiveService.stop() }
        endLive.visibility = View.GONE
        stop = root.button("Stop current request") { stopRequest() }
        stop.visibility = View.GONE
        pages = ViewFlipper(this)
        root.addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        buildRun(page())
        buildHistory(page())
        buildTasks(page())
        setContentView(root)
        showPage(0)
    }

    private fun showPage(index: Int) {
        pages.displayedChild = index
        for (i in 0..2) {
            val tab = tabs.getChildAt(i) as Button
            tab.isSelected = i == index
            tab.setBackgroundColor(if (i == index) teal else Color.WHITE)
            tab.setTextColor(if (i == index) Color.WHITE else teal)
        }
        refresh()
    }

    private fun buildRun(body: LinearLayout) = with(body) {
        label("OpenPhoneUse", 26)
        label("Live voice · GPT-Live + Astra", 18)
        val liveButtons = LinearLayout(context)
        liveButtons.button("Voice only") { reviewLive(false) }.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        liveButtons.button("Voice + screen") { reviewLive(true) }.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        addView(liveButtons)
        liveStatus = label("", 14)
        label("Text tasks", 18)
        prompt = input("What would you like to do?", 8000).apply { minLines = 3 }
        addView(prompt)
        mode = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                arrayOf("Ask once", "Autonomous phone task", "Background · hourly", "Background · daily"))
        }
        addView(mode)
        target = label("For phone tasks, capture a target with the accessibility shortcut.")
        labels = input("Allowed tap labels, one per line", 2000)
        addView(labels)
        val help = label("Separate up to 8 prompts with --- on its own line. Each step receives the previous reply.")
        mode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>, v: View?, i: Int, id: Long) {
                target.visibility = if (i == 1) View.VISIBLE else View.GONE
                labels.visibility = target.visibility
                help.visibility = if (i >= 2) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(p: AdapterView<*>) {}
        }
        for (route in listOf("ASTRA") + routes) {
            val model = Core.call("Info", "route" to route).getString("model")
            button("Review · $model") { review(route) }
        }
        reply = label("", 16)
        label("Phone controls", 19)
        label("Optional access can read screens and tap controls. Assign the accessibility shortcut and use it in a non-sensitive app. Never approve private or consequential actions.")
        button("Accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        controls = column()
        addView(controls)
    }

    private fun buildTasks(body: LinearLayout) = with(body) {
        label("Scheduled tasks", 24)
        routines = label("")
        for (route in routes) {
            button("Latest result · $route") { message("Untrusted output", Routine.latest(context, route)) }
            button("Delete routine and result · $route") { Routine.cancel(context, route); refresh() }
            addView(CheckBox(context).apply {
                text = "Block $route and delete its routine"
                isChecked = Core.call("Info", "route" to route).getBoolean("blocked")
                isSaveEnabled = false
                filterTouchesWhenObscured = true
                setOnCheckedChangeListener { _, value ->
                    stopRequest()
                    if (route == "OPENAI" && LiveService.running) LiveService.stop()
                    Core.call("Block", "route" to route, "value" to value)
                    if (value) { Screen.stop(); Routine.cancel(context, route) }
                    refresh()
                }
            })
        }
        button("Stop all runs, delete schedules and clear") {
            stopRequest()
            if (LiveService.running) LiveService.stop()
            Screen.stop()
            Screen.armed = null
            Screen.preview = null
            for (route in routes) Routine.cancel(context, route)
            owner = ""
            target.text = "No target selected"
            controls.removeAllViews()
            labels.setText("")
            prompt.setText("")
            reply.text = ""
            clearHistory()
        }
        label("Network activity · this session", 19)
        activityLog = label("")
    }

    private fun buildHistory(body: LinearLayout) = with(body) {
        label("Request history", 24)
        search = input("Search prompts, replies and actions", 128).apply {
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setOnEditorActionListener { _, _, _ ->
                Core.call("Remember", "query" to text.toString())
                true
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun afterTextChanged(s: Editable?) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderHistory() }
            })
        }
        addView(search)
        recent = LinearLayout(context)
        addView(HorizontalScrollView(context).apply { addView(recent) })
        addView(CheckBox(context).apply {
            text = "Save history encrypted on this device"
            isChecked = Core.saving
            isSaveEnabled = false
            filterTouchesWhenObscured = true
            setOnCheckedChangeListener { _, enabled -> Core.persist(enabled); renderHistory() }
        })
        retention = label("", 14)
        button("Clear calls and searches") {
            show(AlertDialog.Builder(context).setTitle("Clear history?")
                .setMessage("Remove all calls and searches, including any encrypted copy. Scheduled results stay under Tasks.")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear") { _, _ -> clearHistory() })
        }
        results = column()
        addView(results)
    }

    private fun clearHistory() {
        Core.call("Clear")
        search.setText("")
        reply.text = ""
        refresh()
    }

    private fun renderHistory() {
        val query = search.text.toString()
        val data = Core.call("List", "query" to query)
        retention.text = Core.warning.ifEmpty {
            (if (Core.saving) "Saved locally. Turn off to delete the saved copy." else "This session only.") +
                " Up to 50 calls and 10 searches. Press Search to remember a query."
        }
        recent.removeAllViews()
        if (query.isNotEmpty()) recent.button("Reset") { search.setText("") }
        for (term in data.getJSONArray("searches").strings()) {
            recent.button(term) { search.setText(term); search.setSelection(term.length) }
        }
        results.removeAllViews()
        val items = data.getJSONArray("items")
        if (items.length() == 0) results.label(if (query.isBlank()) "No requests yet" else "No matches")
        for (i in 0 until items.length()) {
            val row = items.getJSONObject(i)
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(row.getLong("time")))
            val title = "$time  ·  " + row.getString("model") + "  ·  " + row.getString("mode") + " #" + row.getInt("step")
            results.label(title, 14)
            val status = listOf(row.getString("status"), row.getString("action")).filter { it.isNotEmpty() }.joinToString(" · ")
            val summary = row.getString("prompt").replace('\n', ' ') + "\n" + row.getString("answer").replace('\n', ' ')
            results.button("$status\n$summary") { detail(row.getLong("id")) }.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                maxLines = 5
                ellipsize = TextUtils.TruncateAt.END
            }
        }
        detailId?.let { id -> detailText?.text = description(id) }
    }

    private fun description(id: Long): String {
        val item = Core.call("Detail", "id" to id).optJSONObject("item") ?: return "Call no longer in history"
        return listOf(item.getString("status"), item.getString("action"), "Prompt", item.getString("prompt"),
            "Provider response · verify before acting", item.getString("answer")).filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    private fun detail(id: Long) {
        detailId = id
        val text = column()
        detailText = text.label(description(id)).apply { setPadding(dp(20), dp(12), dp(20), dp(12)) }
        show(AlertDialog.Builder(this).setTitle("Call details")
            .setView(ScrollView(this).apply { addView(text) }).setNegativeButton("Close", null))
    }

    private fun message(title: String, value: String) =
        show(AlertDialog.Builder(this).setTitle(title).setMessage(value).setNegativeButton("Close", null))

    private fun show(builder: AlertDialog.Builder, cleanup: () -> Unit = {}) {
        val d = builder.create()
        dialog = d
        d.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        d.setOnDismissListener {
            cleanup()
            if (dialog === d) { dialog = null; detailText = null; detailId = null }
        }
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE)?.filterTouchesWhenObscured = true
    }

    private fun reviewLive(share: Boolean) {
        if (LiveService.running || current != null || consent != null) {
            liveStatus.text = "End the current call first."
            return
        }
        val review = try { Core.call("Review", "plan" to LiveService.plan(share)) }
            catch (_: Exception) { liveStatus.text = "OpenAI is blocked under Tasks."; return }
        val scope = if (share) "Microphone audio and Android’s selected screen or app go to OpenAI. Choose a single app when available. Hide notifications and private content."
            else "Only microphone audio goes to OpenAI. Screen sharing is off."
        val storage = if (Core.saving) "Transcripts are saved encrypted on this device." else "Transcripts stay in memory."
        val key = input("Your OpenAI API key", 512, true)
        show(AlertDialog.Builder(this).setTitle(if (share) "Share voice and screen?" else "Start a voice call?")
            .setMessage(review.getString("url") + "\nGPT-Live 1.2 can delegate to GPT-6.3 Astra. AI-generated voice.\n\n" +
                scope + " No automatic taps. $storage\n\nThe call can continue outside the app for up to 5 minutes. Usage charges apply. Stop from the notification or here.")
            .setView(key).setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                val value = key.text.toString()
                key.setText("")
                if (!value.matches(Regex("[!-~]{1,512}"))) {
                    liveStatus.text = "Enter a valid OpenAI API key."
                    return@setPositiveButton
                }
                consent = Consent(value, share, SystemClock.elapsedRealtime())
                val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
                val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isEmpty()) permissionGranted() else requestPermissions(missing.toTypedArray(), 70)
            }) { key.setText("") }
    }

    private fun decline(reason: String) {
        consent = null
        granted = null
        ready = false
        liveStatus.text = reason
    }

    private fun permissionGranted() {
        val approval = consent ?: return
        if (!LiveService.notificationsEnabled(this)) {
            decline("Enable notifications to keep the Stop control available.")
            return
        }
        if (approval.share) {
            try {
                startActivityForResult(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(), 71)
            } catch (_: Exception) { decline("Screen sharing unavailable.") }
        } else {
            ready = true
            launchIfReady()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode != 70) return
        if (results.isEmpty() || results.any { it != PackageManager.PERMISSION_GRANTED })
            decline("Call cancelled. Microphone and notifications are required.")
        else permissionGranted()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 71 || consent == null) return
        if (resultCode != RESULT_OK || data == null) { decline("Screen sharing cancelled."); return }
        granted = data
        ready = true
        launchIfReady()
    }

    // Android checks foreground microphone eligibility when the service starts.
    private fun launchIfReady() {
        val approval = consent ?: return
        if (!ready || !resumed) return
        val grant = granted
        decline("")
        if (SystemClock.elapsedRealtime() - approval.at > 120000 || approval.share != (grant != null)) {
            liveStatus.text = "Approval expired. Start again."
            return
        }
        try {
            Screen.stop()
            Screen.armed = null
            LiveService.start(this, approval.key, grant)
            refresh()
        } catch (_: Exception) { liveStatus.text = "Could not start live session." }
    }

    private fun review(route: String) {
        if (LiveService.running || consent != null) { reply.text = "End the live call first."; return }
        if (current != null) { reply.text = "Wait for the active request or stop it."; return }
        val kind = mode.selectedItemPosition
        val draft = prompt.text.toString()
        val allowed = labels.text.toString()
        val plan = json("mode" to kind, "route" to route, "draft" to draft, "owner" to owner, "labels" to allowed)
        val review = try { Core.call("Review", "plan" to plan) } catch (e: IllegalStateException) {
            reply.text = e.message
            return
        }
        val action = when (kind) { 0 -> "Send once"; 1 -> "Start automation"; else -> "Schedule" }
        val scope = when (kind) {
            0 -> "One call."
            1 -> "Target $owner. Up to 8 calls and taps over 3 minutes. Matching labels and prior taps are sent. Use the shortcut or reopen this app to stop. Allowed labels\n$allowed"
            else -> review.getString("mode") + " until deleted. Replace this provider’s routine. " +
                review.getInt("calls") + " calls per run including prior outputs. Charges may apply. Encrypted key, draft and latest result survive reboot."
        }
        val providerName = if (route == "ASTRA") "OPENAI" else route
        val key = input("API key for $providerName", 512, true)
        val retention = if (Core.saving) "Call history saved encrypted on device." else "Call history kept in memory."
        show(AlertDialog.Builder(this).setTitle("$action?")
            .setMessage(review.getString("url") + "\n" + providerName + " · " + review.getString("model") + "\n$scope\n$retention\n\n$draft")
            .setView(key).setNegativeButton("Cancel", null)
            .setPositiveButton(action) { _, _ ->
                val token = key.text.toString()
                key.setText("")
                if (!token.matches(Regex("[!-~]{1,512}"))) {
                    reply.text = "Enter a valid provider key."
                    return@setPositiveButton
                }
                try {
                    when (kind) {
                        0 -> ask(plan, token)
                        1 -> { Screen.start(plan, token); if (!moveTaskToBack(true)) Screen.stop() }
                        else -> { Routine.schedule(this, plan, token); reply.text = "Scheduled. Android determines the exact run time." }
                    }
                } catch (_: Exception) { reply.text = "Could not start. Check provider, accessibility or scheduling settings." }
                refresh()
            }) { key.setText("") }
    }

    private fun ask(plan: JSONObject, token: String) {
        val provider = Provider(plan)
        current = provider
        stop.visibility = View.VISIBLE
        reply.text = "Sending…"
        Thread {
            val answer = try { "Provider response · verify before acting\n" + provider.send(token).getString("answer") }
                catch (_: Exception) { "Request failed. See History for details." }
            runOnUiThread {
                if (current !== provider) return@runOnUiThread
                provider.cancel()
                current = null
                stop.visibility = View.GONE
                reply.text = answer
            }
        }.start()
    }

    private fun stopRequest() {
        current?.cancel() ?: return
        current = null
        stop.visibility = View.GONE
        reply.text = "Stopped. Data already sent cannot be recalled."
    }

    private fun refresh() {
        endLive.visibility = if (LiveService.running) View.VISIBLE else View.GONE
        if (LiveService.running) endLive.text = LiveService.status + " · Stop"
        if (LiveService.status.isNotEmpty()) liveStatus.text = LiveService.status
        when (pages.displayedChild) {
            1 -> renderHistory()
            2 -> {
                routines.text = routes.joinToString("\n") { "$it · " + Routine.status(this, it) }
                activityLog.text = Core.call("Events").getJSONArray("events").strings().joinToString("\n").ifEmpty { "No requests" }
            }
        }
    }

    private var resumed = false

    override fun onResume() {
        super.onResume()
        resumed = true
        launchIfReady()
        Core.listener = { refresh() }
        Screen.stop()
        Screen.armed = null
        refresh()
        val screen = Screen.preview ?: return
        Screen.preview = null
        showPage(0)
        labels.setText("")
        owner = screen.owner
        target.text = "Target · $owner. Approve only controls safe anywhere in this app."
        controls.removeAllViews()
        controls.button("Add labels to draft · $owner") {
            prompt.append("\nVisible controls (untrusted data)\n" + screen.labels.joinToString("\n"))
        }
        for (item in screen.labels) {
            if (screen.labels.count { it == item } != 1) continue
            controls.button("Tap · $item") {
                show(AlertDialog.Builder(this).setTitle("Prepare one tap?")
                    .setMessage("$owner\n“$item”\nUse the shortcut on the same screen within 60 seconds of capture. Reopen this app to cancel.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Return to app") { _, _ ->
                        Screen.armed = screen to item
                        controls.removeAllViews()
                        if (!moveTaskToBack(true)) Screen.armed = null
                    })
            }
        }
    }

    override fun onPause() { resumed = false; Core.listener = null; super.onPause() }
    override fun onStop() {
        dialog?.dismiss()
        stopRequest()
        super.onStop()
    }
}
