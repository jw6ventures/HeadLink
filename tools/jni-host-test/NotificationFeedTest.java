// P7.8's notification filter and feed on a desktop JVM: which notifications reach the
// flex tile, what one row carries, newest-first order and its bound, removal, the pause,
// the exclusion list, what a dismissed one stays hidden through and comes back for, and that the report holds counts only. Reading a row aloud (P8.1)
// is SpeechQueueTest's.
// NotificationFeed is pure Kotlin; what a real phone's notifications look like, and the
// listener that describes them (MediaAccessService), need the Pixel.
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import kotlin.Unit;
import com.jw6ventures.headlink.Box;
import com.jw6ventures.headlink.DashNotification;
import com.jw6ventures.headlink.Dashboard;
import com.jw6ventures.headlink.DashboardLayout;
import com.jw6ventures.headlink.FlexSource;
import com.jw6ventures.headlink.GroupAlerts;
import com.jw6ventures.headlink.NotificationFacts;
import com.jw6ventures.headlink.NotificationFeed;
import com.jw6ventures.headlink.NotificationRules;
import com.jw6ventures.headlink.NotificationVerdict;
import com.jw6ventures.headlink.NotificationReply;
import com.jw6ventures.headlink.Repliable;

public final class NotificationFeedTest {
    private static int passed;
    private static final NotificationRules RULES = NotificationRules.INSTANCE;
    private static final NotificationFeed FEED = NotificationFeed.INSTANCE;
    private static final String OWN = "com.jw6ventures.headlink";

    public static void main(String[] args) {
        onlyAlertingMessagesPass();
        aRowIsWhoAndOneLine();
        offReadsNothing();
        newestFirstAndBounded();
        updatesAndRemovals();
        repliesAreHeldOnlyWhenWanted();
        pauseAndExclusions();
        whatAlertsAgain();
        dismissedStaysHiddenUntilItAlerts();
        dismissedIsForgotten();
        anAlertDuringAPauseBringsItBack();
        itsGroupsSummaryAlertsForAConversation();
        aSummarysAlertFromBeforeTheDismissalDoesNotCount();
        groupAlertsAreNotKept();
        aSummarysAlertDuringAPauseCounts();
        turningNotificationsOffClosesTheCard();
        theReportHoldsNoContent();
        System.out.println("jni-host-test: ok " + passed + " notification feed checks");
    }

    /** An ordinary alerting chat notification; tests change one thing at a time. */
    private static NotificationFacts facts(String key, String pkg, long posted) {
        return new NotificationFacts(key, pkg, "Chat", 4, false, false, "msg", null, false,
                "Alice", "Are you close?", null, null, posted);
    }

    private static NotificationFacts with(NotificationFacts f, int importance, boolean ongoing, boolean summary,
            String category, String template, boolean media) {
        return new NotificationFacts(f.getKey(), f.getPackageName(), f.getAppLabel(), importance, ongoing, summary,
                category, template, media, f.getTitle(), f.getText(), f.getSender(), f.getMessageText(), f.getPostedMillis());
    }

    private static NotificationVerdict verdict(NotificationFacts f) {
        return RULES.verdict(f, OWN, Set.of("com.excluded"));
    }

    private static void onlyAlertingMessagesPass() {
        NotificationFacts base = facts("k", "com.chat", 1);
        check(verdict(base) == NotificationVerdict.SHOWN, "an alerting message is shown");
        check(verdict(with(base, 3, false, false, "msg", null, false)) == NotificationVerdict.SHOWN, "default importance alerts");
        check(verdict(with(base, 2, false, false, "msg", null, false)) == NotificationVerdict.NOT_ALERTING, "low (silent) does not");
        check(verdict(with(base, 1, false, false, "msg", null, false)) == NotificationVerdict.NOT_ALERTING, "nor minimum");
        check(verdict(with(base, -1000, false, false, "msg", null, false)) == NotificationVerdict.NOT_ALERTING, "nor unknown");
        check(verdict(with(base, 4, true, false, "msg", null, false)) == NotificationVerdict.ONGOING, "ongoing is not a message");
        check(verdict(with(base, 4, false, true, "msg", null, false)) == NotificationVerdict.GROUP_SUMMARY, "a group summary is not shown");
        check(verdict(with(base, 4, false, false, "transport", null, true)) == NotificationVerdict.MEDIA, "a media session is the media pane's");
        check(verdict(with(base, 4, false, false, null, NotificationRules.TEMPLATE_MEDIA, false)) == NotificationVerdict.MEDIA, "so is MediaStyle");
        check(verdict(with(base, 5, false, false, "call", null, false)) == NotificationVerdict.CALL, "a call category is the call tile's");
        check(verdict(with(base, 5, false, false, null, NotificationRules.TEMPLATE_CALL, false)) == NotificationVerdict.CALL, "so is CallStyle");
        check(verdict(facts("k", OWN, 1)) == NotificationVerdict.OWN, "never this app's own");
        check(verdict(facts("k", "com.excluded", 1)) == NotificationVerdict.EXCLUDED, "an excluded app is not shown");
        NotificationFacts empty = new NotificationFacts("k", "com.chat", "Chat", 4, false, false, null, null, false,
                " ", "\n", null, null, 1);
        check(verdict(empty) == NotificationVerdict.EMPTY, "nothing to draw is not a row");
    }

