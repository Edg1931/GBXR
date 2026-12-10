package com.gbxr.app.xr

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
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
 * A thought cloud that pops out of the selected bot's head: a puffy cloud with
 * the running conversation inside, and three shrinking circles trailing down
 * to the bot. Mic, send, done and close sit inside the cloud. Sign out does not.
 */
class OverheadCard(
    activity: ComponentActivity,
    private val onTalk: (String) -> Unit,
    private val onDone: (String) -> Unit,
    private val onClose: (String) -> Unit,
    private val onType: (String, String) -> Unit,
) {
    private val nameView = label(activity, 11f, Typeface.BOLD).apply { setTextColor(INK) }
    private val thoughtView = label(activity, 11f, Typeface.ITALIC).apply { setTextColor(Color.parseColor("#6B7280")) }
    private val historyView = label(activity, 9.5f, Typeface.NORMAL).apply { setTextColor(INK) }
    private val liveView = label(activity, 9.5f, Typeface.ITALIC).apply { setTextColor(Color.parseColor("#374151")) }
    private val statusView = label(activity, 8f, Typeface.NORMAL).apply { setTextColor(Color.parseColor("#B45309")) }
    private val meterView = label(activity, 9f, Typeface.NORMAL).apply {
        setTextColor(Color.parseColor("#047857"))
        visibility = View.GONE
    }
    private val field = EditText(activity).apply {
        hint = "Type a thought…"
        setHintTextColor(Color.parseColor("#9CA3AF"))
        setTextColor(INK)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
        background = round(Color.parseColor("#FFF1F5F9"), 40f)
        inputType = InputType.TYPE_CLASS_TEXT
        isSingleLine = true
        setPadding(16, 4, 16, 4)
    }
    private var botId: String = ""

    private val bubble = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        // Room for the puffs around the edge of the cloud.
        setPadding(44, 34, 44, 30)
        background = CloudDrawable()
        addView(nameView)
        addView(thoughtView)
        addView(historyView)
        addView(liveView)
        addView(statusView)
        addView(meterView)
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
        addView(bubble, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        // The thought trail: big, medium, small, down toward the head.
        addView(dot(activity, 22, 0))
        addView(dot(activity, 14, 14))
        addView(dot(activity, 9, 24))
    }

    fun show(
        id: String,
        name: String,
        thinking: Boolean,
        history: String,
        userLive: String,
        botLive: String,
        status: String = "",
    ) {
        botId = id
        nameView.text = name
        thoughtView.text = if (thinking) "thinking…" else ""
        thoughtView.visibility = if (thinking) View.VISIBLE else View.GONE
        historyView.text = history
        historyView.visibility = if (history.isBlank()) View.GONE else View.VISIBLE
        liveView.text = buildString {
            if (userLive.isNotBlank()) append("You: ").append(userLive)
            if (botLive.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(name).append(": ").append(botLive)
            }
        }
        liveView.visibility = if (liveView.text.isNullOrBlank()) View.GONE else View.VISIBLE
        statusView.text = status
        statusView.visibility = if (status.isBlank()) View.GONE else View.VISIBLE
    }

    /** A tiny mic meter: "Mic ▮▮▮▯▯▯▯▯". Flat at zero means no audio is arriving. -1 hides it. */
    fun setMicLevel(level: Float) {
        if (level < 0f) {
            meterView.visibility = View.GONE
            return
        }
        val bars = (level.coerceIn(0f, 1f) * 10).toInt()
        meterView.text = "Mic " + "▮".repeat(bars) + "▯".repeat(10 - bars) + if (level == 0f) "  (no sound)" else ""
        meterView.visibility = View.VISIBLE
    }

    private fun chip(activity: ComponentActivity, title: String, click: () -> Unit) = TextView(activity).apply {
        text = title
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
        gravity = Gravity.CENTER
        background = round(Color.parseColor("#FF4B5563"), 40f)
        setPadding(14, 5, 14, 5)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(4, 6, 4, 0) }
        setOnClickListener { click() }
    }

    private fun dot(activity: ComponentActivity, size: Int, offsetX: Int) = View(activity).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(CLOUD)
            setStroke(2, EDGE)
        }
        layoutParams = LinearLayout.LayoutParams(size, size).apply {
            topMargin = 3
            gravity = Gravity.CENTER_HORIZONTAL
            leftMargin = offsetX
        }
    }

    private fun label(activity: ComponentActivity, sp: Float, style: Int) = TextView(activity).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTypeface(typeface, style)
        gravity = Gravity.CENTER_HORIZONTAL
    }

    private fun round(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    /** A puffy cloud: a rounded core with circles ("puffs") all around its edge. */
    private class CloudDrawable : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CLOUD; style = Paint.Style.FILL }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = EDGE; style = Paint.Style.STROKE; strokeWidth = 2.5f }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            val r = minOf(b.width(), b.height()) * 0.16f
            val core = RectF(b.left + r, b.top + r, b.right - r, b.bottom - r)
            val path = Path().apply { addRoundRect(core, r, r, Path.Direction.CW) }
            val puffs = Path()
            fun puff(cx: Float, cy: Float, rr: Float) = puffs.addCircle(cx, cy, rr, Path.Direction.CW)
            val across = maxOf(2, (core.width() / (r * 1.3f)).toInt())
            for (i in 0..across) {
                val x = core.left + core.width() * i / across
                val wobble = if (i % 2 == 0) 1f else 0.82f
                puff(x, core.top, r * wobble)
                puff(x, core.bottom, r * (1.8f - wobble))
            }
            val down = maxOf(1, (core.height() / (r * 1.3f)).toInt())
            for (j in 0..down) {
                val y = core.top + core.height() * j / down
                puff(core.left, y, r * 0.9f)
                puff(core.right, y, r * 0.9f)
            }
            path.op(puffs, Path.Op.UNION)
            canvas.drawPath(path, fill)
            canvas.drawPath(path, stroke)
        }

        override fun setAlpha(alpha: Int) { fill.alpha = alpha; stroke.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { fill.colorFilter = colorFilter; stroke.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private companion object {
        val CLOUD = Color.parseColor("#F7FFFFFF")
        val EDGE = Color.parseColor("#FFCBD5E1")
        val INK = Color.parseColor("#111827")
    }
}
