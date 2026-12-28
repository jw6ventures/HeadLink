// The voice assistant's conversation on a desktop JVM (spec.md 2.1 as amended 30 November
// 2026) over a fake world: texting with a read-back, which contact, which number, change
// and cancel, one retry then giving up with nothing sent, places with numbered pins picked
// by voice or by tap, calls, replies, a part turned off, and a report of counts and outcome
// kinds with no words in it. VoiceDialog and VoiceTally are pure Kotlin; the glue that
// speaks, listens and acts (VoiceAssistant) needs a phone and a car.
import java.util.ArrayList;
import java.util.List;
import com.jw6ventures.headlink.ActOutcome;
import com.jw6ventures.headlink.Contact;
import com.jw6ventures.headlink.ContactNumber;
import com.jw6ventures.headlink.ListenKind;
import com.jw6ventures.headlink.MatchQuality;
import com.jw6ventures.headlink.Next;
import com.jw6ventures.headlink.NumberKind;
import com.jw6ventures.headlink.PartState;
import com.jw6ventures.headlink.Place;
import com.jw6ventures.headlink.PlaceQuery;
import com.jw6ventures.headlink.Repliable;
import com.jw6ventures.headlink.SpeedUnit;
import com.jw6ventures.headlink.SpokenText;
import com.jw6ventures.headlink.Turn;
import com.jw6ventures.headlink.VoiceAction;
import com.jw6ventures.headlink.VoiceDialog;
import com.jw6ventures.headlink.VoiceParts;
import com.jw6ventures.headlink.VoicePanelContent;
import com.jw6ventures.headlink.VoiceSay;
import com.jw6ventures.headlink.VoiceTally;
import com.jw6ventures.headlink.VoiceWorld;

public final class VoiceDialogTest {
    private static int passed;
    private static final String JOHN_MOBILE = "+15125550100";
    private static final String MESSAGE = "I'm on my way";
    private static final Contact JOHN_SMITH =
            new Contact("John Smith", List.of(new ContactNumber(JOHN_MOBILE, NumberKind.MOBILE, false)), false);
    private static final Contact JOHN_BAKER =
            new Contact("John Baker", List.of(new ContactNumber("+15125550177", NumberKind.MOBILE, false)), false);
    private static final Contact JOHN_TWO_NUMBERS = new Contact("John Smith", List.of(
            new ContactNumber(JOHN_MOBILE, NumberKind.MOBILE, false),
            new ContactNumber("+15125550111", NumberKind.HOME, false)), false);
    private static final VoiceParts ALL_ON =
            new VoiceParts(PartState.ON, PartState.ON, PartState.ON, PartState.ON, PartState.ON);

    public static void main(String[] args) {
        textWithAReadBack();
        whichJohn();
        twoMisunderstandingsSendNothing();
        twoPlacesWithPins();
        aChangedUnitIsInTheNextTurn();
        fivePlacesOnTheMap();
        aPlaceThatIsNotExactSaysSo();
        inexactPlacesInAList();
        changeTheMessage();
        aPartTurnedOff();
        callAsksWhichNumber();
        cancelEndsSilently();
        replyToTheNewest();
        replyFromACard();
        replyFromACardWithThePartOff();
        startAndSilence();
        nextHeardForText();
        anUnheardReadBackSendsNothing();
        System.out.println("jni-host-test: ok " + passed + " voice dialog checks");
    }

    private static VoiceWorld world(List<Contact> contacts) {
        return new VoiceWorld(contacts, List.of(), List.of());
    }

    private static VoiceDialog dialog(VoiceTally tally) {
        VoiceDialog dialog = new VoiceDialog(ALL_ON, SpeedUnit.MPH, tally);
        dialog.start();
        return dialog;
    }

    private static Next.Listen listen(Turn turn) {
        check(turn.getNext() instanceof Next.Listen, "listens next: " + turn);
        return (Next.Listen) turn.getNext();
    }

    private static VoiceAction act(Turn turn) {
        check(turn.getNext() instanceof Next.Act, "acts next: " + turn);
        return ((Next.Act) turn.getNext()).getAction();
    }

