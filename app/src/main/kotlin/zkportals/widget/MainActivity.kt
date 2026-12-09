package zkportals.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView

/** A short help screen: how to add the widget, a button that pins it, and a refresh button. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main)
        val manager = getSystemService(AppWidgetManager::class.java)
        val pin = findViewById<Button>(R.id.pin)
        if (manager.isRequestPinAppWidgetSupported) {
            pin.setOnClickListener { manager.requestPinAppWidget(ComponentName(this, PortalsWidget::class.java), null, null) }
        } else {
            pin.visibility = View.GONE
        }
        findViewById<Button>(R.id.refresh).setOnClickListener {
            Schedule.now(this)
            findViewById<TextView>(R.id.note).setText(R.string.refresh_asked)
        }
    }
}
