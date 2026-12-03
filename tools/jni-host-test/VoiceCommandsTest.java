// The voice assistant's words on a desktop JVM (spec.md 2.1 as amended 30 November 2026):
// commands (navigate with a town and a road, text, call with a number kind, reply, media,
// play by name, cancel, unknown), answers (yes, change, cancel, picks), contacts matched
// by name with one letter off, the number chosen without asking, and the recognizer's
// prompt. VoiceCommands, VoiceAnswers, ContactMatch and VoiceListenPrompt are pure Kotlin;
// VoiceContacts.load, the contacts provider, needs a phone.
import java.util.ArrayList;
import java.util.List;
import com.jw6ventures.headlink.Contact;
import com.jw6ventures.headlink.ContactMatch;
import com.jw6ventures.headlink.ContactNumber;
import com.jw6ventures.headlink.ListenKind;
import com.jw6ventures.headlink.NumberKind;
import com.jw6ventures.headlink.VoiceAnswer;
import com.jw6ventures.headlink.VoiceAnswers;
import com.jw6ventures.headlink.VoiceCommand;
import com.jw6ventures.headlink.VoiceCommands;
import com.jw6ventures.headlink.VoiceListenPrompt;
import com.jw6ventures.headlink.VoiceText;
import com.jw6ventures.headlink.VoiceWords;

public final class VoiceCommandsTest {
    private static int passed;
    private static final VoiceCommands COMMANDS = VoiceCommands.INSTANCE;
    private static final VoiceAnswers ANSWERS = VoiceAnswers.INSTANCE;
    private static final ContactMatch MATCH = ContactMatch.INSTANCE;

    public static void main(String[] args) {
        words();
        navigate();
        text();
        call();
        reply();
        mediaAndOthers();
        answers();
        numbers();
        fuzzyNames();
        prompts();
        System.out.println("jni-host-test: ok " + passed + " voice command checks");
    }

    private static void words() {
        VoiceWords w = new VoiceWords("Hey,  José — it's   me!");
        check(w.getOrig().equals(List.of("Hey,", "José", "it's", "me!")), "the dash is dropped: " + w.getOrig());
        check(w.getNorm().equals(List.of("hey", "jose", "its", "me")), "folded and stripped: " + w.getNorm());
        check(w.tail(1).equals("José it's me!"), "the tail keeps its trailing punctuation");
        check(new VoiceWords("tell him that I'm late").tail(2).equals("I'm late"), "a leading 'that' is dropped");
        check(VoiceText.INSTANCE.stripFillers(new VoiceWords("okay can you text John")) == 3, "fillers stripped");
        check(VoiceText.INSTANCE.stripFillers(new VoiceWords("okay")) == 0, "a lone okay is kept to be read as yes");
        check(!w.toString().contains("José") && !w.toString().contains("me"), "words are redacted: " + w);
    }

    private static void navigate() {
        navigates("Navigate to the walmart in Rockdale.", "walmart", null, "Rockdale");
        navigates("Navigate to the Walmart on 79 in Rockdale", "Walmart", "79", "Rockdale");
        navigates("find the HEB on Lamar", "HEB", "Lamar", null);
        navigates("Hey, take me to 123 Main Street in Austin", "123 Main Street", null, "Austin");
        navigates("take me to the nearest gas station", "gas station", null, null);
        navigates("get directions to Rockdale", "Rockdale", null, null);
        check(COMMANDS.parse("navigate to") == VoiceCommand.Unknown.INSTANCE, "nothing to navigate to");
        VoiceCommand c = COMMANDS.parse("Navigate to the Walmart on 79 in Rockdale");
        check(c.getKey().equals("navigate"), "the navigate kind");
        check(!c.toString().contains("Walmart") && !c.toString().contains("Rockdale"), "navigate is redacted: " + c);
    }

    private static void navigates(String said, String what, String road, String town) {
        VoiceCommand c = COMMANDS.parse(said);
        check(c instanceof VoiceCommand.Navigate, said + " navigates: " + c);
        check(c.equals(new VoiceCommand.Navigate(what, road, town)), said + " reads as " + what + " / " + road + " / " + town);
    }