    // (a) and (j)
    private static void textWithAReadBack() {
        VoiceTally tally = new VoiceTally();
        VoiceDialog dialog = dialog(tally);
        Turn readBack = dialog.heard("Text John I'm on my way", world(List.of(JOHN_SMITH)));
        check("I heard: I'm on my way. Ready to send to John Smith?".equals(readBack.getSay()), "the read-back: " + readBack.getSay());
        check(listen(readBack).getKind() == ListenKind.ANSWER, "an answer is expected");
        VoicePanelContent panel = readBack.getPanel();
        check(panel != null && "Send to John Smith?".equals(panel.getTitle()) && MESSAGE.equals(panel.getBody())
                && "Send".equals(panel.getPrimary()), "the confirm panel");
        check(dialog.getStepName().equals("confirm_send") && "text".equals(dialog.getLastCommand()), "at confirm_send after a text");
        check(!readBack.toString().contains("way") && !readBack.toString().contains("John"), "turns are redacted: " + readBack);
        check(readBack.getMustHear() && dialog.primary() == null, "Send waits for the read-back to be heard");
        check(dialog.said(true) == null && dialog.getStepName().equals("confirm_send"), "heard: the answer is listened for");
        Turn send = dialog.heard("Yes.", world(List.of(JOHN_SMITH)));
        check(send.getSay() == null && send.getPanel() != null && "Sending…".equals(send.getPanel().getTitle()), "sending quietly");
        check(act(send).equals(new VoiceAction.SendSms(JOHN_MOBILE, MESSAGE)), "the SMS without its full stop");
        check(!send.toString().contains(JOHN_MOBILE) && !send.toString().contains("way"), "the act is redacted: " + send);
        Turn sent = dialog.acted(ActOutcome.OK);
        check("Sent.".equals(sent.getSay()) && sent.getNext() == Next.End.INSTANCE, "sent, the end");
        check("sms_sent".equals(dialog.getLastOutcome()), "the outcome");
        String report = tally.report();
        check(report.contains("voice_outcomes=sms_sent:1"), "the outcome reported: " + report);
        check(report.contains("voice_commands=text:1"), "the command reported");
        check(report.contains("voice_conversations=1 voice_listens=2 voice_retries=0"), "counts: " + report);
        check(!report.contains("way") && !report.contains("John") && !report.contains("555"), "no words in the report");
    }

    // Whisper's "Next, John, I'm on my way" for "Text John, I'm on my way".
    private static void nextHeardForText() {
        VoiceDialog dialog = dialog(new VoiceTally());
        Turn readBack = dialog.heard("Next, John, I'm on my way.", world(List.of(JOHN_SMITH)));
        check("I heard: I'm on my way. Ready to send to John Smith?".equals(readBack.getSay()), "next + a contact is a text: " + readBack.getSay());
        check("text".equals(dialog.getLastCommand()), "counted as a text");
        VoiceDialog song = dialog(new VoiceTally());
        Turn next = song.heard("Next song.", world(List.of(JOHN_SMITH)));
        check(act(next).equals(new VoiceAction.Media("next")), "next song is still media");
        VoiceDialog nobody = dialog(new VoiceTally());
        Turn retry = nobody.heard("Next, Bob, I'm late.", world(List.of(JOHN_SMITH)));
        check("unknown".equals(nobody.getLastCommand()) && listen(retry).getKind() == ListenKind.COMMAND,
                "next and no contact is not understood");
    }

    // (b)
    private static void whichJohn() {
        VoiceDialog dialog = dialog(new VoiceTally());
        VoiceWorld world = world(List.of(JOHN_SMITH, JOHN_BAKER));
        Turn which = dialog.heard("Text John I'm on my way", world);
        check("Which John? John Baker or John Smith?".equals(which.getSay()), "which John: " + which.getSay());
        check(listen(which).getExtra().equals(List.of("John Baker", "John Smith")), "the names steer the recognizer");
        check(which.getPanel() != null && which.getPanel().getRows().size() == 2
                && which.getPanel().getRows().get(1).getDetail().equals("mobile"), "the pick rows");
        Turn confirm = dialog.heard("Smith", world);
        check("I heard: I'm on my way. Ready to send to John Smith?".equals(confirm.getSay()), "Smith reaches the read-back");
        check(dialog.getStepName().equals("confirm_send"), "at confirm_send");
    }

