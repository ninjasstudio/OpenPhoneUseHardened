package com.phoneuse.hardened

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import org.json.JSONObject
import java.util.Date
import java.util.UUID

/** Keep the v1 job IDs, preference names, ciphertext format and AAD for upgrades. */
class Routine : JobService() {
    private class Job(val id: String) {
        private var stopped = false
        private var provider: Provider? = null

        @Synchronized fun stop() {
            stopped = true
            provider?.cancel()
        }

        @Synchronized fun start(plan: JSONObject): Provider {
            check(!stopped)
            return Provider(plan).also { provider = it }
        }
    }

    companion object {
        private val running = mutableMapOf<String, Job>()
        private fun prefs(c: Context) = c.getSharedPreferences("routines", MODE_PRIVATE)
        private fun jobId(route: String) = 100 + routes.indexOf(route)

        fun status(c: Context, route: String) = prefs(c).getString("$route.status", "Off") ?: "Off"

        fun latest(c: Context, route: String): String {
            val p = prefs(c)
            val result = p.getString("$route.result", null) ?: return "No result yet"
            return try {
                Vault.open("$route.result." + p.getString(route, ""), result)
            } catch (_: Exception) { "Result unavailable" }
        }

        fun cancel(c: Context, route: String) {
            running.remove(route)?.stop()
            c.getSystemService(JobScheduler::class.java).cancel(jobId(route))
            prefs(c).edit().remove(route).remove("$route.task").remove("$route.result").remove("$route.status").apply()
        }

        fun schedule(c: Context, plan: JSONObject, key: String) {
            Core.call("Review", "plan" to plan)
            val modelRoute = plan.getString("route")
            val route = if (modelRoute == "ASTRA") "OPENAI" else modelRoute
            val hours = when (plan.getInt("mode")) { 2 -> 1; 3 -> 24; else -> error("Invalid cadence") }
            val id = UUID.randomUUID().toString()
            val task = json("key" to key, "astra" to (modelRoute == "ASTRA"), "draft" to plan.getString("draft"))
            val encrypted = Vault.seal("$route.$id", task.toString())
            val info = JobInfo.Builder(jobId(route), ComponentName(c, Routine::class.java))
                .setExtras(PersistableBundle().apply { putString("id", id) })
                .setPeriodic(hours * 3600000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()
            cancel(c, route)
            prefs(c).edit().putString(route, id).putString("$route.task", encrypted)
                .putString("$route.status", "Every $hours h · waiting").apply()
            try {
                check(c.getSystemService(JobScheduler::class.java).schedule(info) == JobScheduler.RESULT_SUCCESS)
            } catch (failure: Exception) {
                cancel(c, route)
                throw failure
            }
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        val route = routes.getOrNull(params.jobId - 100) ?: return false
        val id = params.extras.getString("id") ?: return false
        val p = prefs(this)
        if (id != p.getString(route, null) || running.containsKey(route)) return false
        val job = Job(id)
        running[route] = job
        val cadence = status(this, route).substringBefore(" · ")
        Thread {
            val sealed = try {
                val task = JSONObject(Vault.open("$route.$id", p.getString("$route.task", "") ?: ""))
                val mode = if (cadence == "Every 1 h") 2 else 3
                val modelRoute = if (route == "OPENAI" && task.optBoolean("astra")) "ASTRA" else route
                val provider = job.start(json("route" to modelRoute, "mode" to mode, "draft" to task.getString("draft")))
                var response: JSONObject
                do {
                    response = provider.send(task.getString("key"))
                } while (!response.getBoolean("done"))
                Vault.seal("$route.result.$id", response.getString("answer"))
            } catch (_: Exception) { null }
            mainExecutor.execute {
                if (running[route] !== job) return@execute
                running.remove(route)
                job.stop()
                val outcome = if (sealed == null) "failed" else "finished"
                p.edit().putString("$route.result", sealed)
                    .putString("$route.status", "$cadence · $outcome " + Date()).apply()
                jobFinished(params, false)
                Core.listener?.invoke()
            }
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val route = routes.getOrNull(params.jobId - 100) ?: return false
        if (running[route]?.id == params.extras.getString("id")) running.remove(route)?.stop()
        return false
    }
}