    private static List<Contact> johnAndJane() {
        return List.of(
                new Contact("John Smith", List.of(new ContactNumber("+15125550100", NumberKind.MOBILE, false)), false),
                new Contact("Jane Doe", List.of(new ContactNumber("+15125550199", NumberKind.HOME, false)), false));
    }

    private static void text() {
        VoiceCommand c = COMMANDS.parse("Text John, I'm on my way.");
        check(c instanceof VoiceCommand.Text, "a text: " + c);
        VoiceCommand.Text t = (VoiceCommand.Text) c;
        check(t.getFrom() == 1, "the name starts after 'text'");
        ContactMatch.Split split = MATCH.split(t.getWords(), t.getFrom(), johnAndJane());
        check(split.getMatches().size() == 1 && split.getMatches().get(0).getName().equals("John Smith"), "John Smith matched");
        check(split.getUsed() == 1, "one word of name");
        check(t.getWords().tail(t.getFrom() + split.getUsed()).equals("I'm on my way."), "the message keeps its full stop");
        check(c.toString().equals("Text"), "text is redacted: " + c);
        check(c.getKey().equals("text"), "the text kind");
        VoiceCommand longer = COMMANDS.parse("send a text message to Jane Doe saying hello");
        check(longer instanceof VoiceCommand.Text && ((VoiceCommand.Text) longer).getFrom() == 5, "the longest lead wins");
        ContactMatch.Split jane = MATCH.split(((VoiceCommand.Text) longer).getWords(), 5, johnAndJane());
        check(jane.getUsed() == 2 && ((VoiceCommand.Text) longer).getWords().tail(7).equals("hello"), "a full name, then 'saying' dropped");
        check(COMMANDS.parse("text") == VoiceCommand.Unknown.INSTANCE, "text with no one is unknown");
        check(MATCH.split(new VoiceWords("text Bob hi"), 1, johnAndJane()).getMatches().isEmpty(), "no Bob");
    }

    private static void call() {
        VoiceCommand c = COMMANDS.parse("call mom on mobile");
        check(c instanceof VoiceCommand.Call, "a call: " + c);
        VoiceCommand.Call call = (VoiceCommand.Call) c;
        check(call.getKind() == NumberKind.MOBILE, "on mobile");
        check(call.getWords().getNorm().equals(List.of("call", "mom")), "the kind phrase is not part of the name");
        check(call.getFrom() == 1, "the name after 'call'");
        VoiceCommand work = COMMANDS.parse("please dial John Smith at the office");
        check(work instanceof VoiceCommand.Call, "a dial");
        VoiceCommand plain = COMMANDS.parse("ring John");
        check(plain instanceof VoiceCommand.Call && ((VoiceCommand.Call) plain).getKind() == null, "no kind");
        VoiceCommand home = COMMANDS.parse("call home");
        check(home instanceof VoiceCommand.Call && ((VoiceCommand.Call) home).getKind() == null, "'call home' is a name");
        check(COMMANDS.parse("call") == VoiceCommand.Unknown.INSTANCE, "call with no one is unknown");
        VoiceCommand myMom = COMMANDS.parse("Call my mom on mobile.");
        check(myMom instanceof VoiceCommand.Call && ((VoiceCommand.Call) myMom).getFrom() == 2
                && ((VoiceCommand.Call) myMom).getKind() == NumberKind.MOBILE, "'my' before the name is skipped");
        VoiceCommand myMobile = COMMANDS.parse("Call my mobile.");
        check(myMobile instanceof VoiceCommand.Call && ((VoiceCommand.Call) myMobile).getKind() == null
                && ((VoiceCommand.Call) myMobile).getFrom() == 2, "'call my mobile' looks for a contact named mobile");
        VoiceCommand myWife = COMMANDS.parse("text my wife I'm home");
        check(myWife instanceof VoiceCommand.Text && ((VoiceCommand.Text) myWife).getFrom() == 2, "text my wife");
        check(c.toString().equals("Call(kind=MOBILE)"), "call is redacted: " + c);
    }

    private static void reply() {
        VoiceCommand c = COMMANDS.parse("reply I'm late");
        check(c instanceof VoiceCommand.Reply && ((VoiceCommand.Reply) c).getFrom() == 1, "a reply");
        check(COMMANDS.parse("respond") instanceof VoiceCommand.Reply, "a bare reply is allowed");
        check(c.toString().equals("Reply"), "reply is redacted");
    }

