package com.gbxr.app.xr

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.gbxr.core.office.ProjectBoard
import com.gbxr.core.office.ProjectBoardText

/** Plain Android views for the office board, the projects panel and the handoff pieces. */
internal object OfficeViews {
    fun pill(context: Context, text: String, sp: Float, color: String = "#CC1B2430", onClick: (() -> Unit)? = null) =
        TextView(context).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            gravity = Gravity.CENTER
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(14, 6, 14, 6)
            background = GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = 40f }
            if (onClick != null) setOnClickListener { onClick() }
        }

    /** Marker-style text drawn on the whiteboard itself. Tap opens the panel. */
    fun boardFace(context: Context, onClick: () -> Unit) = TextView(context).apply {
        setTextColor(Color.parseColor("#1F2A44"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        typeface = Typeface.create("casual", Typeface.BOLD)
        setPadding(10, 6, 10, 6)
        setBackgroundColor(Color.parseColor("#F7F9FB"))
        text = "PROJECTS\n(tap)"
        setOnClickListener { onClick() }
    }

    fun boardText(board: ProjectBoard): String =
        "PROJECTS\n" + ProjectBoardText.boardLines(board).joinToString("\n")

    /** The readable panel: title, one block per project, source line, close. */
    class ProjectsPanel(private val context: Context, onClose: () -> Unit) {
        private val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        private val source = TextView(context).apply {
            setTextColor(Color.parseColor("#9FB3C8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
        }
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 16, 22, 16)
            background = GradientDrawable().apply { setColor(Color.parseColor("#E6111827")); cornerRadius = 36f }
            val header = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = "Projects"
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.DEFAULT_BOLD
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(pill(context, "Close", 10f, "#CC374151") { onClose() })
            }
            addView(header)
            addView(source)
            addView(ScrollView(context).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        fun show(board: ProjectBoard?, message: String = "") {
            list.removeAllViews()
            if (board == null) {
                source.text = message.ifBlank { "Loading\u2026" }
                return
            }
            val now = System.currentTimeMillis()
            source.text = ProjectBoardText.sourceLine(board, now) + if (message.isNotBlank()) " \u00b7 $message" else ""
            for ((title, detail) in ProjectBoardText.panelRows(board, now)) {
                list.addView(TextView(context).apply {
                    text = title
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, 10, 0, 0)
                })
                list.addView(TextView(context).apply {
                    text = detail
                    setTextColor(Color.parseColor("#D1D5DB"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                })
            }
        }
    }

    /** "working... 40%" as a little bar for the thought bubble. */
    fun progressBar(progress: Float, cells: Int = 10): String {
        val filled = (progress.coerceIn(0f, 1f) * cells).toInt()
        return "\u2593".repeat(filled) + "\u2591".repeat(cells - filled)
    }
}
