package zkportals.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateFormat
import android.text.style.ForegroundColorSpan
import android.widget.RemoteViews

private const val REFRESH = "zkportals.widget.REFRESH"

const val GREY = 0xFF8A93A6.toInt()
const val WHITE = 0xFFE6E9F0.toInt()
const val RED = 0xFFE06C75.toInt()
const val PURPLE = 0xFFC678DD.toInt()
const val GREEN = 0xFF98C379.toInt()

/**
 * The home-screen widget. It shows the AZTEC market data, the total of the portals, the V6 portals, a line, and the V5
 * portals, with the flows of the last 24 hours. WorkManager refreshes it. A tap on ↻, or anywhere on the widget, asks
 * for a refresh at once.
 */
class PortalsWidget : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        Schedule.periodic(context)
        Schedule.now(context)
    }

    override fun onDisabled(context: Context) = Schedule.stop(context)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        renderAll(context)
        Schedule.periodic(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        // The status shows "refreshing" until the worker draws the new values.
        if (intent.action == REFRESH && Schedule.now(context)) renderAll(context, refreshing = true)
    }

    companion object {
        fun renderAll(context: Context, refreshing: Boolean = false) {
            val manager = AppWidgetManager.getInstance(context)
            manager.updateAppWidget(ComponentName(context, PortalsWidget::class.java), views(context, Store.read(context), refreshing))
        }

        fun views(context: Context, snapshot: Snapshot?, refreshing: Boolean = false): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget)
            views.setOnClickPendingIntent(R.id.root, refreshIntent(context))
            views.setOnClickPendingIntent(R.id.refresh, refreshIntent(context))
            views.removeAllViews(R.id.rows)
            if (snapshot == null) {
                views.setTextViewText(R.id.market, colored("AZTEC " to GREY, "…" to WHITE))
                views.setTextViewText(R.id.total, colored("zk.money portals" to GREY))
                views.setTextViewText(R.id.status, colored("loading" to GREY))
                views.setTextViewText(R.id.flows, colored("24h flows …" to GREY))
                views.setTextViewText(R.id.net, "")
                return views
            }
            val market = snapshot.market
            val marketColor = if (snapshot.marketStale) GREY else WHITE
            views.setTextViewText(
                R.id.market,
                if (market == null) {
                    colored("AZTEC " to GREY, "err" to RED)
                } else {
                    colored(
                        "AZTEC " to GREY, price(market.priceNanos) to if (snapshot.marketStale) GREY else PURPLE,
                        "  MC " to GREY, millions(market.capDollars) to marketColor,
                        "  FDV " to GREY, millions(market.fdvDollars) to marketColor,
                    )
                },
            )
            val anyStale = snapshot.balances.values.any { it.stale } || snapshot.balances.size < PORTALS.size
            views.setTextViewText(
                R.id.total,
                colored("Portal TVL " to GREY, dollars(snapshot.totalCents) to if (anyStale) GREY else WHITE),
            )
            val time = DateFormat.getTimeFormat(context).format(snapshot.at)
            views.setTextViewText(
                R.id.status,
                when {
                    refreshing -> colored("refreshing" to GREY)
                    snapshot.errors.isEmpty() -> colored(time to GREY)
                    else -> colored("err " to RED, time to GREY)
                },
            )
            val flows = snapshot.totalFlows
            if (flows == null) {
                views.setTextViewText(R.id.flows, colored("24h flows " to GREY, "—" to GREY))
                views.setTextViewText(R.id.net, "")
            } else {
                val stale = flows.stale || snapshot.flows.size < PORTALS.size
                views.setTextViewText(
                    R.id.flows,
                    colored(
                        "24h in " to GREY, "${flow(flows.inCents, false)} (${flows.inCount})" to if (stale) GREY else GREEN,
                        " out " to GREY, "${flow(flows.outCents, false)} (${flows.outCount})" to if (stale) GREY else RED,
                    ),
                )
                views.setTextViewText(R.id.net, colored(flow(flows.netCents, true) to if (stale) GREY else netColor(flows.netCents)))
            }
            // V6 portals first, then V5. Each group goes from the largest balance down.
            val ordered = PORTALS.sortedWith(
                compareBy<Portal> { it.version == Version.V5 }.thenByDescending { snapshot.balances[it.address]?.cents ?: -1 },
            )
            var previous: Version? = null
            for (portal in ordered) {
                if (previous != null && previous != portal.version) {
                    views.addView(R.id.rows, RemoteViews(context.packageName, R.layout.divider))
                }
                previous = portal.version
                val balance = snapshot.balances[portal.address]
                val row = RemoteViews(context.packageName, R.layout.row)
                val color = if (balance == null || balance.stale) GREY else WHITE
                row.setTextViewText(R.id.name, colored(portal.name to color))
                row.setTextViewText(R.id.value, colored((balance?.let { dollars(it.cents) } ?: "—") to color))
                // The net flow shows only when the portal had a deposit or a withdrawal, as in the older widget.
                val portalFlows = snapshot.flows[portal.address]
                row.setTextViewText(
                    R.id.flow,
                    if (portalFlows == null || !portalFlows.any) {
                        ""
                    } else {
                        colored(flow(portalFlows.netCents, true) to if (portalFlows.stale) GREY else netColor(portalFlows.netCents))
                    },
                )
                views.addView(R.id.rows, row)
            }
            return views
        }

        private fun netColor(cents: Long) = when {
            cents >= 50 -> GREEN
            cents <= -50 -> RED
            else -> WHITE
        }

        private fun refreshIntent(context: Context) = PendingIntent.getBroadcast(
            context, 0, Intent(context, PortalsWidget::class.java).setAction(REFRESH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun colored(vararg parts: Pair<String, Int>): CharSequence {
            val text = SpannableStringBuilder()
            for ((part, color) in parts) {
                val start = text.length
                text.append(part)
                text.setSpan(ForegroundColorSpan(color), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return text
        }
    }
}
