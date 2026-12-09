package zkportals.widget

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The AZTEC market data. The price is in billionths of a dollar, the caps in whole dollars. */
data class Market(val priceNanos: Long, val capDollars: Long, val fdvDollars: Long, val source: String)

/** The value of one portal. `stale` is true when the last refresh failed and this value is older. */
data class Balance(val cents: Long, val stale: Boolean)

/**
 * Everything the widget shows, and the vault prices of the last good read. The app keeps the last snapshot in a file,
 * so a failed refresh keeps the last good values.
 */
data class Snapshot(
    /** Unix milliseconds of the refresh. */
    val at: Long,
    val market: Market?,
    val marketStale: Boolean,
    /** The value of each portal by address. A portal that never read has no entry. */
    val balances: Map<String, Balance>,
    /** The last good price in micro-dollars of each vault token by address. */
    val vaultMicros: Map<String, Long>,
    /** The flows of the last 24 hours of each portal by address. A portal whose flows never read has no entry. */
    val flows: Map<String, Flows> = emptyMap(),
    /** Short reasons for the failures of this refresh. */
    val errors: List<String>,
) {
    val totalCents get() = balances.values.sumOf { it.cents }

    /** The flows of every portal together, or null when no portal has flows yet. */
    val totalFlows get() = flows.values.reduceOrNull(Flows::plus)

    fun toJson(): String = JSONObject()
        .put("at", at)
        .put("market", market?.let {
            JSONObject().put("priceNanos", it.priceNanos).put("capDollars", it.capDollars)
                .put("fdvDollars", it.fdvDollars).put("source", it.source)
        } ?: JSONObject.NULL)
        .put("marketStale", marketStale)
        .put("balances", JSONObject().also { json ->
            balances.forEach { (address, balance) ->
                json.put(address, JSONObject().put("cents", balance.cents).put("stale", balance.stale))
            }
        })
        .put("vaultMicros", JSONObject(vaultMicros))
        .put("flows", JSONObject().also { json ->
            flows.forEach { (address, f) ->
                json.put(
                    address,
                    JSONObject().put("inCents", f.inCents).put("inCount", f.inCount).put("outCents", f.outCents)
                        .put("outCount", f.outCount).put("migratedInCents", f.migratedInCents)
                        .put("migratedOutCents", f.migratedOutCents).put("stale", f.stale),
                )
            }
        })
        .put("errors", JSONArray(errors))
        .toString()

    companion object {
        /** The snapshot in `text`, or null when the text is not a snapshot. */
        fun parse(text: String): Snapshot? = try {
            val json = JSONObject(text)
            val market = json.optJSONObject("market")?.let {
                Market(it.getLong("priceNanos"), it.getLong("capDollars"), it.getLong("fdvDollars"), it.getString("source"))
            }
            val balancesJson = json.getJSONObject("balances")
            val balances = balancesJson.keys().asSequence().associateWith {
                val balance = balancesJson.getJSONObject(it)
                Balance(balance.getLong("cents"), balance.getBoolean("stale"))
            }
            val vaultsJson = json.getJSONObject("vaultMicros")
            val vaults = vaultsJson.keys().asSequence().associateWith { vaultsJson.getLong(it) }
            // A snapshot from the first release has no flows.
            val flowsJson = json.optJSONObject("flows") ?: JSONObject()
            val flows = flowsJson.keys().asSequence().associateWith {
                val f = flowsJson.getJSONObject(it)
                Flows(
                    f.getLong("inCents"), f.getInt("inCount"), f.getLong("outCents"), f.getInt("outCount"),
                    f.getLong("migratedInCents"), f.getLong("migratedOutCents"), f.getBoolean("stale"),
                )
            }
            val errorsJson = json.getJSONArray("errors")
            Snapshot(
                json.getLong("at"), market, json.getBoolean("marketStale"), balances, vaults, flows,
                List(errorsJson.length()) { errorsJson.getString(it) },
            )
        } catch (_: JSONException) {
            null
        }
    }
}
