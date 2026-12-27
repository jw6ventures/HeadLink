package com.jw6ventures.headlink

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The search screen's filters as two rows of chips: what is one tap (gas, food, shop, open
 * now), then what is chosen from a list (type, where, distance). The choices are held here
 * and nowhere else, so they end with the screen.
 */
class SearchFilterBar(
    private val activity: Activity,
    private val ui: PhoneViews,
    private val unit: SpeedUnit,
    private val points: () -> SearchPoints,
    /** The filters changed: search again. */
    private val onChange: () -> Unit,
) {
    var filters = SearchFilters.NONE
        private set

    private val categories = listOf(
        PoiKind.GAS to R.string.search_gas, PoiKind.FOOD to R.string.search_food, PoiKind.SHOP to R.string.search_shop,
    ).associate { (kind, label) ->
        kind to chip(label) { change(filters.withCategory(kind.takeIf { filters.category != kind })) }
    }
    private val openNow = chip(R.string.search_open_now) { change(filters.withOpenNow(!filters.openNow)) }
    private val type = chip(R.string.search_type) { chooseType() }
    private val where = chip(R.string.search_where) { chooseWhere() }
    private val distance = chip(R.string.search_distance) { chooseDistance() }
    private val clear = chip(R.string.search_clear_short) { clear() }
        .apply { contentDescription = activity.getString(R.string.search_clear_filters) }

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(line(categories.values + openNow))
        addView(line(listOf(type, where, distance, clear)))
    }

    init {
        render()
    }

    fun clear() = change(SearchFilters.NONE)

    /** Drops a choice that has gone, such as the route's when the route was cleared. */
    fun refresh() {
        filters = filters.fitting(points())
        render()
    }

    private fun change(to: SearchFilters) {
        if (to == filters) return
        PhoneSearch.filtered(filters, to)
        filters = to
        render()
        onChange()
    }

    private fun render() {
        categories.forEach { (kind, chip) -> mark(chip, filters.category == kind) }
        mark(openNow, filters.openNow)
        list(type, R.string.search_type, typeLabel(filters.type), filters.type != null)
        list(where, R.string.search_where, whereLabel(filters.where, filters.town), filters.where != SearchWhere.NEAR_ME)
        list(distance, R.string.search_distance, distanceLabel(filters.maxMetres), filters.maxMetres != null)
        clear.visibility = if (filters.any) View.VISIBLE else View.GONE
    }

    private fun typeLabel(type: ResultType?): String = activity.getString(
        when (type) {
            null -> R.string.search_type_any
            ResultType.ADDRESSES -> R.string.search_type_addresses
            ResultType.PLACES -> R.string.search_type_places
            ResultType.CITIES -> R.string.search_type_cities
            ResultType.SAVED -> R.string.search_type_saved
        },
    )

    private fun whereLabel(where: SearchWhere, town: SearchArea.Town?): String = when (where) {
        SearchWhere.NEAR_ME -> activity.getString(R.string.search_where_me)
        SearchWhere.TOWN -> if (town == null) activity.getString(R.string.search_where_town) else activity.getString(R.string.search_where_in, town.name)
        SearchWhere.NEAR_DESTINATION -> activity.getString(R.string.search_where_destination)
        SearchWhere.ALONG_ROUTE -> activity.getString(R.string.search_where_route)
    }

    private fun distanceLabel(metres: Double?): String {
        val chosen = SearchFilters.distances(unit).firstOrNull { SearchFilters.metres(it, unit) == metres }
            ?: return activity.getString(R.string.search_distance_any)
        return activity.getString(R.string.search_distance_within, "$chosen ${if (unit == SpeedUnit.MPH) "mi" else "km"}")
    }

    private fun chooseType() {
        val types = listOf(null) + ResultType.entries
        choose(R.string.search_type, types.map(::typeLabel), types.indexOf(filters.type)) { change(filters.withType(types[it])) }
    }

    /** Near the destination and along the route are offered only while there is one. */
    private fun chooseWhere() {
        val now = points()
        val choices = SearchWhere.entries.filter {
            when (it) {
                SearchWhere.NEAR_DESTINATION -> now.destination != null
                SearchWhere.ALONG_ROUTE -> now.route != null
                else -> true
            }
        }
        choose(R.string.search_where, choices.map { whereLabel(it, null) }, choices.indexOf(filters.where)) {
            if (choices[it] == SearchWhere.TOWN) askTown() else change(filters.copy(where = choices[it], town = null))
        }
    }

    private fun chooseDistance() {
        if (!filters.measures(points())) {
            explainNoLocation()
            return
        }
        val metres = listOf(null) + SearchFilters.distances(unit).map { SearchFilters.metres(it, unit) }
        choose(R.string.search_distance, metres.map(::distanceLabel), metres.indexOf(filters.maxMetres)) {
            change(filters.copy(maxMetres = metres[it]))
        }
    }

    /** No distance to choose while there is nothing to measure it from; one chosen before can be let go. */
    private fun explainNoLocation() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.search_distance)
            .setMessage(R.string.search_no_location)
            .setPositiveButton(R.string.search_where) { _, _ -> chooseWhere() }
            .setNegativeButton(android.R.string.cancel, null)
            .apply {
                if (filters.maxMetres != null) setNeutralButton(R.string.search_distance_any) { _, _ -> change(filters.copy(maxMetres = null)) }
            }
            .show()
    }

    private fun choose(title: Int, labels: List<String>, current: Int, pick: (Int) -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), current) { dialog, index ->
                dialog.dismiss()
                pick(index)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Asks for a town and looks it up in the maps; the dialog stays, saying so, when none has it. */
    private fun askTown() {
        val input = EditText(activity).apply {
            setHint(R.string.search_town_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            privateInput()
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.search_town_title)
            .setView(FrameLayout(activity).apply {
                setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0)
                addView(input)
            })
            .setPositiveButton(R.string.search_title, null)
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        val find = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        // Set after show(): a listener given to the builder would close the dialog on a miss too.
        find.setOnClickListener {
            val name = input.text.toString().trim()
            if (name.isEmpty()) return@setOnClickListener
            find.isEnabled = false
            PhoneSearch.town(activity, name, points().here) { town ->
                if (activity.isDestroyed || !dialog.isShowing) return@town
                find.isEnabled = true
                if (town == null) {
                    input.error = activity.getString(R.string.search_town_unknown, name)
                } else {
                    dialog.dismiss()
                    change(filters.copy(where = SearchWhere.TOWN, town = SearchArea.Town(town.name, town.latitude, town.longitude)))
                }
            }
        }
        input.requestFocus()
    }

    private fun line(chips: List<View>): View = HorizontalScrollView(activity).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPadding(ui.dp(12), 0, ui.dp(12), 0)
        addView(LinearLayout(activity).apply { chips.forEach { addView(it) } })
    }

    /** A chip 36 dp tall inside a 48 dp target. */
    private fun chip(label: Int, action: () -> Unit): TextView = TextView(activity).apply {
        setText(label)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        gravity = Gravity.CENTER
        minHeight = ui.dp(48)
        minWidth = ui.dp(48)
        setPadding(ui.dp(14), 0, ui.dp(14), 0)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginEnd = ui.dp(8) }
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
        setOnClickListener { action() }
        mark(this, false)
    }

    /** A chip that opens a list: its choice on it, a ▾ after it, and what it filters read aloud. */
    private fun list(chip: TextView, name: Int, choice: String, on: Boolean) {
        chip.text = activity.getString(R.string.search_chip_list, choice)
        chip.contentDescription = activity.getString(R.string.search_filter_state, activity.getString(name), choice)
        mark(chip, on)
    }

    private fun mark(chip: TextView, on: Boolean) {
        val fill = GradientDrawable().apply {
            cornerRadius = ui.dp(18).toFloat()
            setColor(activity.getColor(if (on) R.color.accent else R.color.chip))
        }
        val text = activity.getColor(if (on) R.color.on_accent else R.color.tab_text)
        val ripple = ColorStateList.valueOf((text and 0x00FFFFFF) or (0x33 shl 24))
        chip.background = InsetDrawable(RippleDrawable(ripple, fill, null), 0, ui.dp(6), 0, ui.dp(6))
        // A background brings its own padding with it.
        chip.setPadding(ui.dp(14), 0, ui.dp(14), 0)
        chip.setTextColor(text)
        chip.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        chip.isSelected = on
    }
}
