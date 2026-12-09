package zkportals.widget

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.math.BigInteger

/** The `eth_call` results that PublicNode returned on 8 Dec 2026, by portal address or vault token. */
private val CHAIN = mapOf(
    "0xcb99c58fe81ae6b2cb4835e46f7b703745879042" to "0xeab648c050b27e0beb2",
    "0x2ebfee284babf94869fac44bc85edb3c34e536d8" to "0x30486375571378f8421",
    "0x4a29c4b0ed569621f0b38aa2ef7633a950207bdf" to "0x4204a810a22615e79b",
    "0xdf410ad448a0f7165181fbdb32f8896f4a0d9449" to "0x278d9024c013b3bc321",
    "0xd7ae00b91ba0b8e0240b22cd75fe447d177c260f" to "0x30e515089f0d0bdf58",
    SUSDS to "0xf878c20ac5c536a",
    STEAK_USDC to "0xfe665",
)

private fun fixture(name: String) = RefreshTest::class.java.getResource("/$name")!!.readText()

/** Saved replies. A URL with no reply fails as a network error. */
private class FakeHttp(
    val nodes: Map<String, Int> = RPC_NODES.associateWith { 200 },
    val gets: MutableMap<String, ArrayDeque<Reply>> = mutableMapOf(),
) : Http {
    val requests = mutableListOf<String>()

    fun on(url: String, vararg replies: Reply) = apply { gets[url] = ArrayDeque(replies.toList()) }

    override fun get(url: String): Reply {
        requests += url
        val queue = gets[url] ?: throw IOException("no route")
        return if (queue.size > 1) queue.removeFirst() else queue.first()
    }

    override fun post(url: String, json: String): Reply {
        requests += url
        val status = nodes[url] ?: throw IOException("no route")
        if (status != 200) return Reply(status, "busy")
        val batch = JSONArray(json)
        val answers = JSONArray()
        for (i in 0 until batch.length()) {
            val call = batch.getJSONObject(i)
            val params = call.getJSONArray("params").getJSONObject(0)
            val data = params.getString("data")
            // balanceOf(portal) is keyed by the portal, convertToAssets by the vault.
            val key = if (data.startsWith("0x70a08231")) "0x" + data.takeLast(40) else params.getString("to")
            answers.put(JSONObject().put("jsonrpc", "2.0").put("id", call.getInt("id")).put("result", CHAIN.getValue(key)))
        }
        return Reply(200, answers.toString())
    }
}

/** 8 Dec 2026 12:00 UTC, the time of the flow tests. */
private const val NOW = 1_796_731_200_000L

private const val V6_DAI = "0xcb99c58fe81ae6b2cb4835e46f7b703745879042"
private const val V5_DAI = "0xdf410ad448a0f7165181fbdb32f8896f4a0d9449"
private const val DEPOSIT_ADDRESS = "0x1111111111111111111111111111111111111111"
private const val OPERATION_EXECUTOR = "0x2222222222222222222222222222222222222222"

private fun transfersUrl(portal: Portal) = "$BLOCKSCOUT/addresses/${portal.address}/token-transfers?type=ERC-20"

private fun party(address: String, contract: Boolean, verified: Boolean?) =
    JSONObject().put("hash", address).put("is_contract", contract).put("is_verified", verified ?: JSONObject.NULL)

/** One item of a Blockscout `token-transfers` page, with `dollars` whole DAI. */
private fun item(from: JSONObject, to: JSONObject, dollars: Long, time: String, token: String = DAI) = JSONObject()
    .put("from", from).put("to", to).put("timestamp", time)
    .put("token", JSONObject().put("address_hash", token))
    .put("total", JSONObject().put("decimals", "18").put("value", BigInteger.TEN.pow(18).multiply(BigInteger.valueOf(dollars)).toString()))

private fun page(vararg items: JSONObject, next: JSONObject? = null) =
    Reply(200, JSONObject().put("items", JSONArray(items.toList())).put("next_page_params", next ?: JSONObject.NULL).toString())

class RefreshTest {
    /** An empty transfer page for each portal that has no reply yet. */
    private fun withEmptyFlows(http: FakeHttp) = http.also {
        PORTALS.forEach { portal -> if (transfersUrl(portal) !in it.gets) it.on(transfersUrl(portal), page()) }
    }

    /** The market reply, and an empty transfer page for each portal. */
    private fun withMarket(http: FakeHttp) = withEmptyFlows(http.on(COINGECKO, Reply(200, fixture("coingecko.json"))))