    // (c)
    private static void twoMisunderstandingsSendNothing() {
        VoiceTally tally = new VoiceTally();
        VoiceDialog dialog = dialog(tally);
        VoiceWorld world = world(List.of(JOHN_SMITH));
        List<Turn> turns = new ArrayList<>();
        turns.add(dialog.heard("Text John I'm on my way", world));
        Turn retry = dialog.heard("banana split", world);
        turns.add(retry);
        check("Sorry. Should I send it? Say yes, change it, or cancel.".equals(retry.getSay()), "the retry line");
        check(listen(retry).getKind() == ListenKind.ANSWER, "listening again");
        Turn giveUp = dialog.silence();
        turns.add(giveUp);
        check("Message not sent.".equals(giveUp.getSay()) && giveUp.getNext() == Next.End.INSTANCE, "given up");
        check("gave_up".equals(dialog.getLastOutcome()), "the gave_up outcome");
        for (Turn turn : turns) check(!(turn.getNext() instanceof Next.Act), "nothing acted");
        check(tally.report().contains("voice_retries=1"), "one retry counted");
    }

    // A read-back cut off, or never said (no engine, no Bluetooth, a call), sends nothing.
    private static void anUnheardReadBackSendsNothing() {
        VoiceDialog dialog = dialog(new VoiceTally());
        Turn readBack = dialog.heard("Text John I'm on my way", world(List.of(JOHN_SMITH)));
        check(readBack.getMustHear(), "a read-back must be heard");
        Turn stop = dialog.said(false);
        check(stop != null && "Message not sent.".equals(stop.getSay()) && stop.getNext() == Next.End.INSTANCE
                && "not_read_back".equals(dialog.getLastOutcome()), "not heard: not sent");
        check(dialog.primary() == null, "and no Send afterwards");
        VoiceDialog asked = dialog(new VoiceTally());
        Turn question = asked.heard("Text John", world(List.of(JOHN_SMITH)));
        check(!question.getMustHear() && asked.said(false) == null, "an ordinary question may be skipped");
    }

    /** Speed unit changed on the phone while the search runs: what is asked next has it. */
    private static void aChangedUnitIsInTheNextTurn() {
        VoiceDialog dialog = dialog(new VoiceTally());
        dialog.heard("Navigate to the walmart on 79 in Rockdale", world(List.of()));
        dialog.setUnit(SpeedUnit.KMH);
        Turn pick = dialog.found(List.of(place("Walmart Supercenter", 800.0), place("Walmart Neighborhood Market", 3200.0)));
        String near = SpokenText.INSTANCE.distance(800.0, SpeedUnit.KMH);
        check(!near.equals(distance(800.0)) && pick.getSay().contains("Walmart Supercenter, " + near + "."), "spoken: " + pick.getSay());
        check(pick.getPanel().getRows().get(0).getDetail().equals("Rockdale · " + near), "and on the panel");
    }

    private static Place place(String label, double metres) {
        return new Place(label, "Rockdale", 30.65, -97.0 + metres / 100000.0, metres);
    }

    private static String distance(double metres) {
        return SpokenText.INSTANCE.distance(metres, SpeedUnit.MPH);
    }

    // (d)
    private static void twoPlacesWithPins() {
        List<Place> places = List.of(place("Walmart Supercenter", 800.0), place("Walmart Neighborhood Market", 3200.0));
        for (int byRow = 0; byRow < 2; byRow++) {
            VoiceDialog dialog = dialog(new VoiceTally());
            Turn search = dialog.heard("Navigate to the walmart on 79 in Rockdale", world(List.of()));
            check(search.getNext().equals(new Next.Search(new PlaceQuery("walmart", "79", "Rockdale"))), "the search");
            check(search.getSay() == null && "Searching…".equals(search.getPanel().getTitle()), "searching quietly");
            Turn pick = dialog.found(places);
            String expected = "I found 2 places. First, Walmart Supercenter, " + distance(800.0)
                    + ". Second, Walmart Neighborhood Market, " + distance(3200.0) + ". Which one?";
            check(expected.equals(pick.getSay()), "the pick prompt: " + pick.getSay());
            VoicePanelContent panel = pick.getPanel();
            check(panel != null && "Which one?".equals(panel.getTitle()), "the pick panel");
            check(panel.getPins().size() == 2 && panel.getPins().get(0).getLabel().equals("1")
                    && panel.getPins().get(1).getLabel().equals("2"), "two numbered pins");
            check(panel.getRows().get(0).getLabel().equals("1. Walmart Supercenter")
                    && panel.getRows().get(0).getDetail().equals("Rockdale · " + distance(800.0)), "numbered rows");
            check(listen(pick).getExtra().equals(List.of("Walmart Supercenter", "Walmart Neighborhood Market")), "labels steer");
            Turn go = byRow == 0 ? dialog.heard("second", world(List.of())) : dialog.row(1);
            check(go != null && act(go).equals(new VoiceAction.Route(places.get(1))), "the second place routes");
            check(go.getSay() == null && "Starting route…".equals(go.getPanel().getTitle()), "starting quietly");
            Turn routed = dialog.acted(ActOutcome.OK);
            check("Starting route to Walmart Neighborhood Market.".equals(routed.getSay()), "the route said");
            check("routed".equals(dialog.getLastOutcome()), "routed");
        }
    }

