package com.jw6ventures.headlink

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.time.ZoneId

/** The search screen's rows: what a result is, its name, where it is, and whether it is what was asked for. */
class SearchResults(
    private val activity: Activity,
    private val ui: PhoneViews,
    private val unit: SpeedUnit,
) : BaseAdapter() {
    private val words = dashboardWords(activity.resources)
    private var results: List<Suggestion> = emptyList()
    private val markers = PoiKind.entries.associateWith { lazy { PoiMarkerArt.draw(it, ui.dp(28)) } }

    fun show(found: List<Suggestion>) {
        results = found
        notifyDataSetChanged()
    }

    override fun getCount(): Int = results.size

    override fun getItem(position: Int): Suggestion = results[position]

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, recycled: View?, parent: ViewGroup?): View {
        val row = recycled as? RowView ?: RowView()
        val result = results[position]
        row.show(result, SearchRow.of(result, unit, System.currentTimeMillis(), ZoneId.systemDefault(), words))
        return row
    }

    private inner class RowView : LinearLayout(activity) {
        private val icon = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_INSIDE }
        private val title = ui.primary(TextView(activity)).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val secondary = ui.caption().apply {
            setPadding(0, 0, 0, 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        private val mark = small().apply {
            setText(R.string.search_not_exact)
            setTextColor(activity.getColor(R.color.on_not_exact))
            background = GradientDrawable().apply {
                cornerRadius = ui.dp(6).toFloat()
                setColor(activity.getColor(R.color.not_exact))
            }
            setPadding(ui.dp(8), ui.dp(2), ui.dp(8), ui.dp(2))
        }
        private val reason = small().apply { setTextColor(activity.getColor(R.color.on_not_exact)) }
        private val distance = ui.primary(small()).apply { gravity = Gravity.END }
        private val hours = small().apply { gravity = Gravity.END }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = ui.dp(64)
            setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
            addView(icon, LayoutParams(ui.dp(28), ui.dp(28)).apply { marginEnd = ui.dp(14) })
            addView(
                column(title, secondary).apply {
                    addView(mark, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(6) })
                    addView(reason, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ui.dp(2) })
                },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(
                column(distance, hours).apply { gravity = Gravity.END },
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = ui.dp(10) },
            )
        }

        fun show(result: Suggestion, row: SearchRow) {
            showIcon(result)
            title.text = row.title
            secondary.orGone(row.secondary)
            distance.orGone(row.distance)
            hours.orGone(row.hours.orEmpty())
            hours.setTextColor(activity.getColor(if (row.closed) R.color.closed_now else R.color.open_now))
            mark.visibility = if (row.callOut != null) View.VISIBLE else View.GONE
            reason.orGone(row.callOut.orEmpty())
            // One sentence for TalkBack, the call-out right after the name it qualifies.
            contentDescription = listOfNotNull(
                activity.getString(kindName(result.kind)), row.title,
                row.callOut?.let { "${activity.getString(R.string.search_not_exact)}: $it" },
                row.secondary, row.distance, row.hours,
            ).filter { it.isNotEmpty() }.joinToString(", ")
        }

        private fun showIcon(result: Suggestion) {
            val kind = result.poi?.kind
            if (kind != null) {
                icon.imageTintList = null
                icon.setImageBitmap(markers.getValue(kind).value)
            } else {
                icon.imageTintList = ColorStateList.valueOf(activity.getColor(R.color.accent))
                icon.setImageResource(kindIcon(result.kind))
            }
        }
    }

    private fun small() = TextView(activity).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f) }

    private fun column(vararg views: View) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        views.forEach { addView(it) }
    }

    private fun TextView.orGone(value: String) {
        text = value
        visibility = if (value.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun kindIcon(kind: SuggestionKind): Int = when (kind) {
        SuggestionKind.POI -> R.drawable.ic_place
        SuggestionKind.CITY, SuggestionKind.POSTCODE -> R.drawable.ic_city
        SuggestionKind.FAVORITE -> R.drawable.ic_favorite
        SuggestionKind.RECENT -> R.drawable.ic_recent
        else -> R.drawable.ic_address
    }

    private fun kindName(kind: SuggestionKind): Int = when (kind) {
        SuggestionKind.POI -> R.string.search_kind_place
        SuggestionKind.CITY, SuggestionKind.POSTCODE -> R.string.search_kind_city
        SuggestionKind.FAVORITE -> R.string.search_kind_favorite
        SuggestionKind.RECENT -> R.string.search_kind_recent
        else -> R.string.search_kind_address
    }
}
