package com.jw6ventures.headlink

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.text.format.DateUtils
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import java.util.Locale

/**
 * Settings → Dawarich: the switch, the server address, the API key (typed into a masked field
 * and never put back in it), the device id and the interval, Save, Check, how the sending goes,
 * and Clear. The switch turns on only through [confirm], which says what is sent and where.
 *
 * Nothing typed here is noted or reported: the notes say only that something was saved.
 */
class DawarichCard(
    private val activity: Activity,
    private val ui: PhoneViews,
) {
    private val enabledSwitch = Switch(activity).apply {
        setText(R.string.dawarich_switch)
        minHeight = ui.dp(48)
    }
    private val urlInput = input(R.string.dawarich_url_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
    private val keyInput = input(
        R.string.dawarich_key_hint,
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
    ).apply {
        // Not offered to an autofill service or password manager to keep.
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }
    private val keyText = ui.caption()
    private val removeKeyButton = Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
        setText(R.string.dawarich_key_remove)
        setOnClickListener { removeKey() }
    }
    private val deviceInput = input(R.string.dawarich_device_hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    private val intervalInput = input(R.string.dawarich_interval_hint, InputType.TYPE_CLASS_NUMBER)
    private val saveText = ui.caption().apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val checkButton = Button(activity).apply {
        setText(R.string.dawarich_check)
        setOnClickListener { check() }
    }
    private val checkText = ui.caption().apply {
        setTextIsSelectable(true)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val statusText = ui.caption()
    private val clearButton = Button(activity).apply {
        setText(R.string.dawarich_clear)
        setOnClickListener { Dawarich.clear(activity) }
    }
    private var switchQuiet = false
    private var checking = false
    private val changed: () -> Unit = { activity.runOnUiThread { if (!activity.isDestroyed) render() } }

    val view = ui.card(
        ui.title(R.string.dawarich_title),
        ui.caption().apply { setText(R.string.dawarich_caption) },
        ui.withHelp(enabledSwitch, R.string.dawarich_switch, R.string.dawarich_switch_help),
        ui.labelled(R.string.dawarich_url_label, R.string.dawarich_url_help, urlInput, stacked = true),
        ui.labelled(R.string.dawarich_key_label, R.string.dawarich_key_help, keyInput, stacked = true),
        keyText,
        removeKeyButton,
        ui.labelled(R.string.dawarich_device_label, R.string.dawarich_device_help, deviceInput, stacked = true),
        ui.labelled(R.string.dawarich_interval_label, R.string.dawarich_interval_help, intervalInput, stacked = true),
        Button(activity).apply {
            setText(R.string.dawarich_save)
            setOnClickListener { save() }
        },
        saveText,
        ui.withHelp(checkButton, R.string.dawarich_check, R.string.dawarich_check_help),
        checkText,
        statusText,
        ui.withHelp(clearButton, R.string.dawarich_clear, R.string.dawarich_clear_help),
    )

    init {
        showSaved(DawarichPrefs.load(activity))
        enabledSwitch.setOnCheckedChangeListener { _, checked ->
            if (switchQuiet) return@setOnCheckedChangeListener
            if (checked) {
                // Back to off until the dialog's own button turns it on.
                render()
                turnOn()
            } else {
                DawarichPrefs.update(activity) { it.copy(enabled = false) }
                SessionController.note("dawarich off")
                render()
            }
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                Dawarich.listener = changed
                Dawarich.refresh(activity)
            }

            override fun onViewDetachedFromWindow(v: View) {
                // Another activity's card may have taken it over already.
                if (Dawarich.listener === changed) Dawarich.listener = null
            }
        })
        render()
    }

    /** The switch, the key line, the status and the buttons from what is saved; the fields keep what is typed. */
    fun render() {
        val saved = DawarichPrefs.load(activity)
        if (enabledSwitch.isChecked != saved.enabled) {
            switchQuiet = true
            enabledSwitch.isChecked = saved.enabled
            switchQuiet = false
        }
        enabledSwitch.isEnabled = saved.configured
        keyText.setText(if (saved.apiKey.isEmpty()) R.string.dawarich_key_none else R.string.dawarich_key_saved)
        removeKeyButton.isEnabled = saved.apiKey.isNotEmpty()
        checkButton.isEnabled = saved.configured && !checking
        // Also with none known to wait, when the file could not be read or deleted.
        clearButton.isEnabled = Dawarich.waiting(activity) > 0 || Dawarich.unsaved(activity) || Dawarich.deleting(activity)
        statusText.text = statusLines()
    }

    private fun statusLines(): String {
        val status = Dawarich.status(activity)
        val waiting = Dawarich.waiting(activity)
        return listOfNotNull(
            if (status.lastSentMillis == 0L) {
                activity.getString(R.string.dawarich_never_sent)
            } else {
                activity.getString(R.string.dawarich_last_sent, time(status.lastSentMillis))
            },
            activity.resources.getQuantityString(R.plurals.dawarich_waiting, waiting, waiting),
            status.lastError.takeIf { it.isNotEmpty() }
                ?.let { activity.getString(R.string.dawarich_last_error, time(status.lastErrorMillis), it) },
            if (Dawarich.unsaved(activity)) activity.getString(R.string.dawarich_unsaved) else null,
            if (Dawarich.deleting(activity)) activity.getString(R.string.dawarich_deleting) else null,
        ).joinToString("\n")
    }

    private fun time(millis: Long): String =
        DateUtils.formatDateTime(activity, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)

    private fun showSaved(saved: DawarichSettings) {
        urlInput.setText(saved.serverUrl)
        deviceInput.setText(saved.deviceId)
        // Plain digits in every language, as cleanInterval reads them.
        intervalInput.setText(String.format(Locale.ROOT, "%d", saved.intervalSeconds))
    }

    private fun turnOn() {
        val shown = DawarichPrefs.load(activity)
        if (!shown.configured) return
        confirm(shown, R.string.dawarich_turn_on) {
            // Only what the dialog showed may be turned on.
            val stored = DawarichPrefs.update(activity) { it.copy(enabled = it.serverUrl == shown.serverUrl) }.settings
            SessionController.note("dawarich ${if (stored.enabled) "on" else "off"}")
            render()
        }
    }

    /** What is sent, where and how often under [settings]; [accepted] runs only if the operator agrees. */
    private fun confirm(settings: DawarichSettings, button: Int, accepted: () -> Unit) {
        val seconds = settings.intervalSeconds
        val interval = activity.resources.getQuantityString(R.plurals.dawarich_seconds, seconds, seconds)
        AlertDialog.Builder(activity)
            .setTitle(R.string.dawarich_disclosure_title)
            .setMessage(
                activity.getString(R.string.dawarich_disclosure, settings.serverUrl, interval, settings.deviceId),
            )
            .setPositiveButton(button) { _, _ -> accepted() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Saves every field together, or says which is wrong and saves none. */
    private fun save() {
        val saved = DawarichPrefs.load(activity)
        // Emptied, the address is removed; never saved, it is only missing.
        val removing = urlInput.text.isBlank() && saved.serverUrl.isNotEmpty()
        val url = if (removing) "" else DawarichSettings.cleanUrl(urlInput.text.toString())
        val typedKey = keyInput.text.toString()
        val key = if (typedKey.isBlank()) saved.apiKey else ServerText.cleanSecret(typedKey)
        val device = DawarichSettings.cleanDeviceId(deviceInput.text.toString())
        val interval = DawarichSettings.cleanInterval(intervalInput.text.toString())
        if (url == null || key == null || device == null || interval == null) {
            saveText.setText(
                when {
                    url == null -> R.string.dawarich_url_invalid
                    key == null -> R.string.dawarich_key_invalid
                    device == null -> R.string.dawarich_device_invalid
                    else -> R.string.dawarich_interval_invalid
                },
            )
            return
        }
        val next = saved.copy(serverUrl = url, apiKey = key, deviceId = device, intervalSeconds = interval)
        // The operator agreed to one server; another, while this is on, is asked about first.
        if (saved.enabled && !removing && url != saved.serverUrl) {
            confirm(next, R.string.dawarich_save) { store(next) }
        } else {
            store(next)
        }
    }

    private fun store(next: DawarichSettings) {
        val updated = DawarichPrefs.update(activity) { next }
        val removed = updated.settings.serverUrl.isEmpty()
        accountStored(if (removed) removedText(updated) else R.string.dawarich_saved)
        showSaved(updated.settings)
        SessionController.note("dawarich settings saved${if (removed) ", address removed; off" else ""}")
        render()
    }

    /** Removes the saved key, which also turns this off and deletes the waiting points. */
    private fun removeKey() {
        val updated = DawarichPrefs.update(activity) { it.copy(apiKey = "", enabled = false) }
        accountStored(removedText(updated))
        SessionController.note("dawarich key removed; off")
        render()
    }

    private fun removedText(updated: DawarichPrefs.Updated): Int =
        if (updated.written) R.string.dawarich_removed else R.string.dawarich_removal_unwritten

    /** What follows any change of the address or key. A removal's deletion is already asked for; the refresh does it. */
    private fun accountStored(message: Int) {
        Dawarich.accountSaved(activity)
        Dawarich.refresh(activity)
        keyInput.text.clear()
        saveText.setText(message)
        checkText.text = null
    }

    /** Check, off the main thread. */
    private fun check() {
        checking = true
        checkText.setText(R.string.dawarich_checking)
        render()
        Thread({
            val message = try {
                activity.getString(R.string.dawarich_check_result, Dawarich.check(activity).message)
            } catch (e: RuntimeException) {
                activity.getString(R.string.dawarich_check_crashed, e.javaClass.simpleName)
            }
            activity.runOnUiThread {
                checking = false
                if (activity.isDestroyed) return@runOnUiThread
                checkText.text = message
                render()
            }
        }, "dawarich-check").start()
    }

    private fun input(hint: Int, type: Int): EditText = EditText(activity).apply {
        setHint(hint)
        inputType = type
        maxLines = 1
    }
}
