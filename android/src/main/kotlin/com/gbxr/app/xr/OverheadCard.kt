package com.gbxr.app.xr

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * A cloud above the selected bot, with a tail of circles down toward its head.
 * Talk, send, done, and close sit in the same bubble. Sign out does not.
 */
class OverheadCard(
    activity: ComponentActivity,
    private val onTalk: (String) -> Unit,
    private val onDone: (String) -> Unit,
    private val onClose: (String) -> Unit,
    private val onType: (String, String) -> Unit,
) {
    private val nameView = label(activity, 18f, Typeface.BOLD)
    private val thoughtView = label(activity, 16f, Typeface.ITALIC).apply { setTextColor(Color.parseColor("#FDE68A")) }
    private val historyView = label(activity, 14f, Typeface.NORMAL)
    private val liveView = label(activity, 14f, Typeface.NORMAL)
    private val field = EditText(activity).apply {
        hint = "Type"
        setHintTextColor(Color.parseColor("#9CA3AF"))
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        background = round(Color.parseColor("#33FFFFFF"), 40f)
        inputType = InputType.TYPE_CLASS_TEXT
        isSingleLine = true
        setPadding(20, 8, 20, 8)
    }
    private var botId: String = ""

    private val bubble = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(28, 22, 28, 18)
        background = round(Color.parseColor("#F01B2430"), 80f)
        addView(nameView)
        addView(thoughtView)
        addView(historyView)
        addView(liveView)
        addView(field)
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(chip(activity, "Mic") { if (botId.isNotEmpty()) onTalk(botId) })
            addView(chip(activity, "Send") {
                val text = field.text?.toString().orEmpty()
                field.setText("")
                if (botId.isNotEmpty()) onType(botId, text)
            })
            addView(chip(activity, "Done") { if (botId.isNotEmpty()) onDone(botId) })
            addView(chip(activity, "Close") { if (botId.isNotEmpty()) onClose(botId) })
        })
    }

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundColor(Color.TRANSPARENT)
        addView(bubble)
        addView(dot(activity, 18))
        addView(dot(activity, 12))
        addView(dot(activity, 8))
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
            if (userLive.isNotBlank()) append("You: ").append(userLive)
            if (botLive.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(name).append(": ").append(botLive)
            }
        }
    }

    private fun chip(activity: ComponentActivity, title: String, click: () -> Unit) = TextView(activity).apply {
        text = title
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        gravity = Gravity.CENTER
        background = round(Color.parseColor("#FF3B4252"), 48f)
        setPadding(22, 10, 22, 10)
        setOnClickListener { click() }
    }

    private fun dot(activity: ComponentActivity, size: Int) = View(activity).apply {
        background = round(Color.parseColor("#F01B2430"), 40f)
        layoutParams = LinearLayout.LayoutParams(size, size).apply { topMargin = 4; gravity = Gravity.CENTER_HORIZONTAL }
    }

    private fun label(activity: ComponentActivity, sp: Float, style: Int) = TextView(activity).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTypeface(typeface, style)
        setTextColor(Color.WHITE)
    }

    private fun round(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }
}