    private static void mediaAndOthers() {
        check(COMMANDS.parse("Next song.").equals(new VoiceCommand.Media("next")), "next song");
        check(COMMANDS.parse("pause the music").equals(new VoiceCommand.Media("pause")), "pause");
        check(COMMANDS.parse("go back").equals(new VoiceCommand.Media("previous")), "previous");
        check(COMMANDS.parse("play").equals(new VoiceCommand.Media("play")), "play");
        check(COMMANDS.parse("play music please").equals(new VoiceCommand.Media("play")), "a trailing please is dropped");
        check(COMMANDS.parse("play Taylor Swift").equals(new VoiceCommand.PlaySearch("Taylor Swift")), "play by name");
        check(COMMANDS.parse("play Taylor Swift").toString().equals("PlaySearch"), "play by name is redacted");
        check(COMMANDS.parse("stop") == VoiceCommand.Cancel.INSTANCE, "stop cancels");
        check(COMMANDS.parse("never mind") == VoiceCommand.Cancel.INSTANCE, "never mind cancels");
        check(COMMANDS.parse("what's the weather") == VoiceCommand.Unknown.INSTANCE, "weather is unknown");
        check(COMMANDS.parse("cancelled.") == VoiceCommand.Cancel.INSTANCE, "whisper's cancelled cancels");
        check(COMMANDS.parse("") == VoiceCommand.Unknown.INSTANCE, "nothing is unknown");
    }

    private static void answers() {
        check(ANSWERS.parse("Yes, send it.") == VoiceAnswer.Yes.INSTANCE, "yes send it");
        check(ANSWERS.parse("okay") == VoiceAnswer.Yes.INSTANCE, "okay alone");
        check(ANSWERS.parse("yes please") == VoiceAnswer.Yes.INSTANCE, "yes please");
        check(ANSWERS.parse("That's right") == VoiceAnswer.Yes.INSTANCE, "that's right");
        check(ANSWERS.parse("No, change it.") == VoiceAnswer.Change.INSTANCE, "no change it");
        check(ANSWERS.parse("don't send") == VoiceAnswer.Cancel.INSTANCE, "don't send");
        check(ANSWERS.parse("the second one").equals(new VoiceAnswer.Pick(1)), "the second one");
        check(ANSWERS.parse("first").equals(new VoiceAnswer.Pick(0)), "first");
        check(ANSWERS.parse("number 3").equals(new VoiceAnswer.Pick(2)), "number 3");
        check(ANSWERS.parse("four").equals(new VoiceAnswer.Pick(3)), "four");
        check(ANSWERS.parse("the last one").equals(new VoiceAnswer.Pick(-1)), "the last one");
        check(ANSWERS.parse("Cancelled.") == VoiceAnswer.Cancel.INSTANCE, "whisper's cancelled cancels");
        check(ANSWERS.parse("Yes, and this.") == VoiceAnswer.Yes.INSTANCE, "whisper's 'Yes, and this.' for 'Yes, send it'");
        check(ANSWERS.parse("Yes, send it now.") == VoiceAnswer.Yes.INSTANCE, "yes and only send words");
        check(ANSWERS.parse("Yes, but change it") instanceof VoiceAnswer.Words, "a yes taken back is not a yes");
        check(ANSWERS.parse("yes no wait") instanceof VoiceAnswer.Words, "yes then no is not a yes");
        for (String hedge : new String[] {"Yes, hold off.", "Yes, but wait", "yes after the light", "Yes, call him instead"}) {
            check(ANSWERS.parse(hedge) instanceof VoiceAnswer.Words, "only send words may follow a yes: " + hedge);
        }
        VoiceAnswer words = ANSWERS.parse("Smith");
        check(words instanceof VoiceAnswer.Words, "a name is words");
        check(words.toString().equals("Words(1)"), "words are redacted: " + words);
    }