    private static void aRowIsWhoAndOneLine() {
        DashNotification row = RULES.row(facts("k", "com.chat", 42));
        check(row != null && "Alice".equals(row.getTitle()) && "Are you close?".equals(row.getText()), "title and text: " + row);
        check("Chat".equals(row.getAppLabel()) && row.getPostedMillis() == 42, "app and time");
        NotificationFacts chat = new NotificationFacts("k", "com.chat", "Chat", 4, false, false, "msg", null, false,
                "Family", "3 new messages", "Bob", "Running late\nsee you at 6", 1);
        row = RULES.row(chat);
        check("Bob".equals(row.getTitle()) && "Running late".equals(row.getText()),
                "a message's sender and its first line win over the conversation's summary: " + row);
        NotificationFacts textOnly = new NotificationFacts("k", "com.x", "App", 4, false, false, null, null, false,
                null, "  lots   of\tspace  ", null, null, 1);
        row = RULES.row(textOnly);
        check("App".equals(row.getTitle()) && "lots of space".equals(row.getText()), "no title: the app's name, whitespace collapsed");
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 400; i++) longText.append('x');
        row = RULES.row(new NotificationFacts("k", "com.x", "App", 4, false, false, null, null, false,
                "T", longText.toString(), null, null, 1));
        check(row.getText().length() == NotificationRules.TEXT_MAX && row.getText().endsWith("\u2026"), "long text is cut to the bound");
    }

    private static void offReadsNothing() {
        FEED.setEnabled(false);
        FEED.setPaused(false);
        FEED.clear();
        check(!FEED.getActive(), "off by default");
        check(FEED.posted(facts("a", "com.chat", 1)) == null, "while off a posted notification is not even filtered");
        check(FEED.items().isEmpty() && FEED.posters().isEmpty(), "and nothing is held");
    }

    private static void newestFirstAndBounded() {
        FEED.clear();
        FEED.setEnabled(true);
        FEED.posted(facts("a", "com.chat", 100));
        FEED.posted(facts("b", "com.mail", 300));
        FEED.posted(facts("c", "com.chat", 200));
        check(keys().equals(List.of("b", "c", "a")), "newest first by post time: " + keys());
        check(FEED.posters().equals(Set.of("com.chat", "com.mail")), "the apps that posted are known");
        for (int i = 0; i < NotificationFeed.MAX + 5; i++) FEED.posted(facts("n" + i, "com.chat", 1_000 + i));
        check(FEED.items().size() == NotificationFeed.MAX, "bounded to " + NotificationFeed.MAX);
        check(FEED.items().get(0).getKey().equals("n" + (NotificationFeed.MAX + 4)), "keeping the newest");
        FEED.setEnabled(false);
        check(FEED.items().isEmpty() && FEED.posters().isEmpty(), "turning it off forgets everything");
    }

    private static void updatesAndRemovals() {
        FEED.clear();
        FEED.setEnabled(true);
        AtomicInteger calls = new AtomicInteger();
        kotlin.jvm.functions.Function1<List<DashNotification>, Unit> listener = rows -> {
            calls.incrementAndGet();
            return Unit.INSTANCE;
        };
        FEED.addListener(listener);
        FEED.posted(facts("a", "com.chat", 100));
        FEED.posted(facts("a", "com.chat", 150));
        check(FEED.items().size() == 1 && FEED.items().get(0).getPostedMillis() == 150, "an update replaces its row");
        FEED.posted(with(facts("a", "com.chat", 160), 4, true, false, "msg", null, false));
        check(FEED.items().isEmpty(), "an update that became ongoing takes its row away");
        FEED.posted(facts("b", "com.chat", 200));
        FEED.removed("b");
        check(FEED.items().isEmpty(), "gone from the phone, gone from the tile");
        FEED.removed("never-held");
        check(calls.get() == 5, "listeners hear each change, and not a no-op removal: " + calls.get());
        FEED.removeListener(listener);
        List<NotificationFacts> shade = new ArrayList<>();
        shade.add(facts("x", "com.chat", 10));
        shade.add(with(facts("y", "com.music", 20), 2, true, false, "transport", null, true));
        shade.add(facts("z", "com.mail", 30));
        FEED.replaceAll(shade);
        check(keys().equals(List.of("z", "x")), "a re-read keeps what passes, newest first: " + keys());
        FEED.setEnabled(false);
    }

    private static void repliesAreHeldOnlyWhenWanted() {
        FEED.clear();
        FEED.setEnabled(true);
        FEED.setRepliesWanted(false);
        NotificationReply ok = text -> true;
        FEED.posted(facts("a", "com.chat", 100));
        FEED.offerReply("a", ok);
        check(FEED.replyable().isEmpty() && FEED.reply("a", 1L) == null, "an offer is ignored unless replies are wanted");
        FEED.setRepliesWanted(true);
        FEED.posted(facts("b", "com.chat", 200));
        FEED.offerReply("a", ok);
        FEED.offerReply("b", ok);
        FEED.offerReply("gone", ok);
        check(FEED.reply("gone", 3L) == null, "an offer with no row is not kept");
        List<Repliable> r = FEED.replyable();
        check(r.size() == 2 && r.get(0).getKey().equals("b") && r.get(1).getKey().equals("a"),
            "replyable rows newest first: " + r.size());
        check(r.get(0).getSender().equals("Alice"), "named by the row's title");
        long aRevision = r.get(1).getRevision();
        check(FEED.items().get(1).getReplyRevision() == aRevision, "a row names the offer held for it, for its card's Reply");
        check(FEED.reply("a", aRevision) == ok, "the offer confirmed is the one used");
        check(FEED.reply("a", aRevision + 100) == null, "another revision is refused");
        NotificationReply updated = text -> true;
        FEED.offerReply("a", updated);
        check(FEED.reply("a", aRevision) == null, "an action offered again since the confirmation is refused");
        check(FEED.replyable().get(1).getRevision() != aRevision, "the new offer has a new revision");
        long bRevision = r.get(0).getRevision();
        FEED.removed("b");
        check(FEED.reply("b", bRevision) == null && FEED.replyable().size() == 1, "removal drops its reply");
        FEED.offerReply("a", null);
        check(FEED.replyable().isEmpty(), "a null offer drops the reply");
        FEED.offerReply("a", ok);
        long again = FEED.replyable().get(0).getRevision();
        FEED.setRepliesWanted(false);
        check(FEED.reply("a", again) == null, "no longer wanted drops every reply");
        check(FEED.items().get(0).getReplyRevision() == null, "and no row offers one");
        AtomicInteger asked = new AtomicInteger();
        FEED.setSource(asked::incrementAndGet);
        FEED.setRepliesWanted(true);
        check(asked.get() == 1, "wanted again, the shade is re-read for the actions of what is already shown");
        FEED.setRepliesWanted(true);
        check(asked.get() == 1, "and only when that changes");
        FEED.setSource(null);
        FEED.setRepliesWanted(false);
        FEED.setEnabled(false);
    }

    private static void pauseAndExclusions() {
        FEED.clear();
        FEED.setEnabled(true);
        FEED.posted(facts("a", "com.chat", 100));
        FEED.posted(facts("b", "com.mail", 200));
        FEED.setPaused(true);
        check(!FEED.getActive() && FEED.items().isEmpty(), "paused shows nothing");
        check(FEED.posted(facts("c", "com.chat", 300)) == null, "and reads nothing");
        check(FEED.posters().size() == 2, "but the apps already seen stay for the settings list");
        FEED.setPaused(false);
        check(FEED.getActive(), "un-paused is active again (and asks the listener to re-read)");
        FEED.posted(facts("a", "com.chat", 100));
        FEED.posted(facts("b", "com.mail", 200));
        FEED.setExclusions(Set.of("com.mail"));
        check(keys().equals(List.of("a")), "excluding an app drops its rows at once");
        check(FEED.posted(facts("d", "com.mail", 400)) == NotificationVerdict.EXCLUDED, "and its new ones");
        check(FEED.posters().contains("com.mail"), "while it stays in the list it can be restored from");
        FEED.setExclusions(Set.of());
        FEED.setEnabled(false);
    }

    /** [f] as the phone describes one whose updates are silent, or whose group's summary alerts for it. */
    private static NotificationFacts muted(NotificationFacts f, boolean onlyAlertOnce, boolean mutedByGroup) {
        return new NotificationFacts(f.getKey(), f.getPackageName(), f.getAppLabel(), f.getImportance(), f.getOngoing(),
                f.getGroupSummary(), f.getCategory(), f.getTemplate(), f.getHasMediaSession(), f.getTitle(), f.getText(),
                f.getSender(), f.getMessageText(), f.getPostedMillis(), onlyAlertOnce, mutedByGroup);
    }

    private static void whatAlertsAgain() {
        NotificationFacts base = facts("k", "com.chat", 1);
        check(RULES.alertsAgain(base), "an ordinary update alerts again");
        check(RULES.alertsAgain(with(base, 3, false, false, "msg", null, false)), "from default importance up");
        check(!RULES.alertsAgain(with(base, 2, false, false, "msg", null, false)), "not one the phone shows silently");
        check(!RULES.alertsAgain(muted(base, true, false)), "nor one posted to alert only once");
        check(!RULES.alertsAgain(muted(base, false, true)), "nor, by itself, a group's child whose summary alerts for it");
    }

    private static void dismissedStaysHiddenUntilItAlerts() {
        FEED.clear();
        FEED.setEnabled(true);
        FEED.setRepliesWanted(true);
        NotificationReply ok = text -> true;
        FEED.posted(facts("a", "com.chat", 100));
        FEED.posted(facts("b", "com.chat", 200));
        FEED.offerReply("a", ok);
        FEED.offerReply("b", ok);
        long revision = FEED.replyable().get(0).getRevision();
        AtomicInteger calls = new AtomicInteger();
        kotlin.jvm.functions.Function1<List<DashNotification>, Unit> listener = rows -> {
            calls.incrementAndGet();
            return Unit.INSTANCE;
        };
        FEED.addListener(listener);
        FEED.dismiss("b");
        check(keys().equals(List.of("a")) && calls.get() == 1, "a dismissed row goes, and listeners hear it");
        FEED.dismiss("never-held");
        FEED.dismiss("b");
        check(calls.get() == 1, "no row, no change");
        FEED.removeListener(listener);
        check(FEED.reply("b", revision) == null, "its reply action went with it");
        check(FEED.replyable().size() == 1 && FEED.replyable().get(0).getKey().equals("a"), "so \"reply\" finds the other one");

        FEED.posted(muted(facts("b", "com.chat", 250), true, false));
        FEED.offerReply("b", ok);
        check(keys().equals(List.of("a")) && FEED.replyable().size() == 1, "a silent update stays hidden, with no reply either");
        FEED.posted(with(facts("b", "com.chat", 260), 2, false, false, "msg", null, false));
        check(keys().equals(List.of("a")), "so does one that no longer passes");
        List<NotificationFacts> shade = List.of(facts("a", "com.chat", 100), facts("b", "com.chat", 200));
        FEED.replaceAll(shade);
        check(keys().equals(List.of("a")), "a re-read of the shade is not an alert");
        FEED.setPaused(true);
        FEED.setPaused(false);
        FEED.replaceAll(shade);
        check(keys().equals(List.of("a")), "nor is a pause and back");

        FEED.posted(facts("b", "com.chat", 300));
        check(keys().equals(List.of("b", "a")), "an update that alerts brings it back, newest first");
        check(FEED.report().contains("notifications_dismissed_returned=1\n"), "counted: " + FEED.report());
        FEED.posted(muted(facts("b", "com.chat", 350), true, false));
        check(keys().equals(List.of("b", "a")), "no longer dismissed, its silent updates show too");
        FEED.setRepliesWanted(false);
        FEED.setEnabled(false);
    }

    private static void dismissedIsForgotten() {
        FEED.clear();
        FEED.setEnabled(true);
        FEED.posted(facts("a", "com.chat", 100));
        FEED.dismiss("a");
        FEED.removed("a");
        FEED.posted(muted(facts("a", "com.chat", 200), true, false));
        check(keys().equals(List.of("a")), "removed on the phone, then posted anew: not the one dismissed");
        FEED.dismiss("a");
        FEED.replaceAll(List.of());
        FEED.replaceAll(List.of(facts("a", "com.chat", 200)));
        check(keys().equals(List.of("a")), "a re-read that finds it gone forgets it too");
        FEED.dismiss("a");
        FEED.setEnabled(false);
        FEED.setEnabled(true);
        FEED.replaceAll(List.of(facts("a", "com.chat", 200)));
        check(keys().equals(List.of("a")), "the setting off, or the session over, forgets every one");
        FEED.dismiss("a");
        FEED.setPaused(true);
        FEED.removed("a");
        FEED.setPaused(false);
        FEED.replaceAll(List.of(facts("a", "com.chat", 200)));
        check(keys().equals(List.of("a")), "removed during a pause counts as removed");
        FEED.setEnabled(false);
    }

    private static void anAlertDuringAPauseBringsItBack() {
        FEED.clear();
        FEED.setEnabled(true);
        long before = System.currentTimeMillis() - 60_000;
        long after = System.currentTimeMillis() + 60_000;
        for (String key : new String[] {"a", "b", "c"}) FEED.posted(facts(key, "com.chat", before));
        for (String key : new String[] {"a", "b", "c"}) FEED.dismiss(key);
        FEED.setPaused(true);
        FEED.setPaused(false);
        List<NotificationFacts> shade = List.of(facts("a", "com.chat", before), facts("b", "com.chat", after),
                muted(facts("c", "com.chat", after), true, false));
        FEED.replaceAll(shade);
        check(keys().equals(List.of("b")), "of three dismissed, the one posted again and alerting during the pause: " + keys());
        FEED.dismiss("b");
        FEED.replaceAll(shade);
        check(keys().isEmpty(), "only the pause's own re-read looks at when it was posted");
        FEED.setEnabled(false);
    }

    /** A conversation in a group whose summary alerts for it, as Telegram posts one with two chats waiting. */
    private static NotificationFacts child(String key, long posted, boolean onlyAlertOnce) {
        return inGroup(facts(key, "com.chat", posted), onlyAlertOnce, true, "g");
    }

    private static NotificationFacts summary(String group, long posted, boolean onlyAlertOnce) {
        NotificationFacts f = with(facts("summary-" + group, "com.chat", posted), 4, false, true, "msg", null, false);
        return inGroup(f, onlyAlertOnce, false, group);
    }

    private static NotificationFacts inGroup(NotificationFacts f, boolean onlyAlertOnce, boolean mutedByGroup, String group) {
        return new NotificationFacts(f.getKey(), f.getPackageName(), f.getAppLabel(), f.getImportance(), f.getOngoing(),
                f.getGroupSummary(), f.getCategory(), f.getTemplate(), f.getHasMediaSession(), f.getTitle(), f.getText(),
                f.getSender(), f.getMessageText(), f.getPostedMillis(), onlyAlertOnce, mutedByGroup, group);
    }

    /** Two conversations of one group, both dismissed. */
    private static void twoChatsDismissed(long posted) {
        FEED.clear();
        FEED.setEnabled(true);
        for (String key : new String[] {"a", "b"}) FEED.posted(child(key, posted, false));
        for (String key : new String[] {"a", "b"}) FEED.dismiss(key);
        check(keys().isEmpty(), "both dismissed");
    }

    private static void itsGroupsSummaryAlertsForAConversation() {
        long apart = GroupAlerts.TOGETHER_MS + 1;
        twoChatsDismissed(100);
        FEED.posted(child("a", 100_000, false));
        check(keys().isEmpty(), "a silent child, no summary with it, stays hidden");
        FEED.posted(summary("other", 100_001, false));
        check(keys().isEmpty(), "so it does when another group's summary alerts");
        FEED.posted(summary("g", 100_002, true));
        check(keys().isEmpty(), "or its own is posted again without alerting");
        FEED.posted(inGroup(summary("g", 100_003, false), false, true, "g"));
        check(keys().isEmpty(), "or its own leaves the alert to its children");
        FEED.posted(summary("g", 100_000 + apart, false));
        check(keys().isEmpty(), "or alerts for something later");

        // A message to a: the summary alerts, then every chat is posted again, b's only to alert once.
        FEED.posted(summary("g", 200_000, false));
        FEED.posted(child("b", 200_010, true));
        FEED.posted(child("a", 200_020, false));
        check(keys().equals(List.of("a")), "the chat the summary alerted for comes back, and its sibling does not: " + keys());
        check(FEED.report().contains("notifications_dismissed_returned=1\n"), "counted once");

        // The other order: the row is read again by its key, all that was kept of it.
        List<String> asked = new ArrayList<>();
        FEED.setSource(new NotificationFeed.Source() {
            @Override public void requestActive() { asked.add("all"); }
            @Override public void requestOne(String key) { asked.add(key); }
        });
        FEED.posted(child("b", 300_000, false));
        check(keys().equals(List.of("a")) && asked.isEmpty(), "posted before its summary, it waits for it");
        FEED.posted(summary("g", 300_010, false));
        check(asked.equals(List.of("b")), "the summary's alert asks for that one alone: " + asked);
        FEED.posted(child("b", 300_000, false));
        check(keys().equals(List.of("b", "a")), "and it is back");
        FEED.setSource(null);

        // Posted, then dismissed at once: the summary's next alert is not for what was dismissed.
        FEED.posted(summary("g", 400_000, false));
        FEED.dismiss("a");
        FEED.posted(child("b", 500_000, false));
        FEED.dismiss("b");
        FEED.posted(summary("g", 500_010, false));
        check(keys().isEmpty(), "an update from before it was dismissed does not bring it back: " + keys());
        FEED.setEnabled(false);
    }

    private static void aSummarysAlertFromBeforeTheDismissalDoesNotCount() {
        twoChatsDismissed(100);
        FEED.posted(summary("g", 200_000, false));
        FEED.posted(child("a", 200_020, false));
        check(keys().equals(List.of("a")), "the summary's alert brings a back");
        FEED.dismiss("a");
        FEED.posted(child("a", 202_000, false));
        check(keys().isEmpty(), "dismissed again, a silent update does not return on that same alert: " + keys());
        check(FEED.report().contains("notifications_dismissed_returned=1\n"), "nor is it counted");
        FEED.posted(child("b", 202_010, false));
        check(keys().equals(List.of("b")), "b, dismissed before that alert, still returns on it: " + keys());
        FEED.posted(summary("g", 203_000, false));
        FEED.posted(child("a", 203_010, false));
        check(keys().equals(List.of("a", "b")), "and a returns on the next one: " + keys());
        FEED.setEnabled(false);
    }

    private static void groupAlertsAreNotKept() {
        // One chat stays dismissed through a long drive of other people's messages.
        twoChatsDismissed(100);
        long at = 1_000_000;
        int most = 0;
        for (int i = 0; i < 1_000; i++) {
            at += GroupAlerts.TOGETHER_MS + 1;
            FEED.posted(inGroup(facts("other-" + i, "com.chat", at), false, true, "g" + i));
            FEED.posted(summary("g" + i, at, false));
            most = Math.max(most, FEED.getGroupAlertsHeld());
        }
        check(most == 1, "only the last summary's alert is held, and no shown chat's update: " + most);

        // Then a dismissed one's update that no summary alerts for, and nothing after it.
        twoChatsDismissed(100);
        FEED.posted(child("a", at, false));
        FEED.expireGroupAlerts(at + GroupAlerts.TOGETHER_MS);
        check(FEED.getGroupAlertsHeld() == 1, "a dismissed chat's update waits for its summary");
        FEED.expireGroupAlerts(at + GroupAlerts.TOGETHER_MS + 1);
        check(FEED.getGroupAlertsHeld() == 0, "and is let go of with nothing more posted");
        check(keys().isEmpty(), "the chat stays dismissed");
        at += 60_000;
        FEED.posted(summary("g", at, false));
        check(keys().isEmpty(), "a later alert is not for it");
        FEED.expireGroupAlerts(at + GroupAlerts.TOGETHER_MS + 1);
        check(FEED.getGroupAlertsHeld() == 0, "a summary's alert goes in time too");
        at += 60_000;
        FEED.posted(summary("g", at, false));
        FEED.posted(child("a", at + 10, false));
        check(keys().equals(List.of("a")), "a fresh pair brings it back: " + keys());

        FEED.posted(child("b", at + 20, true));
        FEED.setPaused(true);
        check(FEED.getGroupAlertsHeld() == 0, "a pause keeps nothing but what was dismissed");
        FEED.setPaused(false);
        FEED.setEnabled(false);
    }

    private static void aSummarysAlertDuringAPauseCounts() {
        long before = System.currentTimeMillis() - 60_000;
        long after = System.currentTimeMillis() + 60_000;
        twoChatsDismissed(before);
        FEED.setPaused(true);
        FEED.setPaused(false);
        FEED.replaceAll(List.of(child("a", after + 20, false), child("b", after + 10, true), summary("g", after, false)));
        check(keys().equals(List.of("a")), "in whatever order the shade lists them: " + keys());

        twoChatsDismissed(before);
        FEED.setPaused(true);
        FEED.setPaused(false);
        FEED.replaceAll(List.of(child("a", after, false), summary("g", before, false)));
        check(keys().isEmpty(), "a summary from before the pause alerted for nothing in it");
        FEED.setEnabled(false);
    }

    private static void turningNotificationsOffClosesTheCard() {
        FEED.clear();
        DashboardLayout l = new DashboardLayout(0, 0, 1920, 1080, true);
        Dashboard d = new Dashboard(l, "t", java.time.ZoneId.of("UTC"), Wording.WORDS);
        kotlin.jvm.functions.Function1<List<DashNotification>, Unit> listener = rows -> {
            d.notifications(rows);
            return Unit.INSTANCE;
        };
        FEED.addListener(listener);
        FEED.setEnabled(true);
        FEED.posted(facts("a", "com.chat", 100));
        FEED.posted(facts("b", "com.chat", 200));
        FEED.dismiss("b");
        d.nextFrame(1_000);
        Box list = l.getNotificationsList();
        int y = list.getY() + l.getNotificationRowHeight() / 2;
        d.touch("down", list.getCenterX(), y, 1_000);
        d.touch("up", list.getCenterX(), y, 1_000);
        FEED.setEnabled(true);
        check(d.nextFrame(1_100).getFlex() == FlexSource.NOTIFICATION_CARD, "checked again and still on, the card stays");
        FEED.setEnabled(false);
        check(d.nextFrame(1_200).getFlex() == FlexSource.EMPTY, "turned off, the card and the list go");
        FEED.setEnabled(true);
        FEED.replaceAll(List.of(facts("a", "com.chat", 100), facts("b", "com.chat", 200)));
        check(d.nextFrame(1_300).getFlex() == FlexSource.NOTIFICATIONS && keys().equals(List.of("b", "a")),
                "on again: the list, with nothing dismissed any more");
        FEED.removeListener(listener);
        FEED.setEnabled(false);
    }

    private static void theReportHoldsNoContent() {
        FEED.clear();
        FEED.setEnabled(true);
        FEED.posted(facts("secret-dismissed", "com.secret.app", 1));
        FEED.dismiss("secret-dismissed");
        FEED.posted(facts("secret-key", "com.secret.app", 1));
        FEED.posted(with(facts("s2", "com.secret.app", 2), 1, false, false, "msg", null, false));
        String report = FEED.report();
        check(report.contains("notifications_shown=2") && report.contains("notifications_not_alerting=1"), "counts by verdict: " + report);
        check(report.contains("notifications_posting_apps=1"), "and how many apps posted");
        for (String secret : new String[] {"Alice", "close", "Chat", "com.secret", "secret-key", "secret-dismissed"}) {
            check(!report.contains(secret), "the report never carries " + secret);
        }
        FEED.setEnabled(false);
    }

    private static List<String> keys() {
        List<String> keys = new ArrayList<>();
        for (DashNotification row : FEED.items()) keys.add(row.getKey());
        return keys;
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
