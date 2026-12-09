package zkportals.widget

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.math.BigInteger
import java.net.URLEncoder
import java.time.Instant
import java.time.format.DateTimeParseException

/** An HTTP reply. */
class Reply(val status: Int, val body: String)

/** The network, so tests can replace it with saved replies. Each call throws [IOException] when the request fails. */
interface Http {
    fun get(url: String): Reply
    fun post(url: String, json: String): Reply
}

/** Free public Ethereum nodes that take a JSON-RPC batch without a key, tried in order. */
val RPC_NODES = listOf("https://ethereum-rpc.publicnode.com", "https://1rpc.io/eth")

const val BLOCKSCOUT = "https://eth.blockscout.com/api/v2"
const val COINGECKO =
    "https://api.coingecko.com/api/v3/coins/aztec?localization=false&tickers=false&market_data=true" +
        "&community_data=false&developer_data=false&sparkline=false"
const val DEXSCREENER = "https://api.dexscreener.com/tokens/v1/ethereum/$AZTEC_TOKEN"

private const val BALANCE_OF = "0x70a08231"
private const val CONVERT_TO_ASSETS = "0x07a2d13a"
private val ONE_SHARE = BigInteger.TEN.pow(18)

/** A busy day has more than 50 transfers, one Blockscout page. This bounds the pages of one portal in one refresh. */
const val MAX_PAGES = 20

/** Tries of a Blockscout read that answers 429 or 5xx, with this wait between them. */
private const val BLOCKSCOUT_TRIES = 3
private const val BLOCKSCOUT_WAIT_MS = 2000L

/**
 * Reads every value once and returns the next snapshot. A value that fails keeps its value in `last`, marked stale.
 * The balances take one JSON-RPC batch, and the market data one request. Blockscout reads a portal balance only when
 * every node fails.
 */
class Refresh(private val http: Http, private val sleep: (Long) -> Unit = Thread::sleep) {
    fun run(last: Snapshot?, now: Long): Snapshot {
        val errors = mutableListOf<String>()

        // The calls of the batch: the balance of each portal, then the share price of each vault.
        val calls = PORTALS.associate { "balance:${it.address}" to (it.token to BALANCE_OF + word(it.address)) } +
            VAULTS.associate { "vault:${it.token}" to (it.token to CONVERT_TO_ASSETS + word(ONE_SHARE.toString(16))) }
        val results = rpcBatch(calls, errors)

        val vaultMicros = (last?.vaultMicros ?: emptyMap()).toMutableMap()
        for (vault in VAULTS) {
            val assets = results["vault:${vault.token}"] ?: continue
            vaultMicros[vault.token] = vaultMicros(assets, (vault.pricing as Pricing.Vault).assetDecimals)
        }

        val balances = mutableMapOf<String, Balance>()
        for (portal in PORTALS) {
            val amount = results["balance:${portal.address}"] ?: blockscoutBalance(portal, errors)
            val priceMicros = when (val pricing = portal.pricing) {
                Pricing.Dollar -> ONE_DOLLAR_MICROS
                is Pricing.Vault -> vaultMicros[portal.token]
            }
            val fresh = if (amount != null && priceMicros != null) cents(amount, portal.decimals, priceMicros) else null
            val kept = last?.balances?.get(portal.address)
            when {
                fresh != null -> balances[portal.address] = Balance(fresh, false)
                kept != null -> balances[portal.address] = kept.copy(stale = true)
            }
            if (fresh == null) errors += "${portal.name}: no balance"
        }

        // The flows of the last 24 hours, one Blockscout read for each portal on a normal day.
        val flowsByPortal = mutableMapOf<String, Flows>()
        for (portal in PORTALS) {
            val priceMicros = when (val pricing = portal.pricing) {
                Pricing.Dollar -> ONE_DOLLAR_MICROS
                is Pricing.Vault -> vaultMicros[portal.token]
            }
            val fresh = priceMicros?.let { price -> transfers(portal, now - WINDOW_MS, errors)?.let { flows(portal, it, price) } }
            val kept = last?.flows?.get(portal.address)
            when {
                fresh != null -> flowsByPortal[portal.address] = fresh
                kept != null -> flowsByPortal[portal.address] = kept.copy(stale = true)
            }
            if (fresh == null) errors += "${portal.name}: no flows"
        }

        val market = coinGecko(errors) ?: dexScreener(errors)
        return Snapshot(
            at = now,
            market = market ?: last?.market,
            marketStale = market == null,
            balances = balances,
            vaultMicros = vaultMicros,
            flows = flowsByPortal,
            errors = errors,
        )
    }