    // (d2)
    private static void fivePlacesOnTheMap() {
        List<Place> places = new ArrayList<>();
        for (int i = 1; i <= 5; i++) places.add(place("Store " + i, 1000.0 * i));
        VoiceDialog dialog = dialog(new VoiceTally());
        dialog.heard("find the store in Rockdale", world(List.of()));
        Turn pick = dialog.found(places);
        check("I found 5 places, numbered on the map. Say a number, or tap one.".equals(pick.getSay()), "five on the map");
        check(pick.getPanel().getPins().size() == 5 && pick.getPanel().getPins().get(4).getLabel().equals("5"), "five pins");
        Turn retry = dialog.heard("the blue one", world(List.of()));
        check("Sorry, which one? Say a number from one to five.".equals(retry.getSay()), "the place retry");
        Turn go = dialog.heard("four", world(List.of()));
        check(act(go).equals(new VoiceAction.Route(places.get(3))), "four routes to the fourth");
    }

    private static Place inexact(String label, double metres, MatchQuality match, String asked) {
        return new Place(label, "", 30.65, -97.0 + metres / 100000.0, metres, match, asked);
    }

    // (d3)
    private static void aPlaceThatIsNotExactSaysSo() {
        Place nearest = inexact("1100 Congress Avenue", 3200.0, MatchQuality.NEAREST_NUMBER, "1101 Congress Avenue");
        VoiceDialog dialog = dialog(new VoiceTally());
        dialog.heard("navigate to 1101 Congress Avenue", world(List.of()));
        Turn ask = dialog.found(List.of(nearest));
        check(("I couldn't find 1101 Congress Avenue. The closest is 1100 Congress Avenue, " + distance(3200.0) + ". Go there?").equals(ask.getSay()),
            "said before asking: " + ask.getSay());
        check(ask.getNext() instanceof Next.Listen && ask.getPanel().getRows().get(0).getDetail().equals("Not an exact match · " + distance(3200.0)),
            "nothing starts, and the panel says so: " + ask.getPanel().getRows().get(0).getDetail());
        check(act(dialog.heard("yes", world(List.of()))).equals(new VoiceAction.Route(nearest)), "a yes routes");

        VoiceDialog refused = dialog(new VoiceTally());
        refused.heard("navigate to 1101 Congress Avenue", world(List.of()));
        refused.found(List.of(nearest));
        check("OK, not navigating.".equals(refused.heard("no", world(List.of())).getSay()), "a no doesn't");

        Place estimated = inexact("123 Oak Lane, Austin", 800.0, MatchQuality.ESTIMATED, "123 Oak Lane");
        VoiceDialog guess = dialog(new VoiceTally());
        guess.heard("navigate to 123 Oak Lane", world(List.of()));
        String say = guess.found(List.of(estimated)).getSay();
        check(("I couldn't find 123 Oak Lane exactly. The closest is the estimated position of 123 Oak Lane, Austin, " + distance(800.0) + ". Go there?").equals(say), "an estimate names its town: " + say);

        VoiceDialog none = dialog(new VoiceTally());
        none.heard("navigate to 1101 Congress Avenue", world(List.of()));
        check("I couldn't find 1101 Congress Avenue.".equals(none.found(List.of()).getSay()), "alone only when there is nothing close");
    }