    private static void numbers() {
        ContactNumber mobile = new ContactNumber("+15125550100", NumberKind.MOBILE, false);
        ContactNumber home = new ContactNumber("+15125550111", NumberKind.HOME, true);
        ContactNumber work = new ContactNumber("+15125550122", NumberKind.WORK, false);
        Contact both = new Contact("John Smith", List.of(mobile, home), false);
        check(MATCH.number(both, null) == home, "the primary beats the mobile");
        check(MATCH.number(both, NumberKind.MOBILE) == mobile, "the kind asked for beats the primary");
        Contact one = new Contact("Jane Doe", List.of(work), false);
        check(MATCH.number(one, null) == work, "the only number");
        Contact plain = new Contact("Ann Lee", List.of(mobile, new ContactNumber("+15125550133", NumberKind.HOME, false)), false);
        check(MATCH.number(plain, null) == mobile, "the only mobile");
        ContactNumber mobile2 = new ContactNumber("+15125550144", NumberKind.MOBILE, false);
        Contact twoMobiles = new Contact("Bo Ray", List.of(mobile, mobile2), false);
        check(MATCH.number(twoMobiles, null) == null, "two mobiles: ask");
        check(!mobile.toString().contains("555") && !both.toString().contains("John"), "contacts are redacted: " + both);
    }

    private static void fuzzyNames() {
        List<Contact> contacts = List.of(
                new Contact("John Smith", List.of(new ContactNumber("+15125550100", NumberKind.MOBILE, false)), false),
                new Contact("Ali Khan", List.of(new ContactNumber("+15125550155", NumberKind.MOBILE, false)), false));
        ContactMatch.Split jon = MATCH.split(new VoiceWords("Jon"), 0, contacts);
        check(jon.getMatches().size() == 1 && jon.getMatches().get(0).getName().equals("John Smith"), "Jon finds John");
        check(MATCH.split(new VoiceWords("Al"), 0, contacts).getMatches().isEmpty(), "Al does not find Ali");
        check(MATCH.split(new VoiceWords("Khan"), 0, contacts).getMatches().size() == 1, "a last name");
        List<Contact> starred = List.of(
                new Contact("John Smith", List.of(), false),
                new Contact("John Baker", List.of(), false),
                new Contact("John Adams", List.of(), true));
        List<Contact> order = MATCH.split(new VoiceWords("John"), 0, starred).getMatches();
        check(order.get(0).getName().equals("John Adams") && order.get(1).getName().equals("John Baker"),
                "starred first, then by name");
        check(MATCH.names(starred).equals(List.of("John Adams", "John Baker", "John Smith")), "names for the prompt");
        check(MATCH.pick(new VoiceWords("Smith"), starred) == starred.get(0), "Smith picks John Smith");
        check(MATCH.pick(new VoiceWords("John"), starred) == null, "John alone picks no one");
        check(MATCH.tokens("O'Brien-Smith, Jr.").equals(List.of("obrien", "smith", "jr")), "name tokens");
    }

    private static void prompts() {
        VoiceListenPrompt prompt = VoiceListenPrompt.INSTANCE;
        check("John Smith, Jane Doe. Navigate to, text, call, reply, play, pause, next song."
                .equals(prompt.build(ListenKind.COMMAND, List.of(), List.of("John Smith", "Jane Doe"))), "the command prompt, names first");
        check("HEB, Walmart. Yes. No, change it. Cancel. First, second, third."
                .equals(prompt.build(ListenKind.ANSWER, List.of("HEB", "Walmart"), List.of("John Smith"))), "the answer prompt, names first");
        check("Navigate to, text, call, reply, play, pause, next song."
                .equals(prompt.build(ListenKind.COMMAND, List.of(), List.of())), "no contacts: the commands alone");
        check(prompt.build(ListenKind.DICTATION, List.of("x"), List.of("y")) == null, "dictation is not steered");
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 200; i++) many.add("Contact Number " + i);
        String cut = prompt.build(ListenKind.COMMAND, List.of(), many);
        check(cut != null && cut.length() <= 800, "cut to 800");
        check(cut != null && cut.endsWith(". Navigate to, text, call, reply, play, pause, next song.")
                && cut.substring(0, cut.indexOf(". Navigate")).matches("(Contact Number \\d+, )*Contact Number \\d+"),
                "names cut at a name boundary, the commands kept whole");
    }

    private static void check(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        passed++;
    }
}