    /** The result of each call by key. A node that fails is skipped, and the next node gets the calls still open. */
    private fun rpcBatch(calls: Map<String, Pair<String, String>>, errors: MutableList<String>): Map<String, BigInteger> {
        val keys = calls.keys.toList()
        val results = mutableMapOf<String, BigInteger>()
        for (node in RPC_NODES) {
            val open = keys.filter { it !in results }
            if (open.isEmpty()) break
            val batch = JSONArray()
            open.forEachIndexed { id, key ->
                val (to, data) = calls.getValue(key)
                batch.put(
                    JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "eth_call")
                        .put("params", JSONArray().put(JSONObject().put("to", to).put("data", data)).put("latest")),
                )
            }
            try {
                val reply = http.post(node, batch.toString())
                if (reply.status != 200) throw IOException("HTTP ${reply.status}")
                val answers = JSONArray(reply.body)
                for (i in 0 until answers.length()) {
                    val answer = answers.getJSONObject(i)
                    val key = open.getOrNull(answer.optInt("id", -1)) ?: continue
                    hexWord(answer.optString("result"))?.let { results[key] = it }
                }
            } catch (error: IOException) {
                errors += "${host(node)}: ${error.message}"
            } catch (_: JSONException) {
                errors += "${host(node)}: bad reply"
            }
        }
        return results
    }

    /** The portal's token balance from Blockscout, or null. Blockscout is busy now and then, so it gets a few tries. */
    /**
     * The portal's transfers of its own token since `since`, newest first, or null when a page fails. Blockscout pages
     * go from the newest transfer back, so the read stops at the first page that reaches past `since`.
     */
    private fun transfers(portal: Portal, since: Long, errors: MutableList<String>): List<Transfer>? {
        // No `token=` filter: on 8 Dec 2026 it made a DAI portal's read take 13 to 16 seconds, against 0.7 without it.
        // classify() drops the other tokens.
        val base = "$BLOCKSCOUT/addresses/${portal.address}/token-transfers?type=ERC-20"
        val transfers = mutableListOf<Transfer>()
        var next: JSONObject? = null
        for (page in 1..MAX_PAGES) {
            val body = blockscoutGet(pageUrl(base, next), errors) ?: return null
            try {
                val json = JSONObject(body)
                val items = json.getJSONArray("items")
                for (i in 0 until items.length()) {
                    val transfer = transfer(items.getJSONObject(i))
                    if (transfer.at < since) return transfers
                    transfers += transfer
                }
                next = json.optJSONObject("next_page_params") ?: return transfers
            } catch (_: JSONException) {
                errors += "blockscout: bad reply"
                return null
            } catch (_: NumberFormatException) {
                errors += "blockscout: bad reply"
                return null
            } catch (_: DateTimeParseException) {
                errors += "blockscout: bad reply"
                return null
            }
        }
        // A day with more than MAX_PAGES pages counts only the newest of them.
        errors += "${portal.name}: more than $MAX_PAGES pages of transfers"
        return transfers
    }

    /** The body of a Blockscout GET, or null. Blockscout answers 429 when busy, and now and then 5xx, so it gets a few tries. */
    private fun blockscoutGet(url: String, errors: MutableList<String>): String? {
        for (attempt in 1..BLOCKSCOUT_TRIES) {
            try {
                val reply = http.get(url)
                if (reply.status == 200) return reply.body
                if (reply.status != 429 && reply.status < 500) {
                    errors += "blockscout: HTTP ${reply.status}"
                    return null
                }
                if (attempt == BLOCKSCOUT_TRIES) errors += "blockscout: HTTP ${reply.status}"
            } catch (error: IOException) {
                if (attempt == BLOCKSCOUT_TRIES) errors += "blockscout: ${error.message}"
            }
            if (attempt < BLOCKSCOUT_TRIES) sleep(BLOCKSCOUT_WAIT_MS)
        }
        return null
    }

    private fun blockscoutBalance(portal: Portal, errors: MutableList<String>): BigInteger? {
        val url = "$BLOCKSCOUT/addresses/${portal.address}/token-balances"
        for (attempt in 1..BLOCKSCOUT_TRIES) {
            try {
                val reply = http.get(url)
                if (reply.status == 200) {
                    val items = JSONArray(reply.body)
                    for (i in 0 until items.length()) {
                        val item = items.getJSONObject(i)
                        if (item.getJSONObject("token").getString("address_hash").equals(portal.token, ignoreCase = true)) {
                            return BigInteger(item.getString("value"))
                        }
                    }
                    return BigInteger.ZERO
                }
                if (reply.status != 429 && reply.status < 500) {
                    errors += "blockscout: HTTP ${reply.status}"
                    return null
                }
            } catch (error: IOException) {
                if (attempt == BLOCKSCOUT_TRIES) errors += "blockscout: ${error.message}"
            } catch (_: JSONException) {
                errors += "blockscout: bad reply"
                return null
            } catch (_: NumberFormatException) {
                errors += "blockscout: bad reply"
                return null
            }
            if (attempt < BLOCKSCOUT_TRIES) sleep(BLOCKSCOUT_WAIT_MS)
        }
        return null
    }

    private fun coinGecko(errors: MutableList<String>): Market? = market("coingecko", COINGECKO, errors) { body ->
        val data = JSONObject(body).getJSONObject("market_data")
        Market(
            nanos(data.getJSONObject("current_price").get("usd")),
            whole(data.getJSONObject("market_cap").get("usd")),
            whole(data.getJSONObject("fully_diluted_valuation").get("usd")),
            "CoinGecko",
        )
    }

    /** The AZTEC pool with the most liquidity on DexScreener. */
    private fun dexScreener(errors: MutableList<String>): Market? = market("dexscreener", DEXSCREENER, errors) { body ->
        val pairs = JSONArray(body)
        val pair = (0 until pairs.length()).map { pairs.getJSONObject(it) }
            .filter { it.getJSONObject("baseToken").getString("address").equals(AZTEC_TOKEN, ignoreCase = true) }
            .maxByOrNull { it.optJSONObject("liquidity")?.optDouble("usd") ?: 0.0 }
            ?: throw JSONException("no AZTEC pool")
        Market(nanos(pair.get("priceUsd")), whole(pair.get("marketCap")), whole(pair.get("fdv")), "DexScreener")
    }

    private fun market(name: String, url: String, errors: MutableList<String>, read: (String) -> Market): Market? = try {
        val reply = http.get(url)
        if (reply.status != 200) throw IOException("HTTP ${reply.status}")
        read(reply.body)
    } catch (error: IOException) {
        errors += "$name: ${error.message}"
        null
    } catch (_: JSONException) {
        errors += "$name: bad reply"
        null
    } catch (_: NumberFormatException) {
        errors += "$name: bad reply"
        null
    }

    private fun host(url: String) = url.substringAfter("//").substringBefore('/')
}

/** The URL of the next Blockscout page: the first URL with each `next_page_params` value added. */
fun pageUrl(base: String, next: JSONObject?): String {
    if (next == null) return base
    val query = next.keys().asSequence().sorted().joinToString("&") {
        "$it=" + URLEncoder.encode(next.get(it).toString(), "UTF-8")
    }
    return "$base&$query"
}

/** One item of Blockscout's `token-transfers` reply. */
fun transfer(item: JSONObject): Transfer {
    fun party(json: JSONObject) = Party(
        json.getString("hash"),
        json.optBoolean("is_contract", false),
        if (json.isNull("is_verified")) null else json.getBoolean("is_verified"),
    )
    return Transfer(
        party(item.getJSONObject("from")),
        party(item.getJSONObject("to")),
        item.getJSONObject("token").getString("address_hash"),
        BigInteger(item.getJSONObject("total").getString("value")),
        Instant.parse(item.getString("timestamp")).toEpochMilli(),
    )
}

/** Billionths of a dollar from a JSON number or string, such as 0.00950878. */
fun nanos(value: Any): Long = BigDecimal(value.toString()).movePointRight(9).toLong()

/** Whole dollars from a JSON number or string. */
fun whole(value: Any): Long = BigDecimal(value.toString()).toLong()