    // (d4)
    private static void inexactPlacesInAList() {
        Place a = inexact("1099 Congress Avenue", 800.0, MatchQuality.NEAREST_NUMBER, "1101 Congress Avenue");
        Place b = inexact("1301 Congress Avenue", 3200.0, MatchQuality.NEAREST_NUMBER, "1101 Congress Avenue");
        VoiceDialog dialog = dialog(new VoiceTally());
        dialog.heard("navigate to 1101 Congress Avenue", world(List.of()));
        Turn pick = dialog.found(List.of(a, b));
        check(("I couldn't find 1101 Congress Avenue. The closest are: First, 1099 Congress Avenue, " + distance(800.0)
            + ". Second, 1301 Congress Avenue, " + distance(3200.0) + ". Which one?").equals(pick.getSay()), "two closest: " + pick.getSay());
        check(pick.getPanel().getRows().stream().allMatch(r -> r.getDetail().startsWith("Not an exact match")), "each marked on the panel");
        Turn asked = dialog.heard("second", world(List.of()));
        check(asked.getNext() instanceof Next.Listen
            && ("1301 Congress Avenue, " + distance(3200.0) + ", is not an exact match. Go there?").equals(asked.getSay()),
            "a spoken pick is asked about: " + asked.getSay());
        check(act(dialog.heard("yes", world(List.of()))).equals(new VoiceAction.Route(b)), "then routes");

        VoiceDialog tapped = dialog(new VoiceTally());
        tapped.heard("navigate to 1101 Congress Avenue", world(List.of()));
        tapped.found(List.of(a, b));
        check(act(tapped.row(1)).equals(new VoiceAction.Route(b)), "a tap is enough");

        Place exact = place("Store 1", 1000.0);
        VoiceDialog mixed = dialog(new VoiceTally());
        mixed.heard("navigate to the store", world(List.of()));
        check(("I found 2 places. First, Store 1, " + distance(1000.0) + ". Second, 1099 Congress Avenue, " + distance(800.0)
            + ", not an exact match. Which one?").equals(mixed.found(List.of(exact, a)).getSay()), "the one that isn't is named");
        check(act(mixed.heard("first", world(List.of()))).equals(new VoiceAction.Route(exact)), "a direct one routes on the pick");

        VoiceDialog many = dialog(new VoiceTally());
        many.heard("navigate to the store", world(List.of()));
        String say = many.found(List.of(exact, a, exact, b)).getSay();
        check("I found 4 places, numbered on the map. Numbers 2 and 4 are not exact matches. Say a number, or tap one.".equals(say), "by number: " + say);
        VoiceDialog all = dialog(new VoiceTally());
        all.heard("navigate to 1101 Congress Avenue", world(List.of()));
        say = all.found(List.of(a, b, a, b)).getSay();
        check("I couldn't find 1101 Congress Avenue. The closest are numbered on the map. Say a number, or tap one.".equals(say), "or all of them: " + say);
    }

    // (e)
    private static void changeTheMessage() {
        VoiceDialog dialog = dialog(new VoiceTally());
        VoiceWorld world = world(List.of(JOHN_SMITH));
        dialog.heard("Text John I'm on my way", world);
        Turn dictate = dialog.heard("No, change it", world);
        check("What's the message for John Smith?".equals(dictate.getSay()), "asks for the message: " + dictate.getSay());
        check(listen(dictate).getKind() == ListenKind.DICTATION, "dictation");
        check("Message for John Smith".equals(dictate.getPanel().getTitle()) && "Done".equals(dictate.getPanel().getPrimary()),
                "the dictation panel");
        check(dialog.primary() == null, "Done is not a send");
        Turn confirm = dialog.heard(" Running ten minutes late!", world);
        check("I heard: Running ten minutes late. Ready to send to John Smith?".equals(confirm.getSay()), "the new read-back");
        check(confirm.getMustHear() && dialog.primary() == null, "no Send while the read-back is unheard");
        check(dialog.said(true) == null, "heard to the end: on to the answer");
        Turn send = dialog.primary();
        check(send != null && act(send).equals(new VoiceAction.SendSms(JOHN_MOBILE, "Running ten minutes late")), "Send tapped");
    }

