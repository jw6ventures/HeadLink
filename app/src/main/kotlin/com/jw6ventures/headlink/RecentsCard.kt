package com.jw6ventures.headlink

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Home's recent destinations ([Recents]): a tap on a row routes there, a long press offers
 * Save as favorite and Remove, and Clear all empties the list. [route] and [save] are the
 * screen's own, shared with its other destinations and the Favorites card.
 *
 * Names and coordinates are shown here; the event log gets counts only ([Recents.note]).
 */
class RecentsCard(
    private val activity: Activity,
    private val ui: PhoneViews,
    private val route: (Favorite) -> Unit,
    private val save: (Favorite) -> Unit,
) {
    private val hint: TextView = ui.caption().apply { setText(R.string.recents_hint) }
    private val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val clearButton = Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
        setText(R.string.recents_clear)
        setOnClickListener { confirmClear() }
    }

    /** The places [rows] shows, so a render that changes nothing leaves the views alone. */
    private var shown: List<Favorite>? = null

    val view: LinearLayout = ui.card(header(), hint, rows, clearButton)

    fun render() {
        val recents = Favorites.recents(activity)
        if (recents == shown) return
        shown = recents
        val filled = if (recents.isEmpty()) View.GONE else View.VISIBLE
        hint.visibility = filled
        clearButton.visibility = filled
        rows.removeAllViews()
        if (recents.isEmpty()) rows.addView(ui.caption().apply { setText(R.string.recents_none) })
        recents.forEach { rows.addView(row(it)) }
    }

    private fun header(): View = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(ui.title(R.string.recents_label), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(ui.helpButton(R.string.recents_label, activity.getText(R.string.recents_help)))
    }

    private fun row(place: Favorite): View = ui.placeRow(place).apply {
        setOnClickListener { route(place) }
        setOnLongClickListener {
            showActions(place)
            true
        }
    }

    private fun showActions(place: Favorite) {
        val actions = arrayOf(activity.getString(R.string.recent_save), activity.getString(R.string.recent_remove))
        AlertDialog.Builder(activity)
            .setTitle(place.name)
            .setItems(actions) { _, which -> if (which == 0) save(place) else confirmRemove(place) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmRemove(place: Favorite) {
        AlertDialog.Builder(activity)
            .setMessage(activity.getString(R.string.recent_remove_confirm, place.name))
            .setPositiveButton(R.string.recent_remove) { _, _ ->
                if (!Favorites.removeRecent(activity, place)) return@setPositiveButton
                SessionController.note(Recents.note("removed", Favorites.recents(activity)))
                Toast.makeText(activity, activity.getString(R.string.recent_removed, place.name), Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmClear() {
        AlertDialog.Builder(activity)
            .setMessage(R.string.recents_clear_confirm)
            .setPositiveButton(R.string.recents_clear) { _, _ ->
                Favorites.clearRecents(activity)
                SessionController.note(Recents.note("list cleared", Favorites.recents(activity)))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
