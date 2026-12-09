package zkportals.widget

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.util.Locale

enum class Version { V6, V5 }

/** How the widget prices one token of a portal. */
sealed interface Pricing {
    /** A stablecoin that counts as one dollar. */
    data object Dollar : Pricing

    /** An ERC-4626 vault. `convertToAssets(10^18)` gives the stablecoin value of one share. */
    data class Vault(val assetDecimals: Int) : Pricing
}

/** One portal: a contract that holds one token on Ethereum for the Aztec L2. */
data class Portal(
    val version: Version,
    val symbol: String,
    val address: String,
    val token: String,
    val decimals: Int,
    val pricing: Pricing,
) {
    val name get() = "$version $symbol"
}

const val DAI = "0x6b175474e89094c44da98b954eedeac495271d0f"
const val SUSDS = "0xa3931d71877c0e7a3148cb7eb4463524fec27fbd"
const val STEAK_USDC = "0xbeef088055857739c12cd3765f20b7679def0f51"

/** The AZTEC token on Ethereum. DexScreener finds its pools by this address. */
const val AZTEC_TOKEN = "0xa27ec0006e59f245217ff08cd52a7e8b169e62d2"

/** The public portal contracts of December 2026. */
val PORTALS = listOf(
    Portal(Version.V6, "DAI", "0xcb99c58fe81ae6b2cb4835e46f7b703745879042", DAI, 18, Pricing.Dollar),
    Portal(Version.V6, "sUSDS", "0x2ebfee284babf94869fac44bc85edb3c34e536d8", SUSDS, 18, Pricing.Vault(18)),
    Portal(Version.V6, "steakUSDC", "0x4a29c4b0ed569621f0b38aa2ef7633a950207bdf", STEAK_USDC, 18, Pricing.Vault(6)),
    Portal(Version.V5, "DAI", "0xdf410ad448a0f7165181fbdb32f8896f4a0d9449", DAI, 18, Pricing.Dollar),
    Portal(Version.V5, "sUSDS", "0xd7ae00b91ba0b8e0240b22cd75fe447d177c260f", SUSDS, 18, Pricing.Vault(18)),
)

/** The vault tokens. Each needs one price call in a refresh. */
val VAULTS: List<Portal> = PORTALS.filter { it.pricing is Pricing.Vault }.distinctBy { it.token }

/** The contracts that the flow rules name. A deposit address is any unverified contract, so it has no constant. */
const val STABLECOIN_WITHDRAWAL = "0x7929694e5353ebe5908305ad680dd600b08a99ff"
const val PLAIN_WITHDRAWAL = "0x7c8c2147d1bb8b83e0a0501097372de170ee702a"
const val MIGRATION = "0x70e9c762b02ec645df4bc2456271805cba80126c"

/** The width of the flow window. */
const val WINDOW_MS = 24 * 60 * 60 * 1000L

/** One side of a token transfer, as Blockscout describes it. `verified` is null when Blockscout does not say. */
data class Party(val address: String, val contract: Boolean, val verified: Boolean?)

/** One transfer of a portal's token. `amount` is in base units, `at` in Unix milliseconds. */
data class Transfer(val from: Party, val to: Party, val token: String, val amount: BigInteger, val at: Long)

/** What a transfer means for one portal. The rules are the same as in the older backend widget. */
enum class Flow {
    /** From a per-user deposit address: an unverified contract that forwards the user's tokens. */
    DEPOSIT,

    /** To one of the two withdrawal executors. */
    WITHDRAWAL,

    /** From a V5 portal to a V6 portal through the migration executor. Not a deposit or a withdrawal. */
    MIGRATION_IN,
    MIGRATION_OUT,

    /** Fees, such as 0.25 DAI to the operation executor, and anything else. */
    IGNORED,
}

fun classify(portal: Portal, transfer: Transfer): Flow {
    val from = transfer.from.address.lowercase()
    val to = transfer.to.address.lowercase()
    if (!transfer.token.equals(portal.token, ignoreCase = true)) return Flow.IGNORED
    return when (portal.address) {
        to -> when {
            from == MIGRATION -> Flow.MIGRATION_IN
            transfer.from.contract && transfer.from.verified == false -> Flow.DEPOSIT
            else -> Flow.IGNORED
        }
        from -> when (to) {
            STABLECOIN_WITHDRAWAL, PLAIN_WITHDRAWAL -> Flow.WITHDRAWAL
            MIGRATION -> Flow.MIGRATION_OUT
            else -> Flow.IGNORED
        }
        else -> Flow.IGNORED
    }
}