    // (f)
    private static void aPartTurnedOff() {
        VoiceParts textOff = new VoiceParts(PartState.ON, PartState.OFF, PartState.ON, PartState.ON, PartState.ON);
        VoiceDialog dialog = new VoiceDialog(textOff, SpeedUnit.MPH, new VoiceTally());
        dialog.start();
        Turn off = dialog.heard("Text John I'm on my way", world(List.of(JOHN_SMITH)));
        check("Texting by voice is off. Turn it on in HeadLink's Voice input settings.".equals(off.getSay()), "the part-off line");
        check(off.getNext() == Next.End.INSTANCE && "part_off".equals(dialog.getLastOutcome()), "part_off");
        VoiceParts noMaps = new VoiceParts(PartState.NO_PERMISSION, PartState.ON, PartState.ON, PartState.ON, PartState.ON);
        VoiceDialog maps = new VoiceDialog(noMaps, SpeedUnit.MPH, new VoiceTally());
        maps.start();
        Turn missing = maps.heard("navigate to the walmart", world(List.of()));
        check("Destinations need OsmAnd maps. Choose the maps folder in HeadLink.".equals(missing.getSay()), "needs maps");
        check("part_no_permission".equals(maps.getLastOutcome()), "part_no_permission");
    }

    // (g)
    private static void callAsksWhichNumber() {
        VoiceDialog dialog = dialog(new VoiceTally());
        VoiceWorld world = world(List.of(JOHN_TWO_NUMBERS));
        Turn which = dialog.heard("Call John", world);
        check("Which number for John Smith? mobile or home?".equals(which.getSay()), "which number: " + which.getSay());
        check(which.getPanel().getRows().get(0).getLabel().equals("Mobile")
                && which.getPanel().getRows().get(1).getDetail().equals("+15125550111"), "the number rows");
        Turn calling = dialog.heard("mobile", world);
        check("Calling John Smith, mobile.".equals(calling.getSay()), "calling: " + calling.getSay());
        check(calling.getMustHear() && act(calling).equals(new VoiceAction.Call(JOHN_MOBILE)), "the call, once heard");
        check("Calling John Smith…".equals(calling.getPanel().getTitle()) && calling.getPanel().getPrimary() == null,
                "only Cancel on the panel");
        check(dialog.said(true) == null, "heard: the call goes ahead");
        Turn called = dialog.acted(ActOutcome.OK);
        check(called.getSay() == null && called.getPanel() == null && "called".equals(dialog.getLastOutcome()), "called");
        VoiceDialog unheard = dialog(new VoiceTally());
        unheard.heard("call John on mobile", world);
        Turn notCalled = unheard.said(false);
        check(notCalled != null && "I couldn't say who I was calling, so I didn't call.".equals(notCalled.getSay())
                && notCalled.getNext() == Next.End.INSTANCE && "call_not_announced".equals(unheard.getLastOutcome()),
                "an unannounced call is not placed");
        VoiceDialog direct = dialog(new VoiceTally());
        Turn home = direct.heard("call John at home", world);
        check("Calling John Smith, home.".equals(home.getSay()), "the kind said picks the number");
        VoiceDialog nobody = dialog(new VoiceTally());
        Turn none = nobody.heard("call Zed", world);
        check("I couldn't find Zed in your contacts.".equals(none.getSay()) && "no_contact".equals(nobody.getLastOutcome()),
                "no contact: " + none.getSay());
    }

    // (h)
    private static void cancelEndsSilently() {
        VoiceTally tally = new VoiceTally();
        VoiceDialog dialog = dialog(tally);
        dialog.heard("Text John I'm on my way", world(List.of(JOHN_SMITH)));
        check(dialog.cancel().equals(new Turn(null, null, Next.End.INSTANCE)), "cancel is silent and closes the panel");
        check("cancelled".equals(dialog.getLastOutcome()), "cancelled");
        check(tally.report().contains("voice_outcomes=cancelled:1"), "cancel counted once");
    }

