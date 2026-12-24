package com.jw6ventures.headlink

import kotlin.math.abs

/**
 * What the driver dismissed on the dashboard, and which posts alerted for it since: a
 * dismissed notification stays hidden until the phone alerts for it again.
 *
 * Most alert themselves ([NotificationRules.alertsAgain]). A messenger may instead leave the
 * alert for every conversation in a group to the group's summary (`GROUP_ALERT_SUMMARY`;
 * Telegram does once two chats are waiting). The phone then sounds for the summary while the
 * conversation's own update never alerts. So an update that left its alert to the summary did
 * alert when an alerting post of that summary came with it. Posting the two is one act for the
 * app, in either order, so "with it" is [TOGETHER_MS]. A summary's alert from before the
 * dismissal was for what the driver has dismissed, and never counts.
 *
 * Without such a summary the update was silent: AndroidX marks a silent notification with
 * the same flag. And an app that posts its whole group again marks the conversations with
 * nothing new to alert only once, so those do not count.
 *
 * Holds keys, groups and times only, in memory: one entry a dismissed notification, and the
 * summaries of the last [TOGETHER_MS]. Not thread safe: [NotificationFeed] owns one and calls
 * it under its lock.
 */
class DismissedNotifications {
    /** An alerting post of a group's summary: which of them it was, in order, and when. */
    private class SummaryAlert(val order: Long, val at: Long)

    /** An update that left its alert to its group's summary. */
    private class Update(val group: String, val at: Long)

    /** One dismissed notification: the summary alerts it was dismissed after, and its last update since. */
    private class Dismissal(val afterOrder: Long) {
        var update: Update? = null
    }

    private val dismissals = HashMap<String, Dismissal>()

    /** Each group's last alerting summary, by [NotificationFacts.group]. */
    private val summaries = HashMap<String, SummaryAlert>()
    private var summaryAlerts = 0L

    /** Summary alerts and updates held to match against each other, which must stay few. */
    val evidenceHeld: Int
        get() = summaries.size + dismissals.values.count { it.update != null }

    operator fun contains(key: String): Boolean = key in dismissals

    fun add(key: String) {
        dismissals[key] = Dismissal(summaryAlerts)
    }

    /** Returns whether [key] was dismissed. */
    fun remove(key: String): Boolean {
        val had = dismissals.remove(key) != null
        if (dismissals.isEmpty()) summaries.clear()
        return had
    }

    fun retainAll(keys: Set<String>) = (dismissals.keys - keys).forEach(::remove)

    fun clear() {
        dismissals.clear()
        summaries.clear()
    }

    /** Takes in one post. Returns the dismissed keys it shows to have alerted; they stay until [remove]. */
    fun alerted(facts: NotificationFacts): Set<String> {
        if (dismissals.isEmpty()) return emptySet()
        summaries.values.removeAll { !together(it.at, facts.postedMillis) }
        if (facts.groupSummary) return summaryPosted(facts)
        val dismissal = dismissals[facts.key] ?: return emptySet()
        if (NotificationRules.alertsAgain(facts)) return setOf(facts.key)
        val group = facts.group
        if (group == null || !NotificationRules.leavesAlertToSummary(facts)) return emptySet()
        dismissal.update = Update(group, facts.postedMillis)
        val summary = summaries[group]
        return if (summary != null && summary.order > dismissal.afterOrder) setOf(facts.key) else emptySet()
    }

    /**
     * The dismissed keys that [posts] show to have alerted, for posts read all at once after a
     * pause: matched among themselves, oldest first, whatever order they are listed in.
     */
    fun alertedAmong(posts: List<NotificationFacts>): Set<String> {
        val fresh = DismissedNotifications()
        dismissals.keys.forEach(fresh::add)
        return posts.sortedBy { it.postedMillis }.flatMapTo(HashSet(), fresh::alerted)
    }

    private fun summaryPosted(facts: NotificationFacts): Set<String> {
        val group = facts.group
        if (group == null || !NotificationRules.alertsAgain(facts)) return emptySet()
        summaries[group] = SummaryAlert(++summaryAlerts, facts.postedMillis)
        return dismissals.filterValues { dismissal ->
            dismissal.update?.let { it.group == group && together(it.at, facts.postedMillis) } ?: false
        }.keys.toSet()
    }

    private fun together(a: Long, b: Long): Boolean = abs(a - b) <= TOGETHER_MS

    companion object {
        /** Long enough for an app to build and post a full group on a busy phone. */
        const val TOGETHER_MS = 5_000L
    }
}