    @Test
    fun readsEveryPortalAndTheMarketInOneRequestEachAndTheFlowsInOnePerPortal() {
        val http = withMarket(FakeHttp())
        val snapshot = Refresh(http) {}.run(null, 1000)

        assertEquals(listOf(RPC_NODES[0]) + PORTALS.map(::transfersUrl) + COINGECKO, http.requests)
        assertEquals(emptyList<String>(), snapshot.errors)
        // 69,274.76 DAI at one dollar.
        assertEquals(Balance(6_927_476, false), snapshot.balances["0xcb99c58fe81ae6b2cb4835e46f7b703745879042"])
        // steakUSDC shares at 1.042021 USDC each.
        assertEquals(1_042_021L, snapshot.vaultMicros[STEAK_USDC])
        assertEquals(PORTALS.size, snapshot.balances.size)
        assertEquals(Market(9_555_130, 38_324_632, 98_895_615, "CoinGecko"), snapshot.market)
        assertFalse(snapshot.marketStale)
    }

    @Test
    fun aFailedNodeHandsTheBatchToTheNext() {
        val http = withMarket(FakeHttp(nodes = mapOf(RPC_NODES[0] to 503, RPC_NODES[1] to 200)))
        val snapshot = Refresh(http) {}.run(null, 1000)

        assertTrue(snapshot.balances.values.none { it.stale })
        assertEquals(PORTALS.size, snapshot.balances.size)
        assertEquals(listOf("ethereum-rpc.publicnode.com: HTTP 503"), snapshot.errors)
    }

    @Test
    fun blockscoutReadsBalancesWithRetriesWhenEveryNodeFails() {
        val first = withMarket(FakeHttp())
        val last = Refresh(first) {}.run(null, 1000)

        val v5Dai = V5_DAI
        val waits = mutableListOf<Long>()
        val http = withMarket(FakeHttp(nodes = emptyMap()))
            .on("$BLOCKSCOUT/addresses/$v5Dai/token-balances", Reply(429, ""), Reply(502, ""), Reply(200, fixture("blockscout-v5-dai.json")))
        val snapshot = Refresh(http) { waits += it }.run(last, 2000)

        assertEquals(Balance(1_167_397, false), snapshot.balances[v5Dai])
        // Vault portals keep their last values, because Blockscout gives no vault price.
        // The other portals' Blockscout reads fail at once, so each keeps its last value too.
        assertTrue(snapshot.balances.filterKeys { it != v5Dai }.values.all { it.stale })
        assertEquals(last.balances.filterKeys { it != v5Dai }.mapValues { it.value.cents },
            snapshot.balances.filterKeys { it != v5Dai }.mapValues { it.value.cents })
        assertTrue(2000L in waits)
    }

    @Test
    fun blockscoutWithTheLastVaultPriceGivesAFreshVaultBalance() {
        val last = Refresh(withMarket(FakeHttp())) {}.run(null, 1000)
        val v5Susds = "0xd7ae00b91ba0b8e0240b22cd75fe447d177c260f"
        val body = JSONArray().put(
            JSONObject().put("token", JSONObject().put("address_hash", SUSDS)).put("value", BigInteger("30e515089f0d0bdf58", 16).toString()),
        ).toString()
        val http = withMarket(FakeHttp(nodes = emptyMap())).on("$BLOCKSCOUT/addresses/$v5Susds/token-balances", Reply(200, body))
        val snapshot = Refresh(http) {}.run(last, 2000)

        assertEquals(last.balances[v5Susds], snapshot.balances[v5Susds])
    }

    @Test
    fun aFailedRefreshKeepsTheLastGoodValuesMarkedStale() {
        val last = Refresh(withMarket(FakeHttp())) {}.run(null, 1000)
        val snapshot = Refresh(FakeHttp(nodes = emptyMap())) {}.run(last, 2000)

        assertEquals(last.totalCents, snapshot.totalCents)
        assertTrue(snapshot.balances.values.all { it.stale })
        assertEquals(last.market, snapshot.market)
        assertTrue(snapshot.marketStale)
        assertTrue(snapshot.errors.isNotEmpty())
    }

    @Test
    fun aFirstRefreshThatFailsHasNoValues() {
        val snapshot = Refresh(FakeHttp(nodes = emptyMap())) {}.run(null, 1000)

        assertTrue(snapshot.balances.isEmpty())
        assertNull(snapshot.market)
    }

    @Test
    fun dexScreenerStandsInForCoinGecko() {
        val http = withEmptyFlows(FakeHttp().on(COINGECKO, Reply(429, "")).on(DEXSCREENER, Reply(200, fixture("dexscreener.json"))))
        val snapshot = Refresh(http) {}.run(null, 1000)

        assertEquals(Market(9_522_000, 38_186_421, 98_560_231, "DexScreener"), snapshot.market)
        assertFalse(snapshot.marketStale)
        assertEquals(listOf("coingecko: HTTP 429"), snapshot.errors)
    }

    @Test
    fun aSnapshotSurvivesItsFile() {
        val snapshot = Refresh(withMarket(FakeHttp())) {}.run(null, 1000)
        assertEquals(snapshot, Snapshot.parse(snapshot.toJson()))
        assertNull(Snapshot.parse("not json"))
    }