    // (i)
    private static void replyToTheNewest() {
        VoiceDialog dialog = dialog(new VoiceTally());
        VoiceWorld world = new VoiceWorld(List.of(), List.of(new Repliable("key-1", "Sarah", 7L)), List.of());
        Turn confirm = dialog.heard("reply I'm late", world);
        check("I heard: I'm late. Ready to send to Sarah?".equals(confirm.getSay()), "the reply read-back: " + confirm.getSay());
        check(confirm.getMustHear(), "a reply's read-back must be heard too");
        dialog.said(true);
        Turn send = dialog.heard("send it", world);
        check(act(send).equals(new VoiceAction.Reply("key-1", 7L, "I'm late")), "the reply, bound to the offer confirmed");
        check("Sent.".equals(dialog.acted(ActOutcome.OK).getSay()) && "replied".equals(dialog.getLastOutcome()), "replied");
        VoiceDialog empty = dialog(new VoiceTally());
        Turn none = empty.heard("reply", new VoiceWorld(List.of(), List.of(), List.of()));
        check("There's no message to reply to.".equals(none.getSay()), "nothing to reply to");
    }

    private static void replyFromACard() {
        VoiceTally tally = new VoiceTally();
        VoiceDialog dialog = new VoiceDialog(ALL_ON, SpeedUnit.MPH, tally);
        Turn ask = dialog.startReply(new Repliable("key-1", "Sarah", 7L));
        check("What's your reply to Sarah?".equals(ask.getSay()), "it opens at the reply's question: " + ask.getSay());
        check(listen(ask).getKind() == ListenKind.DICTATION, "and listens for the words, not a command");
        check("reply".equals(dialog.getLastCommand()) && tally.report().contains("reply:1"), "counted as a reply: " + tally.report());
        // A newer message in the world is never the one answered.
        VoiceWorld world = new VoiceWorld(List.of(), List.of(new Repliable("key-2", "Bob", 9L)), List.of());
        Turn confirm = dialog.heard("I'm late", world);
        check("I heard: I'm late. Ready to send to Sarah?".equals(confirm.getSay()), "the same read-back: " + confirm.getSay());
        dialog.said(true);
        check(act(dialog.heard("send it", world)).equals(new VoiceAction.Reply("key-1", 7L, "I'm late")), "through the offer the card held");
        Turn failed = dialog.acted(ActOutcome.FAILED);
        check(failed.getSay() != null && failed.getNext() == Next.End.INSTANCE, "an offer updated or gone since is said and sends nothing");
    }

    private static void replyFromACardWithThePartOff() {
        VoiceParts off = new VoiceParts(PartState.ON, PartState.ON, PartState.ON, PartState.OFF, PartState.ON);
        Turn turn = new VoiceDialog(off, SpeedUnit.MPH, new VoiceTally()).startReply(new Repliable("key-1", "Sarah", 7L));
        check(turn.getNext() == Next.End.INSTANCE, "turned off since the card was drawn: told so, and over");
    }

    private static void startAndSilence() {
        VoiceDialog dialog = new VoiceDialog(ALL_ON, SpeedUnit.MPH, new VoiceTally());
        Turn start = dialog.start();
        check(start.getSay() == null && listen(start).getKind() == ListenKind.COMMAND, "start listens for a command quietly");
        check("What can I do?".equals(start.getPanel().getTitle())
                && "Say: navigate to…, text…, call…, reply, or play…".equals(start.getPanel().getBody())
                && "Done".equals(start.getPanel().getPrimary()), "the start panel");
        Turn retry = dialog.silence();
        check("Sorry, I didn't catch that. Say navigate to a place, text or call someone, reply, or play music."
                .equals(retry.getSay()), "the command retry");
        Turn giveUp = dialog.heard("what's the weather", world(List.of()));
        check("Sorry, I still didn't catch that.".equals(giveUp.getSay()) && "unknown".equals(dialog.getLastCommand()),
                "the command give-up");
        check(VoiceSay.LISTENING.equals("Listening…") && VoiceSay.LISTENING_READY.equals("Getting ready…")
                && VoiceSay.WORKING.equals("One moment…"), "the status values");
        Turn failed = new VoiceDialog(ALL_ON, SpeedUnit.MPH, new VoiceTally()).failed("Speech recognition failed.", "recognizer_failed");
        check("Speech recognition failed.".equals(failed.getSay()) && failed.getNext() == Next.End.INSTANCE, "failed ends");
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