/** The flows of one portal in the window, in cents. `stale` is true when the last read failed and these are older. */
data class Flows(
    val inCents: Long = 0,
    val inCount: Int = 0,
    val outCents: Long = 0,
    val outCount: Int = 0,
    val migratedInCents: Long = 0,
    val migratedOutCents: Long = 0,
    val stale: Boolean = false,
) {
    /** Deposits less withdrawals. Migrations do not count, as in the older widget. */
    val netCents get() = inCents - outCents
    val any get() = inCount + outCount > 0

    operator fun plus(other: Flows) = Flows(
        inCents + other.inCents, inCount + other.inCount, outCents + other.outCents, outCount + other.outCount,
        migratedInCents + other.migratedInCents, migratedOutCents + other.migratedOutCents, stale || other.stale,
    )
}

/** The flows of `transfers` for `portal`, valued at today's price. */
fun flows(portal: Portal, transfers: List<Transfer>, priceMicros: Long): Flows = transfers.fold(Flows()) { sum, transfer ->
    val value = cents(transfer.amount, portal.decimals, priceMicros)
    when (classify(portal, transfer)) {
        Flow.DEPOSIT -> sum.copy(inCents = sum.inCents + value, inCount = sum.inCount + 1)
        Flow.WITHDRAWAL -> sum.copy(outCents = sum.outCents + value, outCount = sum.outCount + 1)
        Flow.MIGRATION_IN -> sum.copy(migratedInCents = sum.migratedInCents + value)
        Flow.MIGRATION_OUT -> sum.copy(migratedOutCents = sum.migratedOutCents + value)
        Flow.IGNORED -> sum
    }
}

/** Millionths of a dollar for one dollar. */
const val ONE_DOLLAR_MICROS = 1_000_000L

/** The value in cents of `amount` base units at `priceMicros` per whole token, rounded down. */
fun cents(amount: BigInteger, decimals: Int, priceMicros: Long): Long =
    amount.multiply(BigInteger.valueOf(priceMicros))
        .divide(BigInteger.TEN.pow(decimals))
        .divide(BigInteger.valueOf(10_000))
        .min(BigInteger.valueOf(Long.MAX_VALUE))
        .toLong()

/** The price in micro-dollars of one vault share, from the asset amount that `convertToAssets(10^18)` returns. */
fun vaultMicros(assets: BigInteger, assetDecimals: Int): Long =
    assets.multiply(BigInteger.valueOf(ONE_DOLLAR_MICROS)).divide(BigInteger.TEN.pow(assetDecimals)).toLong()

/** The unsigned number in a 32-byte hex word, such as an `eth_call` result. */
fun hexWord(hex: String): BigInteger? {
    val digits = hex.removePrefix("0x")
    if (digits.isEmpty() || digits.length > 64 || !digits.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
    return BigInteger(digits, 16)
}

/** The ABI encoding of one address or number argument. */
fun word(value: String): String = value.removePrefix("0x").lowercase().padStart(64, '0')

/** Dollars from cents with thousands separators, such as "$1,234,567". */
fun dollars(cents: Long): String = "$" + "%,d".format(Locale.US, (cents + 50) / 100)

/** A short signed amount for a flow, such as "+$7.1k", "−$950", or "$0". */
fun flow(cents: Long, signed: Boolean): String {
    val dollars = Math.abs(cents) / 100.0
    val sign = when {
        cents <= -50 -> "−"
        signed && cents >= 50 -> "+"
        else -> ""
    }
    val amount = if (dollars >= 999.95) "%.1fk".format(Locale.US, dollars / 1000) else "%,d".format(Locale.US, Math.round(dollars))
    return "$sign\$$amount"
}

/** A large dollar amount in millions, such as "$38.1M". */
fun millions(dollars: Long): String = "$" + BigDecimal(dollars).movePointLeft(6).setScale(1, RoundingMode.HALF_UP).toPlainString() + "M"

/** A token price with four significant digits, such as "$0.009509". */
fun price(nanos: Long): String {
    val value = BigDecimal(nanos).movePointLeft(9)
    if (value.signum() == 0) return "$0"
    return "$" + value.round(java.math.MathContext(4, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString()
}
