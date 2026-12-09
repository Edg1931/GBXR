package com.gbxr.app.xr

import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * The one card that sits above the selected bot: name, thought, the live
 * conversation, and Talk / Done / Close / Sign out. Not a panel across the room.
 */
class OverheadCard(
    activity: ComponentActivity,
    private val onTalk: (String) -> Unit,
    private val onDone: (String) -> Unit,
    private val onClose: (String) -> Unit,
    private val onType: (String, String) -> Unit,
    private val onSignOut: () -> Unit,
) {
    private val nameView = label(activity, 22f, Typeface.BOLD, Color.WHITE)
    private val thoughtView = label(activity, 18f, Typeface.ITALIC, Color.parseColor("#FDE68A"))
    private val historyView = label(activity, 16f, Typeface.NORMAL, Color.parseColor("#E5E7EB"))
    private val liveView = label(activity, 16f, Typeface.NORMAL, Color.WHITE)
    private val field = EditText(activity).apply {
        hint = "Type instead"
        setHintTextColor(Color.parseColor("#9CA3AF"))
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setBackgroundColor(Color.parseColor("#33FFFFFF"))
        inputType = InputType.TYPE_CLASS_TEXT
        isSingleLine = true
    }
    private var botId: String = ""

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(24, 20, 24, 20)
        setBackgroundColor(Color.parseColor("#E6161B22"))
        addView(nameView)
        addView(thoughtView)
        addView(ScrollView(activity).apply {
            addView(historyView)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                220,
            )
        })
        addView(liveView)
        addView(field)
        addView(row(activity, "Send") {
            val text = field.text?.toString().orEmpty()
            field.setText("")
            if (botId.isNotEmpty()) onType(botId, text)
        })
        addView(row(activity, "Talk") { if (botId.isNotEmpty()) onTalk(botId) })
        addView(row(activity, "Done") { if (botId.isNotEmpty()) onDone(botId) })
        addView(row(activity, "Close") { if (botId.isNotEmpty()) onClose(botId) })
        addView(row(activity, "Sign out", onSignOut))
    }

    fun show(
        id: String,
        name: String,
        thinking: Boolean,
        history: String,
        userLive: String,
        botLive: String,
    ) {
        botId = id
        nameView.text = name
        thoughtView.text = if (thinking) "…" else ""
        thoughtView.visibility = if (thinking) View.VISIBLE else View.GONE
        historyView.text = history
        liveView.text = buildString {
            if (userLive.isNotBlank()) append("You: ").append(userLive).append('\n')
            if (botLive.isNotBlank()) append(name).append(": ").append(botLive)
        }
    }

    private fun row(activity: ComponentActivity, title: String, click: () -> Unit) = Button(activity).apply {
        text = title
        setOnClickListener { click() }
    }

    private fun label(activity: ComponentActivity, sp: Float, style: Int, color: Int) = TextView(activity).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTypeface(typeface, style)
        setTextColor(color)
        gravity = Gravity.START
    }
}
