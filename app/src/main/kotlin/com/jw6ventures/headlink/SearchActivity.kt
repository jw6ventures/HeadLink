package com.jw6ventures.headlink

import android.app.Activity
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.time.ZoneId

/**
 * The full-screen destination search opened from Home (docs/phone-app.md, "Search").
 *
 * A pick sets the destination as every other way of choosing one does ([Navigation.set]) and
 * closes the screen; Back closes it and changes nothing. What is typed, filtered and found
 * lives in these views only: not saved with the screen's state, logged, or reported, and the
 * keyboard is asked not to learn from it.
 */
class SearchActivity : Activity() {
    private val ui by lazy { PhoneViews(this) }
    private val unit by lazy { AppSettings.load(this).speedUnit }
    private val rows by lazy { SearchResults(this, ui, unit) }
    private val filterBar by lazy { SearchFilterBar(this, ui, unit, ::points) { search(0) } }
    private lateinit var input: EditText
    private lateinit var clearButton: View
    private lateinit var busy: ProgressBar
    private lateinit var goButton: TextView
    private lateinit var noteCard: View
    private lateinit var noteText: TextView
    private lateinit var noteClear: View
    private lateinit var list: ListView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(inputRow())
            addView(filterBar.view)
            addView(goRow())
            addView(note())
            addView(resultList(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
                insets
            }
        }
        setContentView(content)
        input.requestFocus()
    }

    override fun onStart() {
        super.onStart()
        ObfLibrary.hold(MAPS_HOLDER, true)
        if (ObfLibrary.chosen(this)) SearchEngine.warm(this, points().here)
        filterBar.refresh()
        search(0)
    }

    override fun onStop() {
        PhoneSearch.cancel()
        ObfLibrary.hold(MAPS_HOLDER, false)
        super.onStop()
    }

    private fun inputRow(): View {
        input = EditText(this).apply {
            setHint(R.string.search_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            privateInput()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            background = null
            minHeight = ui.dp(56)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                override fun afterTextChanged(s: Editable?) = search(PhoneSearch.DEBOUNCE_MS)
            })
            setOnEditorActionListener { _, _, _ ->
                if (goButton.visibility == View.VISIBLE) goTyped() else {
                    hideKeyboard()
                    search(0)
                }
                true
            }
        }
        busy = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = View.INVISIBLE
        }
        clearButton = icon(R.drawable.ic_clear, R.string.search_clear_text) { input.setText("") }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
            addView(icon(R.drawable.ic_back, R.string.search_back) { finish() })
            addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(busy, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
            addView(clearButton)
        }
    }

    private fun icon(image: Int, description: Int, action: () -> Unit): View = ImageView(this).apply {
        setImageResource(image)
        imageTintList = getColorStateList(R.color.tab_text)
        scaleType = ImageView.ScaleType.CENTER
        contentDescription = getString(description)
        ui.touchable(this)
        layoutParams = LinearLayout.LayoutParams(ui.dp(48), ui.dp(48))
        setOnClickListener { action() }
    }

    /** Shown instead of results while the text is itself a point, or two. */
    private fun goRow(): View {
        goButton = ui.primary(TextView(this)).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = ui.dp(64)
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8))
            compoundDrawablePadding = ui.dp(14)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_address, 0, 0, 0)
            compoundDrawableTintList = getColorStateList(R.color.accent)
            ui.touchable(this)
            visibility = View.GONE
            setOnClickListener { goTyped() }
        }
        return goButton
    }

    private fun note(): View {
        noteText = ui.body().apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        noteClear = android.widget.Button(this).apply {
            setText(R.string.search_clear_filters)
            setOnClickListener { filterBar.clear() }
        }
        noteCard = ui.card(noteText, noteClear).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { setMargins(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8)) }
        }
        return noteCard
    }

    private fun resultList(): View {
        list = ListView(this).apply {
            divider = null
            adapter = rows
            setOnItemClickListener { _, _, position, _ -> pick(rows.getItem(position)) }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                // The keyboard covers half the list; a finger on the list is done with it.
                override fun onScrollStateChanged(view: AbsListView?, state: Int) {
                    if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) hideKeyboard()
                }

                override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) = Unit
            })
        }
        return list
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun search(delayMs: Long) {
        val text = input.text.toString()
        clearButton.visibility = if (text.isEmpty()) View.INVISIBLE else View.VISIBLE
        val point = !PhoneSearch.looksLikeSearch(text)
        goButton.visibility = if (point) View.VISIBLE else View.GONE
        if (point) {
            goButton.setText(if (RouteRequest.parse(text) != null) R.string.search_go_two_points else R.string.search_go_point)
            PhoneSearch.cancel()
            busy.visibility = View.INVISIBLE
            noteCard.visibility = View.GONE
            rows.show(emptyList())
            return
        }
        busy.visibility = View.VISIBLE
        var first = true
        var from = points()
        val request = {
            from = points()
            filterBar.filters.request(text, from, saved(), System.currentTimeMillis(), ZoneId.systemDefault())
        }
        PhoneSearch.search(this, delayMs, request) { found, whole ->
            if (isDestroyed) return@search
            rows.show(found)
            if (first) list.setSelection(0)
            first = false
            busy.visibility = if (whole) View.INVISIBLE else View.VISIBLE
            showNote(filterBar.filters.note(found.size, text, ObfLibrary.chosen(this), from), whole)
        }
    }

    private fun showNote(note: SearchNote?, whole: Boolean) {
        val says = when {
            note == SearchNote.NO_MAPS -> R.string.search_no_maps
            note == SearchNote.NO_LOCATION -> R.string.search_no_location
            !whole -> R.string.search_reading
            else -> when (note) {
                null, SearchNote.NO_MAPS, SearchNote.NO_LOCATION -> null
                SearchNote.START -> R.string.search_start
                SearchNote.NOTHING -> R.string.search_nothing
                SearchNote.NOTHING_FILTERED -> R.string.search_nothing_filtered
                SearchNote.NOTHING_OPEN -> R.string.search_nothing_open
            }
        }
        noteCard.visibility = if (says == null) View.GONE else View.VISIBLE
        says?.let(noteText::setText)
        val filtered = whole && note in FILTERED_OUT
        noteClear.visibility = if (filtered) View.VISIBLE else View.GONE
    }

    /** The vehicle while projecting, else the phone's newest cached fix; and the trip, when there is one. */
    private fun points(): SearchPoints {
        val destination = Navigation.destination
        return SearchPoints(
            Navigation.vehicleFix?.invoke() ?: PhoneLocation.last(this)?.let { it.latitude to it.longitude },
            destination?.let { it.latitude to it.longitude },
            if (destination == null) null else routeAhead(),
        )
    }

    /** What is left of the route: from the vehicle's place on it, or all of it before the drive. */
    private fun routeAhead(): SearchArea.AlongRoute? {
        val (route, alongM) = Guide.aheadPosition()?.let { (follower, along) -> follower.route to along }
            ?: Routing.last?.route?.let { it to 0.0 }
            ?: return null
        val widthM = PoiSettings.load(this).corridorMiles * AheadSearch.METRES_PER_MILE
        return SearchArea.AlongRoute(AheadCorridor(route, alongM, Double.MAX_VALUE), widthM)
    }

    private fun saved(): List<SavedPlace> =
        Favorites.list(this).map { SavedPlace(it.name, it.latitude, it.longitude, recent = false) } +
            Favorites.recents(this).map { SavedPlace(it.name, it.latitude, it.longitude, recent = true) }

    /** The event log says which list a pick came from, never the place. */
    private fun pick(result: Suggestion) {
        PhoneSearch.picked(result)
        val (source, event) = when (result.kind) {
            SuggestionKind.FAVORITE -> DestinationSource.FAVORITE to "phone favorite tapped"
            SuggestionKind.RECENT -> DestinationSource.RECENT to "phone recent destination tapped"
            else -> DestinationSource.SEARCH to "search suggestion picked"
        }
        SessionController.note(event)
        leave(Navigation.set(this, Destination(result.latitude, result.longitude, result.label), source))
    }

    /**
     * Two points route between them. One, typed or in a pasted `geo:` URI or OsmAnd link, is a
     * destination, routed from wherever the vehicle or the phone is, the same as a share.
     */
    private fun goTyped() {
        val text = input.text.toString()
        val request = RouteRequest.parse(text)
        if (request != null) {
            Routing.request(this, request, DestinationSource.TYPED.label, "typed")
            leave(null)
            return
        }
        val parsed = DestinationParser.parseText(text)
        if (parsed is ParsedDestination.Found) leave(Navigation.set(this, parsed.destination, DestinationSource.TYPED))
    }

    private fun leave(message: String?) {
        if (message != null) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    private companion object {
        const val MAPS_HOLDER = "search"

        /** The filters are why nothing is listed: clearing them is offered. */
        val FILTERED_OUT = setOf(SearchNote.NOTHING_FILTERED, SearchNote.NOTHING_OPEN, SearchNote.NO_LOCATION)
    }
}

/** Keeps what is typed out of the saved state and the keyboard's own dictionary. */
internal fun EditText.privateInput() {
    isSaveEnabled = false
    isSingleLine = true
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
}