    @Test
    fun flowsFollowTheRulesOfTheOlderWidget() {
        val portal = PORTALS.first { it.address == V6_DAI }
        val v6 = party(V6_DAI, true, true)
        val http = withMarket(FakeHttp()).on(
            transfersUrl(portal),
            page(
                item(party(DEPOSIT_ADDRESS, true, false), v6, 2_000, "2026-12-08T11:00:00.000000Z"),
                item(party(DEPOSIT_ADDRESS, true, false), v6, 1_000, "2026-12-08T10:00:00.000000Z"),
                item(v6, party(STABLECOIN_WITHDRAWAL, true, true), 500, "2026-12-08T09:00:00.000000Z"),
                item(v6, party(PLAIN_WITHDRAWAL, true, true), 1, "2026-12-08T08:00:00.000000Z"),
                item(party(MIGRATION, true, true), v6, 7, "2026-12-08T07:00:00.000000Z"),
                // A fee out, a verified sender, and another token are not flows.
                item(v6, party(OPERATION_EXECUTOR, true, true), 1, "2026-12-08T06:00:00.000000Z"),
                item(party(OPERATION_EXECUTOR, true, true), v6, 1, "2026-12-08T05:00:00.000000Z"),
                item(party(DEPOSIT_ADDRESS, true, false), v6, 100, "2026-12-08T04:00:00.000000Z", SUSDS),
                next = JSONObject().put("index", 728).put("token", DAI).put("block_number", 26572330),
            ),
        ).on(
            "${transfersUrl(portal)}&block_number=26572330&index=728&token=$DAI",
            page(
                item(party(DEPOSIT_ADDRESS, true, false), v6, 300, "2026-12-07T12:30:00.000000Z"),
                // Older than 24 hours: the read stops here and asks for no third page.
                item(party(DEPOSIT_ADDRESS, true, false), v6, 9_999, "2026-12-07T11:59:59.000000Z"),
                next = JSONObject().put("index", 1),
            ),
        )
        val snapshot = Refresh(http) {}.run(null, NOW)

        assertEquals(emptyList<String>(), snapshot.errors)
        assertEquals(Flows(330_000, 3, 50_100, 2, migratedInCents = 700), snapshot.flows[V6_DAI])
        assertEquals(279_900L, snapshot.flows.getValue(V6_DAI).netCents)
        assertEquals(PORTALS.size, snapshot.flows.size)
        assertEquals(snapshot.flows[V6_DAI], snapshot.totalFlows)
    }

    @Test
    fun migrationOutOfAV5PortalIsNotAWithdrawal() {
        val portal = PORTALS.first { it.address == V5_DAI }
        val v5 = party(V5_DAI, true, true)
        val http = withMarket(FakeHttp()).on(
            transfersUrl(portal), page(item(v5, party(MIGRATION, true, true), 40, "2026-12-08T11:00:00.000000Z")),
        )
        val flows = Refresh(http) {}.run(null, NOW).flows.getValue(V5_DAI)

        assertEquals(Flows(migratedOutCents = 4_000), flows)
        assertFalse(flows.any)
    }

    @Test
    fun failedFlowsKeepTheLastValuesMarkedStale() {
        val portal = PORTALS.first { it.address == V6_DAI }
        val deposit = page(item(party(DEPOSIT_ADDRESS, true, false), party(V6_DAI, true, true), 5, "2026-12-08T11:00:00.000000Z"))
        val last = Refresh(withMarket(FakeHttp()).on(transfersUrl(portal), deposit)) {}.run(null, NOW)

        val waits = mutableListOf<Long>()
        val http = withMarket(FakeHttp().on(transfersUrl(portal), Reply(500, ""), Reply(429, ""), Reply(503, "")))
        val snapshot = Refresh(http) { waits += it }.run(last, NOW + 1000)

        assertEquals(Flows(500, 1, stale = true), snapshot.flows[V6_DAI])
        assertTrue(snapshot.totalFlows!!.stale)
        assertEquals(listOf("blockscout: HTTP 503", "V6 DAI: no flows"), snapshot.errors)
        assertEquals(listOf(2000L, 2000L), waits)
    }

    @Test
    fun aSnapshotWithoutFlowsFromTheFirstReleaseStillReads() {
        val json = JSONObject(Refresh(withMarket(FakeHttp())) {}.run(null, 1000).toJson())
        json.remove("flows")
        assertEquals(emptyMap<String, Flows>(), Snapshot.parse(json.toString())!!.flows)
    }

    @Test
    fun formats() {
        assertEquals("+$7.1k", flow(712_615, true))
        assertEquals("−$950", flow(-95_000, true))
        assertEquals("$0", flow(-10, true))
        assertEquals("$30.6k", flow(3_060_181, false))
        assertEquals("$1,234,568", dollars(123_456_750))
        assertEquals("$38.3M", millions(38_324_632))
        assertEquals("$0.009555", price(9_555_130))
        // sUSDS shares at 1.119017 USDS each.
        assertEquals(1_119_017L, vaultMicros(BigInteger("f878c20ac5c536a", 16), 18))
        assertNull(hexWord("0xzz"))
        assertEquals(BigInteger.ZERO, hexWord("0x0"))
    }
}
