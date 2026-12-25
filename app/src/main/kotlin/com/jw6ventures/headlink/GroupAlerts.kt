package com.jw6ventures.headlink

import kotlin.math.abs

/**
 * Tells which dismissed notifications a post alerted for: a dismissed one stays hidden until
 * the phone alerts for it again.
 *
 * Most alert themselves ([NotificationRules.alertsAgain]). A messenger may instead leave the
 * alert for every conversation in a group to the group's summary (`GROUP_ALERT_SUMMARY`;
 * Telegram does once two chats are waiting). The phone then sounds for the summary while the
 * conversation's own update never alerts. So an update that left its alert to the summary did
 * alert when an alerting post of that summary came with it. Posting the two is one act for the
 * app, in either order, so "with it" is [TOGETHER_MS]. A summary's alert from before a
 * dismissal was for what the driver has dismissed, and never counts for that one.
 *
 * Without such a summary the update was silent: AndroidX marks a silent notification with
 * the same flag. And an app that posts its whole group again marks the conversations with
 * nothing new to alert only once, so those do not count.
 *
 * The keys dismissed are [NotificationFeed]'s to keep. This holds only what is waiting for its
 * other half, by key, group and time, in memory and for [TOGETHER_MS]: the owner calls
 * [expire] on a timer, so that nothing outlives it when no more notifications come. Not thread
 * safe: the feed calls it under its lock.
 */
class GroupAlerts {
    /** A group's summary alerted at [at]; [spent] were dismissed since, so it was not for them. */
    private class SummaryAlert(val at: Long, val spent: MutableSet<String> = HashSet())

    /** A dismissed notification's update that left its alert to its group's summary. */
    private class Update(val group: String, val at: Long)

    /** Each group's last alerting summary, by [NotificationFacts.group]. */
    private val summaries = HashMap<String, SummaryAlert>()

    /** By notification key. */
    private val updates = HashMap<String, Update>()

    /** How many summary alerts and updates are waiting to be matched. */
    val held: Int
        get() = summaries.size + updates.size

    /** Takes in one post. Returns the keys, of those in [dismissed], that it shows to have alerted. */
    fun alerted(facts: NotificationFacts, dismissed: Set<String>): Set<String> {
        if (dismissed.isEmpty()) return emptySet()
        expire(facts.postedMillis)
        if (facts.groupSummary) return summaryPosted(facts)
        if (facts.key !in dismissed) return emptySet()
        if (NotificationRules.alertsAgain(facts)) return setOf(facts.key)
        val group = facts.group
        if (group == null || !NotificationRules.leavesAlertToSummary(facts)) return emptySet()
        updates[facts.key] = Update(group, facts.postedMillis)
        val summary = summaries[group]
        return if (summary != null && facts.key !in summary.spent) setOf(facts.key) else emptySet()
    }

    /** [key] was just dismissed: nothing from before it counts for it, and still does for others. */
    fun dismissed(key: String) {
        updates.remove(key)
        summaries.values.forEach { it.spent.add(key) }
    }

    /** [key] is no longer dismissed. */
    fun forget(key: String) {
        updates.remove(key)
    }

    /** Lets go of everything posted more than [TOGETHER_MS] from [now], wall clock as post times are. */
    fun expire(now: Long) {
        summaries.values.removeAll { !together(it.at, now) }
        updates.values.removeAll { !together(it.at, now) }
    }

    fun clear() {
        summaries.clear()
        updates.clear()
    }

    private fun summaryPosted(facts: NotificationFacts): Set<String> {
        val group = facts.group
        if (group == null || !NotificationRules.alertsAgain(facts)) return emptySet()
        summaries[group] = SummaryAlert(facts.postedMillis)
        return updates.filterValues { it.group == group }.keys.toSet()
    }

    private fun together(a: Long, b: Long): Boolean = abs(a - b) <= TOGETHER_MS

    companion object {
        /** Long enough for an app to build and post a full group on a busy phone. */
        const val TOGETHER_MS = 5_000L

        /**
         * The keys in [dismissed] that [posts] show to have alerted, for posts read all at once
         * after a pause: matched among themselves, oldest first, whatever order they are listed in.
         */
        fun among(posts: List<NotificationFacts>, dismissed: Set<String>): Set<String> {
            val alerts = GroupAlerts()
            return posts.sortedBy { it.postedMillis }.flatMapTo(HashSet()) { alerts.alerted(it, dismissed) }
        }
    }
}
