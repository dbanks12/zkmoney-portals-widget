package zkportals.widget

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/** The time between scheduled refreshes. Android may run a refresh later, for example in Doze. */
const val PERIOD_MINUTES = 30L

/** A tap does not refresh again within this time of the last refresh, so taps cannot flood the free APIs. */
const val TAP_GAP_MS = 30_000L

private const val PERIODIC = "refresh"
private const val NOW = "refresh-now"

/** The last snapshot, in the app's private files. */
object Store {
    private fun file(context: Context) = File(context.filesDir, "snapshot.json")

    fun read(context: Context): Snapshot? = try {
        Snapshot.parse(file(context).readText())
    } catch (_: IOException) {
        null
    }

    fun write(context: Context, snapshot: Snapshot) {
        val part = File(context.filesDir, "snapshot.json.part")
        part.writeText(snapshot.toJson())
        part.renameTo(file(context))
    }
}

/** One refresh: reads the public APIs, saves the snapshot, and redraws every widget. */
class RefreshWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val last = Store.read(applicationContext)
        val next = Refresh(AndroidHttp).run(last, System.currentTimeMillis())
        Store.write(applicationContext, next)
        PortalsWidget.renderAll(applicationContext)
        return Result.success()
    }
}

object Schedule {
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Keeps the periodic refresh. An existing schedule stays as it is. */
    fun periodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(PERIOD_MINUTES, TimeUnit.MINUTES).setConstraints(network).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * Refreshes once as soon as the phone has a network, unless the last refresh is very recent. Returns true when
     * it asked for a refresh.
     */
    fun now(context: Context): Boolean {
        val last = Store.read(context)
        if (last != null && System.currentTimeMillis() - last.at in 0 until TAP_GAP_MS) return false
        val request = OneTimeWorkRequestBuilder<RefreshWorker>().setConstraints(network).build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, request)
        return true
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        WorkManager.getInstance(context).cancelUniqueWork(NOW)
    }
}

/** HTTPS through the platform's [HttpURLConnection]. */
object AndroidHttp : Http {
    private const val TIMEOUT_MS = 15_000

    override fun get(url: String) = request(url, null)

    override fun post(url: String, json: String) = request(url, json)

    private fun request(url: String, json: String?): Reply {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "zk-portals-widget")
            if (json != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(json.toByteArray()) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return Reply(status, body)
        } finally {
            connection.disconnect()
        }
    }
}
