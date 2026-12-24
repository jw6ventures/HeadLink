package com.jw6ventures.headlink

import kotlin.math.abs

/**
 * Which conversations a group's summary alerted for.
 *
 * A messenger may leave the alert for every conversation in a group to the group's summary
 * (`GROUP_ALERT_SUMMARY`; Telegram does once two chats are waiting). The phone then sounds
 * for the summary while the conversation's own update never alerts. So an update that left
 * its alert to the summary did alert when an alerting post of that summary came with it.
 * Posting the two is one act for the app, in either order, so "with it" is [TOGETHER_MS].
 *
 * Without such a summary the update was silent: AndroidX marks a silent notification with
 * the same flag. And an app that posts its whole group again marks the conversations with
 * nothing new to alert only once, so those do not count.
 *
 * Holds keys, groups and times only, in memory. Not thread safe: [NotificationFeed] owns one
 * and calls it under its lock.
 */
class GroupAlerts {
    /** When each group's summary last alerted, by [NotificationFacts.group]. */
    private val summaries = HashMap<String, Long>()

    /** Updates that left their alert to a summary, by key: the group, and when. */
    private val updates = HashMap<String, Pair<String, Long>>()

    /** Takes in one post. Returns the keys of the conversations it shows to have alerted. */
    fun posted(facts: NotificationFacts): Set<String> {
        val group = facts.group ?: return emptySet()
        val at = facts.postedMillis
        if (facts.groupSummary) {
            if (!NotificationRules.alertsAgain(facts)) return emptySet()
            summaries[group] = at
            return updates.filterValues { (itsGroup, posted) -> itsGroup == group && together(posted, at) }.keys.toSet()
        }
        if (!NotificationRules.leavesAlertToSummary(facts)) return emptySet()
        updates[facts.key] = group to at
        val summary = summaries[group] ?: return emptySet()
        return if (together(summary, at)) setOf(facts.key) else emptySet()
    }

    /** [key] was just dismissed: a summary's alert from here on is not for what it showed then. */
    fun forget(key: String) {
        updates.remove(key)
    }

    fun clear() {
        summaries.clear()
        updates.clear()
    }

    private fun together(a: Long, b: Long): Boolean = abs(a - b) <= TOGETHER_MS

    companion object {
        /** Long enough for an app to build and post a full group on a busy phone. */
        const val TOGETHER_MS = 5_000L
    }
}
