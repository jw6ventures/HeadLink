# Audio and speech

Sound reaches the truck by three routes, and only one of them is HeadLink's own work on
the wire:

| What | Route | Default | Code |
| --- | --- | --- | --- |
| Everything the phone plays (music, podcasts, calls, other apps' navigation, alarms) | Ordinary Bluetooth A2DP (and HFP for calls), set up by Android | Always | None in this project |
| HeadLink's spoken output: read-aloud notifications, turn prompts, weather alerts, search-ahead results, the voice assistant's questions and answers | Android `TextToSpeech`, played over the A2DP route | On, Bluetooth only | `Speaker.kt`, `SpeechRules.kt`, `VoicePrompts.kt`, `SpokenText.kt` |
| Audio HeadLink generates itself, sent inside the Android Auto session | The projection's PCM `MEDIA` channel over USB or Wi-Fi | **Off** ("Audio out over USB") | `AudioSource.kt`, `core/aap-session` |

The rule is in spec.md §2.2: the projection audio channel is not the route for the
phone's general audio.

## Phone audio goes over Bluetooth A2DP

**What.** The phone stays paired to the truck as an ordinary Bluetooth audio device.
Android routes media to it, so all of the phone's audio plays in the truck and the phone
speaker stays quiet. HeadLink adds no code, permission or setting for this. Calls use the
truck's own Bluetooth hands-free profile in the same way.

**Why A2DP and not the USB audio channel.** The goal was "all of the phone's audio, in the
truck and only in the truck". Three routes were weighed:

| Route | What it does | Why it lost or won |
| --- | --- | --- |
| Bluetooth A2DP | A real output route: the phone speaker goes silent | Covers every audio category Android routes there. No code, no permission. **Chosen.** |
| `AudioPlaybackCapture` over the USB audio channel | Copies some of the audio: playback continues on the phone too | Captures only `USAGE_MEDIA`/`GAME`/`UNKNOWN`, so navigation prompts, notifications, alarms and calls can't be captured. Any app can opt out. Needs MediaProjection, which spec.md §5.2 forbids, plus a per-session consent prompt. Closed; don't re-propose it without new information. |
| Privileged audio-policy routing | What real Android Auto does | Needs signature/privileged permissions, which an ordinary app can't hold |

The Android Auto `bluetooth` service in discovery carries no audio. Its descriptor is an
adapter address and a list of pairing methods, used to start an ordinary pairing. It
stays closed (spec.md §8.1).

**Coexistence with a session.** A2DP keeps playing through a live session:

- **Wired**: both orders work. A2DP connected first and then the session, or the
  session first and then A2DP.
- **Wireless**: on the truck, HFP and A2DP stayed connected through wireless
  sessions and music kept playing through the truck (operator: "It worked perfectly").
  They dropped only at the orderly power-down when the engine was turned off. The
  wireless link's report logs every A2DP and HFP change for the car while it is up
  (see [connecting.md](connecting.md)).

**Limits worth knowing.**

- SYNC 4 plays A2DP only while **Bluetooth audio is its selected source**. With the radio
  or another source selected, the phone, including its spoken prompts, is not heard. The
  phone can't tell the difference: A2DP is still connected. The owner accepts this. The
  AAP speech channel (below) would be the only fix.
- "The phone speaker is silent" and per-category coverage (media, other apps' navigation
  prompts, notifications, alarms, UI sounds) were never checked one by one. A2DP routing
  makes them near-certain, but they are assumed rather than measured.
- Nobody has tested whether a USB audio focus request (with "Audio out over USB" on)
  takes the car's source away from Bluetooth. That doesn't matter while the option
  is off by default, but it matters again if anyone turns it on for real use.

**Verified:** on the truck, wired (both orders) and wireless, by ear.

## Media controls

The car's transport buttons and the now-playing text control and describe whatever
player is running on the phone. HeadLink owns no media session and plays nothing for
this: buttons go out through `AudioManager.dispatchMediaKeyEvent` (no permission), and the
now-playing text needs the notification listener (`MediaAccessService`). Without that
grant, the car is sent a stopped, empty state. The playback itself is A2DP's. See
`MediaControl.kt` and [dashboard.md](dashboard.md) for the media tile.

## The projection audio channel (app-owned audio)

Older code comments call this P5.3.

**What.** With **Settings → Media → Audio out over USB** on (saved setting `audio`,
default off, available only when the attempt runs to projection), the session opens one
advertised audio channel, takes audio focus and streams PCM. The only thing it ever
sends is `AudioSource`'s test signal: 440 Hz on the left channel and 880 Hz on the right,
at a quarter of full scale. An operator hears a chord, and a swapped pair of channels is
audible. HeadLink has no other app-owned audio to send. Speech uses Bluetooth, not this
channel. The name says USB, but the session is the same over wireless.

**Why it is kept although nothing uses it.** It works and has passed on the truck, and
the session code that runs it is the same multi-stream code video runs on
(`ProjectionState` holds a `Vec<StreamState>` with video at index 0; `MediaLink` is
generic over a codec). Removing it would mean refactoring the video path for no gain. It
is the starting point for an AAP speech channel if one is ever built.

**Where.**

| Piece | Location |
| --- | --- |
| Channel choice and format check | `core/aap-session/src/discovery.rs`: `AudioChoice`, `AudioConfigChoice::usable`, `audio_channel` |
| Open, setup, focus, start, pause, stop, underflow | `core/aap-session/src/projection.rs`: `open_audio`, `request_audio_setup`, `request_audio_focus`, `audio_focus_response`, `start_audio`, `pause_audio`, `stop_audio`, `audio_underflow`, `audio_buffer_bytes` |
| PCM link and size limit | `core/aap-session/src/media.rs`: `AUDIO_UNIT_LIMIT`, `DEFAULT_AUDIO_LIMIT` |
| JNI config keys | `core/aap-jni/src/manager.rs`: `audio` (default false), `audio_focus_wait_ms` (default 10000) |
| App side | `AudioSource.kt` (`AudioStartParams`, the tone thread `aap-audio`), `ProjectionService.startAudio`/`stopAudio` |
| Message ids | `core/aap-proto/src/lib.rs`: `AUDIO_FOCUS_REQUEST`/`RESPONSE` (0x0012/0x0013, control channel), `av::AUDIO_UNDERFLOW` (0x800B) |

**Channel choice and format.** Ford SYNC 4.0 advertises four audio channels: PCM and
AAC, each for `MEDIA` and `SPEECH`. Media channels are 48000/16/2 and speech channels are
48000/16/1, not the conventional 16 kHz. HeadLink takes at most one: PCM carrying
`MEDIA`, because PCM needs no encoder. The phone checks the format itself and refuses
rather than guesses: sample rate 48000 or 16000, 16-bit only, one or two channels. Any
other format is recorded as a discovery issue, and the channel is never opened. Buffers
are 2048 frames at 48 kHz (8192 bytes, about 42.7 ms at stereo) or 1024 frames at 16 kHz.
The app paces itself from those figures on its own thread. Timestamps come from the
sample counter, not the wall clock.

**Audio focus** is a control-channel exchange, separate from video focus (spec.md §8.1):

- HeadLink sends `AUDIO_FOCUS_REQUEST(GAIN)` once the channel is open and set up. Only a
  grant (`GAIN`, `GAIN_MEDIA_ONLY`, `GAIN_TRANSIENT`) sends the start indication. A head
  unit's mixer may have no route open before it grants.
  `GAIN_TRANSIENT_GUIDANCE_ONLY` is not treated as a grant, because HeadLink has no
  guidance audio on this channel.
- **Only the response's required state field decides.** The vendored schema names
  field 2 `granted`, but it is the `unsolicited` flag: Ford sends it false both when
  granting and when refusing. Gating on it once threw away a real grant. Field 2 is used
  only to tell a refusal (`audio_focus_denials`) apart from a state the head unit
  volunteered (`audio_focus_volunteered`). The lab simulator was written from the same
  misreading and agreed with the bug, which is why spec.md §8.1 now says a field must be
  settled by behaviour, not by its name.
- **A loss pauses; it doesn't end.** `LOSS` or a refusal stops production and discards
  the queue, but keeps the stream set up and the request standing, so a later grant
  resumes without renegotiating.
- **HeadLink never ducks its own media.** `LOSS_TRANSIENT_CAN_DUCK` is counted, and the
  PCM keeps flowing at full amplitude. The head unit lowers the channel in its own mixer.
- **`RELEASE` belongs to a grant.** It is sent on any stop (operator, projection limit, or
  head-unit shutdown) only if focus was actually held. It is also sent if a focus
  response failed to decode (`audio_focus_uncertain`), because then "never granted"
  can't be proved. SYNC 3.4 owners report a focus/duck state that wedges until the cable
  is pulled, so a grant must never be left dangling.
- The report keeps the whole focus sequence (`audio_focus_sequence`,
  `elapsed_ms:state:unsolicited`), not just the last state. A denial and "a loss, then a
  grant" can look the same in the last state alone (spec.md §10).
- Android Auto itself asks for audio focus only when an app on the phone takes Android
  audio focus. HeadLink asks at the streaming step, with nothing playing yet. Ford
  granted it anyway.

**Underflow.** `0x800B AUDIO_UNDERFLOW` comes from the head unit when its mixer runs dry.
It is accepted, counted (`audio_underflows`) and never answered. Its body is not decoded,
because schemas disagree on whether it has one, so only the body length is kept. It is
evidence about HeadLink's pacing, not about the truck. Ford has never sent one.

**Interleaving.** Video keyframes span several fragments, and some head units abort a
message if a frame from another channel arrives in the middle of it. Two things make this
safe. `Session::send_on` queues every fragment of a message before it returns, so nothing
can be queued in between. And `AUDIO_UNIT_LIMIT` refuses any PCM buffer that wouldn't fit
in one outbound fragment, so an audio message is always a single frame. Keep both if this
code changes.

**Every audio failure is non-fatal**: a refused open, a refused setup, a denied or
unanswered focus request, a stalled window, or an app-side failure (`nativeAudioFailed`)
each stop the audio and leave the picture running.

**Verified:** on the truck: the tone was heard from the vehicle speakers for 40.8 s, 958
buffers, zero underflows, with focus acquired and released cleanly. Ford's audio
acknowledgement window is 40 (its video window is 4). Lab: the lab receiver checks the
received PCM with a Goertzel filter at both frequencies on both channels, and an
injected underflow, and the interleaving check passes with fragmenting keyframes. Host
tests in `core/aap-session/tests/projection.rs` (the `audio_*` and `a_*audio*` tests).
Open: whether a head unit runs "ackless" audio can't be detected (`HeadUnitInfo` carries
no version), and pacing under real load is unmeasured.

## Speech

Older code comments call this P8.

HeadLink speaks through Android's public `TextToSpeech` API, over the Bluetooth route
that already carries the phone's audio. It speaks only during a session that shows the
dashboard, wired or wireless. It never speaks on the phone's own speaker.

### The engine

- The app binds whatever engine is the system default and never picks or bundles one.
  Voice, rate and pitch belong to Android's text-to-speech settings.
  `SpeechEngines.default` predicts which engine will bind (system default, else the
  first system engine, else the first), and the engine that actually binds replaces the
  prediction.
- The manifest's `<queries>` has an `android.intent.action.TTS_SERVICE` entry. On
  targetSdk 30 and later the app can't see any engine without it, and initialisation
  fails silently. It is a visibility declaration, not a permission.
  `tools/verify-apk.sh` checks that it is there.
- It needs an English voice: the device locale if that is English, else `Locale.US`.
  "Ready" means the engine answered at least `LANG_AVAILABLE`.
- **Lifetime.** `Speaker.bind` runs when a dashboard session starts, and
  `Speaker.release` runs first thing in `stopProjection`. Initialisation is asynchronous.
  A prompt that arrives before the engine is ready is dropped (`no_engine`), not queued,
  because a late turn prompt is wrong.
- **Offline.** HeadLink can't stop an engine from using the network, so it shows whether
  the engine holds `INTERNET`. Home shows "Speech: <engine>", "Speech: <engine> (this
  engine can use the network)" or "Speech: no engine installed", with a **Text-to-speech
  settings** button. On the GrapheneOS Pixel the default engine,
  `app.grapheneos.speechservices`, holds no `INTERNET` permission.

### `Speaker`: the one owner of spoken output

`Speaker.kt` is the Android glue and runs on the main thread only. Every decision is in
`SpeechQueue` (`SpeechRules.kt`), which is pure, host-tested, and never sees the words.

- **Bluetooth only.** Before every utterance, `AudioManager.getDevices(GET_DEVICES_OUTPUTS)`
  must include a `TYPE_BLUETOOTH_A2DP` device. This is checked fresh each time, never
  cached. With none, nothing is said and it is counted `no_bluetooth`.
- **When Bluetooth drops mid-utterance**, an `AudioDeviceCallback` stops speech the
  moment the last A2DP output is removed (`bluetooth_lost`). Otherwise the rest of the
  sentence would finish on the phone speaker. Weather alerts waiting their turn then meet
  the gate and are counted. The trip panel's speaker button shows a warning mark whenever
  speech can't happen (no ready engine or no A2DP output). It is refreshed every second
  (`SPEECH_CHECK_MS`).
- **Audio attributes.** Everything is spoken as `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`,
  `CONTENT_TYPE_SPEECH`. Read-aloud notifications once used `USAGE_ASSISTANT`. That
  stream's volume sits far below media's, and the volume rocker doesn't reach it, so on
  the truck a read notification was barely audible while turn prompts were fine.
- **Media pause or duck.** Android's TTS service doesn't take audio focus for the
  caller, so `Speaker` requests it just before playback. The kind follows **While
  speaking**:
  - **Pause media** (default): `AUDIOFOCUS_GAIN_TRANSIENT`. Well-behaved players pause
    and resume on their own, so HeadLink never presses play and never restarts something
    the driver paused. A player that ignores the focus loss keeps playing under the voice,
    because Android doesn't force a pause.
  - **Lower volume**: `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`. Android enforces the duck.
    Podcast and audiobook players often pause instead.
- **Focus is always given back.** The grant is abandoned `FOCUS_LINGER_MS` (1 s) after
  the last utterance ends, whether it finished, was stopped or failed. An utterance that
  starts within that second shares the grant. So "Rerouting" and the new route's first
  prompt don't make the music restart and stop again. At session end, focus is given
  back at once. If another app takes focus away (`LOSS` or `LOSS_TRANSIENT`), speech
  stops (`focus_lost`). If Android refuses focus, nothing is said (`no_focus`), and
  nothing already playing is cut off. A dangling grant would leave the phone's music
  paused, so every stop path gives it back.
- **Lead-in.** After 3 s of quiet (`LEAD_IN_AFTER_IDLE_MS`), playback has a 300 ms
  lead-in (`LEAD_IN_MS`), whether live or cached. Both figures are constants and
  haven't been tuned on the truck.
- **Held during calls.** Turn prompts, weather alerts and the sample are skipped while a
  call is ringing or connected (`in_call`). SYNC may drop A2DP for HFP, which would lose
  the prompt. Or it may keep A2DP up and speak the prompt over the call. Silence is
  better than either. A call is `CallControl.state` in any phase but `NONE`/`ENDED`, or
  else an `AudioManager` mode of ringtone, in-call, in-communication or call screening.
  That covers calls with Call controls off and needs no permission. Notification
  read-aloud is not held during a call. The rule lives in one place, `SpeechQueue.guide`.
- **Priority.**

  | Arriving | While this is being said | Result |
  | --- | --- | --- |
  | Turn prompt | Anything | Cuts it off. A cut-off notification isn't resumed |
  | Notification tap | A turn prompt or weather alert | Dropped, not queued |
  | Notification tap | Another notification | Newest tap wins (`replaced`) |
  | Notification tap | The same notification, on its row or its card | Stops it (`stopped_by_tap`) |
  | Dismiss on its card | The same notification | Stops it (`stopped`) |
  | Weather alert | A turn prompt or another alert | Waits its turn, then is said. Never cuts either off |
  | Weather alert | A notification | Cuts it off |
  | Search-ahead result | A turn prompt | Waits up to 10 s, then is said anyway |

### Reading a tapped notification aloud

Tapping a notification row on the dashboard reads it aloud, and opens its card
([dashboard.md](dashboard.md#notifications)). Notifications are never read
automatically as they arrive.

- **What is said:** the sender and the text, never the app's name: "Sarah. Running ten
  minutes late." `ReadAloudText.compose` takes `EXTRA_BIG_TEXT`, else the last
  `MessagingStyle` message (with its sender), else `EXTRA_TEXT`. This order differs from
  the tile's on purpose: the tile shows the short text, and reading aloud gives the long
  one. If the row's title fell back to the app's name, no name is said.
- **The full text is fetched only at the moment of the tap**, and only once the queue has
  decided to speak. `MediaAccessService` answers `getActiveNotifications(arrayOf(key))`
  through `Speaker.textSource`. If the notification has been dismissed since, the tile's
  own first line is read, because that is what the driver tapped.
- Whitespace is collapsed. Text over 400 characters (about 30 s) is cut at a word and
  ends with "Message truncated."
- The row stays lit while it is read (`Speaker.readingListener` →
  `Dashboard.reading`). Tapping it again, or its card, stops the reading. The card's 30 s
  run from the end of the read. Back leaves the read going; Dismiss stops it.
- Governed by **Settings → Notifications and calls → Read aloud when tapped** (default
  on). It shows only while dashboard notifications are on.

### Turn prompts

`Guide.publish` feeds every step update to `VoicePrompts` (pure, host-tested). It returns
at most one prompt, which goes to `Speaker.guide`. The words are built by `SpokenText`
from the same `Maneuvers.instruction` that the turn card and cluster show, so the voice
and the screen can't disagree about the maneuver. Routing and the step data are described
in [navigation.md](navigation.md).

**Speed** comes from the car's validated `car_speed`, else its validated
`gps_speed`, else the phone's `Location.speed` (`Dashboard.guidanceSpeed`). With none,
the step's own pace (the route's metres over seconds) is used. Speed is used for timing
only and never reported.

**When.** Each maneuver has up to three stages. Each is said at most once per step. A
stage fires on the first update where the distance to the maneuver is at or under
`max(minimum, speed × lead × timing)`:

| Stage | Lead at Normal | Minimum | Example |
| --- | --- | --- | --- |
| Early | 50 s | 800 m | "In 1 mile, turn right onto Main Street" |
| Prepare | 15 s | 150 m | "In 500 feet, turn right onto Main Street" |
| At the turn | 4 s | 30 m | "Turn right onto Main Street" |

Timing **Earlier / Normal / Later** multiplies the lead by 1.3 / 1.0 / 0.75. The minimums
never scale. These numbers are a starting point and haven't been tuned on a drive.

**Slow speech engines.** HeadLink asks the engine to render upcoming prompts while
speech is idle. A finished clip with the exact words plays at the normal trigger,
using the same Bluetooth, call and audio-focus rules as live speech. At the turn has
stable wording; distance prompts can miss the cache if the driving speed or the
distance at the triggering fix changes the words. If there is no matching clip ready
when a prompt is due, HeadLink requests live speech immediately; it never waits on
the cache. This reduces provider delays but cannot guarantee timing on a miss.

Rules that keep it quiet:

- **Early is skipped on short legs**: a step shorter than twice the Prepare distance
  when first seen gets Prepare and At the turn only.
- **A stage first seen late collapses.** A step first seen inside Prepare gets Prepare
  only, never a late Early as well. A route started near its first turn opens with
  Prepare.
- **Straight is silent**, except when the road name changes (with street names on), and
  then only at Prepare.
- **Close turns chain** (Full detail): when the next maneuver is within 150 m, At the turn
  adds "then turn left", and the next step's Prepare is suppressed.
- **Keep before an exit** (Full detail): an exit's Prepare that follows a keep says "keep
  right, then take the exit on the right".
- **Reroutes**: "Rerouting" once per re-route (if Announce rerouting is on). A new route
  gives every step a new id, which would repeat everything. So each spoken stage is kept
  for 20 s with its position along the distance driven. A new route's step of the same
  maneuver type within 30 m starts as already announced. Distance driven is dead
  reckoning from speed, because no car seen sends `ODOMETER`.
- **Arrival**: the final approach gets a Prepare (for example "In 300 feet, arrive at
  the destination"), then "You have arrived" once per route (if Announce arrival is on).
- **Turning the toggle on while driving** (from the trip panel) at once says the current
  step's prompt as confirmation. Stage progress is tracked while muted, so no backlog
  plays. Turning it on from the phone says nothing; the phone has Play a sample instead.

**What is said.**

- **Distances in words**, in the header speed unit's system. The unit changed on the phone
  during a drive is in the next prompt; one being spoken finishes in the old. Imperial: feet rounded to
  100 up to and including 1000 ft, then "a quarter mile", "half a mile", "three quarters
  of a mile", "1 mile", then half miles ("1 and a half miles"). Feet go up to 1000 so that
  a 30 mph Prepare (about 200 m) is "600 feet", not "a quarter mile". Metric: metres
  rounded to 50, then half kilometres. Never zero.
- **Street names in words** (`SpokenText.road`), for the voice only. The card and cluster
  keep OSM's text. `I 35`/`IH 35` → "Interstate 35", `US 290` → "U S 290", `SH`/`TX` →
  "State Highway", `FM` → "Farm to Market", `RM` → "Ranch to Market", `CR` → "County
  Road", and a trailing `N/S/E/W` → "North" and so on. The prefixes are Texas ones because
  the real map is Texas. Unknown text passes through unchanged.
- **Roundabouts** use ordinals: "At the roundabout, take the 2nd exit".
- **Say street names** off gives "Turn right".

**The trip-panel toggle.** A speaker button sits beside End route on the dashboard. It
saves `voice_guidance` on every press, so a route started muted stays muted. The phone's
**Speak turn prompts** switch is the same saved value, and each follows the other. The
mute is applied in `Speaker`, not in `VoicePrompts`, so a prompt due while muted is
counted `toggle_off`. A re-route or arrival while muted uses up its one announcement.
Layout and drawing are in [dashboard.md](dashboard.md).

### Other things spoken

These go through the same `Speaker` path, Bluetooth gate, call rule and trip-panel
toggle:

- **Weather alerts** (Settings → Weather → Speak weather alerts): "Weather alert." and
  the headline, once per alert per drive. See [dashboard.md](dashboard.md).
- **Search ahead results** (`AheadSearcher` → `Speaker.announce`). See
  [navigation.md](navigation.md).

### Settings

| Setting | Where | Saved key | Default | Takes effect |
| --- | --- | --- | --- | --- |
| Speak turn prompts (= trip-panel toggle) | Maps & routing → Voice guidance | `voice_guidance` | On | At once |
| Prompts: Early, Prepare, At the turn | same | `voice_early`, `voice_prepare`, `voice_at_turn` | All on | At once |
| Timing: Earlier / Normal / Later | same | `voice_timing` | Normal | At once |
| Detail: Brief / Full | same | `voice_detail` | Full | At once |
| Say street names | same | `voice_street_names` | On | At once |
| Announce rerouting / Announce arrival | same | `voice_announce_reroute`, `voice_announce_arrival` | On | At once |
| Read aloud when tapped | Settings → Notifications and calls | `read_aloud` | On | The next time you connect |
| While speaking: Pause media / Lower volume | Settings → Speech | `speech_media` | Pause media | The next time you connect |

Changes on the Voice guidance card reach a running drive through `Guide.voiceChanged`.
Choices are stored by label, never by position, and an unknown value reads as the default.

**Play a sample** (on the Voice guidance card) says "In 500 feet, turn right onto Main
Street", or "In 150 metres, …" in km/h, through the prompt's path: call rule, engine,
Bluetooth gate, focus, lead-in and flush. It answers "can the truck hear the phone?", so
two things differ from a prompt:

- The trip-panel toggle doesn't silence it. The phone notes it when the toggle is off.
- It is counted on its own report line (`voice_samples_*`), never as a prompt.

When not connected to the car, it binds the engine for the sample alone. It waits up to 10 s
for the engine to start, then releases it. The phone shows the outcome in words
(`SampleOutcome`): spoken, no engine, no English voice, no Bluetooth, in a call, and so
on.

### Report and privacy

Counts only, never content (spec.md §10). The report has four speech lines (from
`Speaker.report`/`SpeechQueue.report`), plus weather alerts and samples:

- `speech_engine` (package or `none`), `speech_engine_internet`, `speech_ready`,
  `speech_media`, `speech_read_aloud`, `speech_gate` (`bluetooth`, or `lab` when the
  debug override was on).
- `notifications_read_*` and `voice_prompts_*`: requests, starts, spoken per stage (every
  stage listed, 0 when none), each way an utterance ended, and each skip reason that can
  apply to that kind.
- `speech_focus_requests/denied/abandons/held`, `speech_lead_ins`.

Never logged or reported: the spoken text, sender, app, notification key, street,
destination or speed. The event log says only "notification read aloud", "dashboard
notification dismissed" or "voice prompt (prepare)".

### Testing and verified state

- **Host tests**: `tools/jni-host-test/SpeechQueueTest.java` covers priority, gating,
  focus linger, lead-in and counts. `VoicePromptsTest.java` covers stage timing, the quiet
  rules, reroute dedupe, distances in words and road names.
- **Emulator lab** (`tools/emulator-lab.sh speech`, `voice`; see
  [development.md](development.md)): the emulator has no A2DP device and no TTS engine.
  So a debug-only intent extra (`lab_speech_bluetooth`) passes the Bluetooth gate, and
  the report says `speech_gate=lab`. The lab player supplies a silent stand-in engine.
  eSpeak NG is used instead if it is placed at `$OPENAUTO_CACHE/tts/espeak-ng.apk`.
  `LAB_SPEECH_ENGINE=none` checks the no-engine path. The lab checks counts, the toggle,
  the phone card and sample, and that no text reaches the report. Nothing in the lab
  listens to the audio.
- **Truck**: turn prompts have been heard through the truck's speakers in normal use, and
  the read-aloud volume problem above was found there. Not on record: a structured drive
  check of every stage, the toggle silencing and restoring prompts from the driver's
  seat, a prompt cutting off a notification, and the phone speaker staying silent. Also
  unconfirmed on the truck: read-aloud at the corrected volume, real players' pause
  versus duck behaviour, the 300 ms lead-in, the 1 s linger, the prompt timing at speed,
  and which of Ford's speed sensors feeds it.

### Not built

- **The AAP speech channel** (Ford's 48000/16/1 PCM `SPEECH` channel). It is what real
  Android Auto uses, and it would be heard whatever source SYNC has selected. It needs a
  second concurrent audio stream in the session, speech-type focus
  (`GAIN_TRANSIENT_MAY_DUCK`, then `RELEASE`, with SYNC's reported duck wedge in mind),
  and the A2DP-versus-USB-focus check above. Not scheduled.
- **Synthesis to PCM played through HeadLink's own `AudioTrack`** pinned to the A2DP
  device. This is the fallback if default routing ever misbehaves, and it would be the
  first half of speech-channel work. Not needed so far.

## Voice input: the car's microphone

`CarMic` captures one push-to-talk utterance from the car's own microphone, carried
as bytes on the session link's `av_input` channel (spec.md §2.1 and §8.1 as amended
4 December 2026). It replaced capture over the phone's Bluetooth hands-free link
(HFP/SCO): on real drives Android refused the `microphone` foreground-service type to
wirelessly started sessions, so capture came back as digital silence (-120 dBFS) or
`lost`. Bytes on the session link are not subject to Android's capture rules, so voice
input needs no Android permission. Recognition (whisper.cpp) and the assistant around it
are described below.

- **Opening the channel.** With Voice input on in a session that shows the dashboard, the app writes
  `mic=true` into the native config (`ProjectionConfig::mic`). After the sensor channel is
  requested, the session opens the advertised `av_input` channel (Ford SYNC 4.0: channel 3,
  PCM 16000/16/1, from the discovery fixture), sends an AV setup declaring PCM and emits
  `MicReady` (channel, rate, bit depth, channels) at once, without waiting for an answer,
  since on the truck (report a1c004e8) no setup answer ever reached the old
  10 s wait, which also held the picture back. An answer is recorded when it comes
  (`car_mic_setup_status`), and anything else the car sends on the channel is kept as
  `car_mic_unhandled_last` (id and 16 body bytes). A refused open, a refused setup or a
  close is recorded and costs only the microphone (`MicGone` if it was ready); the
  session carries on. Discovery's channel line reads e.g.
  `discovery_channel_003=av_input codec=1 config=16000/16/1`.
- **Listening on the wire** (`core/aap-session/src/mic.rs`, `MicLink`). Start:
  `VOICE_SESSION_REQUEST` (0x0011) `{1: START}` on the control channel, then
  `AV_INPUT_OPEN_REQUEST` (0x8005) `{open: true, max_unacked: 1}` on the mic channel. The
  car answers 0x8006; both its fields are recorded, and field 2 is used as the ack
  session id (aasdk calls them session and value). Media arrives
  as 0x0000 (8-byte timestamp, then PCM) or 0x0001, and each unit is acknowledged with
  `AV_MEDIA_ACK` (0x8004) `{session_id, ack_count: 1}`. Stop: the open request with
  `{open: false}`, then `VOICE_SESSION_REQUEST` `{2: END}`. The app drives this through
  `nativeMicOpen` and reads PCM with `nativeMicRead`.
- **Never the phone's microphone.** With no car connected, a car that offers no
  microphone, or one that refused it, capture fails with `no_car_mic`. Nothing within 3 s
  of asking fails with `no_audio`; audio that stalls for 1 s, or a session that ends,
  fails with `lost`, and nothing heard is kept.
- **Focus.** Transient exclusive focus (`USAGE_ASSISTANT`) pauses the phone's media while
  listening, so music does not play into the car's microphone; it is abandoned afterwards.
  The microphone test (Settings → Voice input) takes it itself; the assistant's capture
  takes none of its own, since its listen already holds one from before the start tone to
  after the stop tone ("Listening tones"). Each request has its own listener, so Android
  keeps the two apart and giving one back never gives back the other. A refused grant is
  noted (`voice mic: focus refused`) and listening goes on; one lost while the test
  records is noted (`voice mic: focus lost`).
- **Format.** 16 kHz mono 16-bit signed PCM in memory (`VoiceClip`), at most 30 s, the
  speech engine's own cap. The car's 16-bit PCM at any multiple of 16 kHz, mono or
  stereo, is converted to that; Ford sends 16 kHz mono.
- **End of speech.** `UtteranceDetector` works on 20 ms frame levels in dBFS: the noise
  floor is the quietest of the first 100 ms, then follows the cabin (fast down, slowly up,
  at most 1 dB/s while loud). Speech is 3 frames in a row 10 dB over the floor and above
  -50 dBFS; 900 ms of quiet after speech ends the utterance, and no speech in 6 s ends
  with `no_speech`. A caller can end it early (`finished`) or cancel it (`cancelled`).
  These numbers are a first guess, to be tuned in the car.
- **Busy and calls.** One capture at a time (`busy`, `MicSlot`). The assistant reserves
  the microphone before its listen's focus and start tone and keeps it until its stop
  tone has played, so a microphone test started meanwhile says "Already listening.", and
  a listen while the test records fails as busy without taking focus or playing a tone.
  None during a ringing or connected call (`in_call`): the car's microphone belongs
  to it.
- **Report.** `[voice_mic]` holds whether Voice input is on (`voice_input_enabled`), the
  capture count, each outcome's count, the last and slowest press-to-first-audio time in
  ms (`mic_open_ms_last`, `mic_open_ms_max`), the total time heard and the lab clips
  played. The native report adds the channel's side: `car_mic_requested`, `_channel`,
  `_format`, `_open`, `_refused`, `_setup_status`, `_setup_ms`, and per session
  `car_mic_opens`, `_closes`, `_open_responses`, `_response_field1`, `_response_field2`,
  `_units`, `_bytes`, `_acks`, `_first_unit_ms`, `_unhandled`, `_dropped_bytes`. The event
  log has one line per capture with the same kind of numbers and its peak and background
  levels, and notes `car microphone ready` and `car microphone gone`. No audio or words.
- **Foreground.** No microphone foreground-service type is needed or asked for:
  `ProjectionService` runs as `connectedDevice|location`, and the audio is session data.
- **Settings → Voice input.** Off by default; turning it on asks for no permission.
  Beside the model rows and the assistant's part switches (below), **Test car
  microphone** runs one capture, then shows how long it heard, how much was speech, how
  fast the microphone started, and the levels. It works only while a session with a
  microphone is running. The audio is dropped once those numbers are taken.

Host-tested: the wire exchange by the `core/aap-session` tests
`the_head_unit_microphone_opens_listens_and_closes_on_the_wire` and
`the_head_unit_microphone_is_opt_in_and_a_refusal_costs_only_the_microphone`, and by
`mic.rs`'s unit tests; the app side by `MicCaptureTest` (tools/jni-host-test): format
conversion, levels, end of speech, no speech, road noise, the failures and the report's
contents. Not yet tried on a real car: whether SYNC answers the open request, what
its 0x8006 fields mean, and which one it expects acknowledged are still to be confirmed by
a run's `car_mic_*` lines.

## Speech recognition

Voice input's speech-to-text (spec §2.1 as amended 11 November 2026): whisper.cpp, on the
phone, with a model file the operator supplies. No other recognizer is used, not even as
an option: not Android's `SpeechRecognizer`, not Google's.

| Piece | Code |
| --- | --- |
| The engine interface the microphone side feeds, and its results | `Recognizer.kt` (`Recognizer`, `Transcript`, `SpeechText`, `SpeechStats`) |
| whisper.cpp behind it | `WhisperEngine` in `Recognizer.kt`, `WhisperNative.kt`, `app/src/main/cpp/whisper_jni.cpp` |
| The model file, loading, Check model, the report line | `SpeechModel.kt` |
| Settings → Voice input's model rows, inside `VoiceInputCard` | `SpeechModelViews.kt` (`SpeechModelRows`) |
| The native build | `tools/whisper-build.sh`, run by `tools/android-build.sh` |

### What goes in, what comes out

The microphone side hands over **one whole utterance** at a time: 16 kHz, mono, 16-bit
signed PCM in a `ShortArray`, held in memory. `Recognizer.transcribe(samples, count,
prompt)` blocks (call it off the main thread) and returns:

- `Text`: the words, cleaned of Whisper's sound tags (`[BLANK_AUDIO]`, `(music)`,
  `*coughs*`, ♪) and stray spaces, with the utterance's length and how long recognising it
  took;
- `Silence`: it heard no words. Audio whose peak stays under −50 dBFS (the capture's
  speech floor) is `Silence` at once, without running whisper, which otherwise invents a
  word for silence (tiny.en wrote three characters, likely "you", for 5 s of zeros);
- `Cancelled`: `cancel()` stopped it (whisper.cpp's abort callback);
- `Failed`: under 0.3 s (`too_short`), over 30 s (`too_long`, refused rather than cut),
  used after `close()` (`closed`), or whisper.cpp failed (`engine`).

`prompt` primes Whisper with words to expect (contact names, the "Ready to send?"
answers), cut to 800 characters, and is not kept. The language is English. Recognition is
greedy, without timestamps or carried context, so one utterance never colours the next.
Whisper's own 30 s window is why audio over 30 s is refused.

Audio is converted to floats in native code and both buffers are zeroed after use; the
caller should clear its array once `transcribe` returns. whisper.cpp's and ggml's logging
is switched off before any model is read, so neither a file name nor a transcript reaches
logcat. `Transcript.Text.toString()` shows the length, not the words.

### The model file

**Settings → Voice input → Choose speech model** takes a read grant on one document
through the Storage Access Framework, and the model is read in place through that
document's file descriptor: never copied, never downloaded, never bundled. The card says
"a whisper.cpp model file (ggml format, usually ending in .bin)" and nothing about where to
get one. The grant is told apart from the OsmAnd maps folder by being on a document
rather than a folder (`ObfRules.isSpeechModelGrant`), so choosing one never drops the
other.

`SpeechModel.engine` loads it on first use and keeps it loaded (about 150 MB of memory
for base.en) until `release`, a new file or Remove. Before reading, the loader refuses a
file that is not a whole, usable model, so a wrong pick is a message, not a crash:

- the header must be Whisper's: the "ggml" magic, the English or multilingual vocabulary,
  1500 audio and 448 text positions, 80 or 128 mels, sane widths, heads and layers;
- **all-F32 models are refused**: ggml 0.9.5's convolution asserts F16 kernels and would
  abort the app. F16 and quantized models load;
- the file must end exactly where whisper.cpp's tensor loop looks for the next tensor. A
  file cut short is otherwise read past its end, and one with no weights at all would load
  as whisper.cpp's empty test model.

**Check model** loads it and recognises 5 s of quiet noise (about −30 dBFS; silence would
never reach whisper, and whisper takes as long whatever it hears), then shows the size
(whisper.cpp's own name: tiny, base, small, medium, large), whether it is English-only,
the load time and the 5 s time. A model loaded only for the check is let go afterwards.

### Processor

The arm64 build targets Armv8.2-A with half-precision arithmetic and dot product
(`asimdhp`, `asimddp`): every core since Cortex-A55 and A75. An older core (Cortex-A53,
A73) would stop on an illegal instruction, so `SpeechModel` reads `/proc/cpuinfo` before
loading the library and says the phone's processor is too old instead. This was checked
by running the arm64 build under QEMU: it recognises on an Armv8.2 CPU model and faults on
a Cortex-A53 one.

### Build

`tools/whisper-build.sh` compiles whisper.cpp and ggml's CPU backend with the NDK's
clang (`aarch64-linux-android33`), and the same sources for x86_64 Linux for the host
test, into one `libwhisper_jni.so` with libc++ linked in statically. It needs only libc,
libm and libdl, exports only `WhisperNative`'s JNI functions, uses 16 KiB pages, and is
byte-identical from build to build (`-ffile-prefix-map`, fixed object order, no dates).
`tools/verify-apk.sh` checks its needed libraries, exports, alignment and version.

The source is **whisper.cpp 1.8.3 (ggml 0.9.5) as published inside the `whisper-rs-sys`
0.15.0 crate** on crates.io, used unmodified; only its `whisper.cpp/` directory is
compiled, and the crate's Rust bindings are not. A crates.io archive is immutable and its
SHA-256 is recorded in the crates.io index, which a GitHub tag archive does not promise.
`tools/fetch-deps.sh` fetches it with that checksum. Moving to a newer whisper.cpp means a
newer crate (or another immutable archive), a new checksum in both scripts, and a run of
the host test.

### Report

The session report's `[speech_input]` section: whether a model file is chosen, the model
size loaded (`base.en`, `small`), loads and the last load time, why it could not load,
and counts of heard, heard-nothing, cancelled and failed (by reason), with total audio,
total and slowest recognition times. Never a word, a name or a sample.

### Testing and verified state

- **Host test** (`RecognizerTest`, `tools/jni-host-test.sh`, `-Xcheck:jni`): the release
  Kotlin classes over the x86_64 library. No real model is in the repository, so the test
  writes one: whisper.cpp's real file format and tensor set at tiny widths, with weights
  that make the decoder say one word whatever it hears and then stop. That runs the whole
  path (the descriptor loader, mel, encoder, decoder, prompt, text, cancel, free and
  reload) and checks every refusal above, and that silence never reaches the model.
  `WHISPER_MODEL=<a model file>` adds a real model's load time, that 5 s of zeros is
  `Silence`, and its time for 5 s of quiet noise.
- **Emulated arm64**: the same sources and flags, built for aarch64 Linux and run under
  QEMU on the test model.
- **Real synthesized speech**: see "Testing and verified state" under the voice assistant
  below. **Not yet**: a real model on the phone, a real voice, and timings.

## The voice assistant

A press while the dashboard is on the car's screen starts one spoken conversation (spec §2.1 as amended
30 November 2026): navigate somewhere, text or call a contact, reply to a message, or
control music. It is rule-based and English only. It hears through `CarMic`,
recognises with the speech model above, speaks through `Speaker`, and shows the
conversation on the car's screen ([dashboard.md](dashboard.md), "Voice assistant").

| Piece | Code |
| --- | --- |
| The glue: presses, listening, transcribing, searching, acting, the report section | `VoiceAssistant.kt` (`VoiceAssistant`, `VoiceSms`, `VoiceCalls`) |
| The conversation: steps, what is said and shown, the counts (pure) | `VoiceDialog.kt` (`VoiceDialog`, `VoiceSay`, `VoiceTally`) |
| Reading an utterance as a command or an answer, and the recognizer's prompt (pure) | `VoiceCommands.kt` (`VoiceCommands`, `VoiceAnswers`, `VoiceListenPrompt`) |
| Contacts: matching a spoken name and choosing a number, then the loader | `VoiceContacts.kt` (`ContactMatch`, `VoiceContacts`) |
| Settings → Voice input: the switch, the parts, the microphone test | `VoiceInputViews.kt` (`VoiceInputPrefs`, `VoiceInputCard`) |
| Places for a destination, with a named town and road; how one is said (pure) | `VoicePlaces.kt` (`VoicePlaces`, `PlaceWording`), over the phone's own `AddressSearch` |
| A notification's own reply action | `MediaAccessService.replyOf`, `NotificationFeed.offerReply` |
| "Play <name>" | `MediaControl.playFromSearch` |

### Starting it

Any of these calls `VoiceAssistant.press` while Voice input is on:

- the **mic bubble** on the map (shown only while Voice input is on);
- the steering wheel's **search or voice-assist key** (`KEYCODE_SEARCH` 84,
  `KEYCODE_VOICE_ASSIST`): a press on the down edge, and neither edge goes on to the
  dashboard;
- the car's **voice button** sent as `VOICE_SESSION_REQUEST` (start, or a type not
  known). It is never answered on the wire; a stop is only noted.

The key and the voice button are taken only while the car shows HeadLink (the
last video focus event); when it takes its screen back, a conversation in progress ends
silently (`cancelled`), since its panel and Cancel are no longer shown.

With no conversation open, a press starts one. The speech model is loaded first (the
panel says "Getting ready…"), so a file that is not a usable model is said at once
(`model_failed`) rather than after the driver has spoken. While listening a press ends
the utterance early; while a question is being said it skips to listening, but never a
read-back or "Calling <name>", which must be heard. A press does nothing when Voice input
is off. With no speech model chosen, the assistant says so and ends (`model_missing`).
`VoiceAssistant.start` runs with each session and loads a chosen model in the
background, so the first press seldom waits for it; `stop` ends any conversation
(`session_end`) and lets the model go.

### The parts

Settings → Voice input has one switch per part, all off by default. Each is usable only
when it is on and what it needs is there; the card says what is missing under a part
that is on.

| Part | Setting | Needs |
| --- | --- | --- |
| Say a destination | `destinations` | The OsmAnd maps folder |
| Text a contact by voice | `text_contacts` | Contacts and SMS |
| Call a contact by voice | `call_contacts` | Contacts and Phone |
| Reply to messages by voice | `reply_messages` | Notification access and Notifications on the dashboard |
| Media by voice | `media` | Nothing; "Play <name>" needs Notification access to reach the player |

A command for a part that is off, or missing what it needs, is answered with one sentence
saying which switch or permission, and ends (`part_off`, `part_no_permission`). The part is
checked again just before its action, so one switched off on the phone mid-conversation
does nothing (`part_off`); turning Voice input itself off ends a conversation at once.

### The conversation

`VoiceDialog` decides every turn; `VoiceAssistant` does what the turn says: speak it,
show the panel, then listen, search, act or end. The first turn says nothing: the panel
opens with "What can I do?", the start tone plays, and the assistant listens for a command.

- **Commands** (`VoiceCommands.parse`). Leading fillers ("hey", "okay", "can you") and a
  trailing "please" are stripped, then the words are read in this order: cancel or a media
  word as the whole utterance (play, pause, next, previous), "play <name>", navigate
  ("navigate to", "take me to"), text, call, reply. Anything else is unknown.
- **Navigate.** The words split into what, an optional road ("on 79") and an optional
  town ("in Rockdale"). A favourite of that exact name is offered first. Otherwise
  the phone's own search looks ([navigation.md](navigation.md#osmand-maps-search-and-places)),
  so misheard names, places far off and closest house numbers are found here too. A named
  town (`town`, the exact city or village, the best kind and then the nearest) limits streets
  to it and becomes the centre places are looked for from, wherever the car is. A named
  road re-ranks what was found: results within
  1.5 km of a point of that road (`roadPoints`, streets of that name in cities within
  15 km; all-digit words compare whole, so "79" never matches "179") come first, nearest
  first. One result is asked as "<place>, <distance>. Go there?"; two or three are read
  out with their distances; four or five are said as "numbered on the map" and shown as
  numbered pins. A pick routes at once, the pick being the confirmation.
  **Not a direct match** is always said first: "I couldn't find <what>. The closest is
  <place>, <distance>. Go there?", or "The closest is the estimated position of <place>" for a
  number worked out from those around it. Among several, the ones that aren't exact are said
  to be, and marked on the panel's rows. A spoken pick of one is asked about once more,
  since the ear may have missed it; a tap on its row routes at once. When there are direct
  matches, only those are offered. "I couldn't find" is said on its own only when nothing is
  even close. Routes start
  through `Navigation.set` with the voice source (`routing_origin=voice`).
- **Text.** The contact's name, then perhaps the message. Several matches are asked
  between (at most three); several numbers use the primary, else the only mobile. With
  no message yet it asks for one (dictation, the recognizer not steered). Then "I heard:
  <message>. Ready to send to <name>?": yes sends, "change it" asks again, cancel ends.
  The read-back must be heard to the end: until then the panel has no Send and a press
  cannot skip it, and one cut off or never said (no engine, no Bluetooth, a call) sends
  nothing (`not_read_back`). One trailing `.`, `!` or `,` is trimmed before it is read back
  or sent. The SMS goes through `SmsManager` and counts as sent only when the radio
  confirms every part (`VoiceSms`, 20 s; `sms_sent`, `sms_failed`, `sms_unconfirmed`).
- **Call.** The same matching. A trailing number kind ("on mobile") picks the number;
  with several numbers and none primary or asked for, it asks which, since a wrong call
  can't be taken back. It says "Calling <name>, <kind>." and places the call through
  Telecom (`VoiceCalls`) with no yes asked, only once that sentence has been heard to the
  end: not heard, no call (`call_not_announced`). Cancel on the panel while it speaks stops it.
- **Reply.** To the newest repliable notification, or "reply to <sender>". The message is
  confirmed like a text, then sent through that notification's own reply action. The
  action is kept only while the part is usable and the feed is active, in memory, until
  its row goes; never the notification's words. Each offer of an action has a revision,
  and the reply goes only through the one the driver confirmed: if the notification was
  updated or left the tile meanwhile, nothing is sent (`reply_failed`). One dismissed on the
  dashboard has left the tile, so it is not found.
- **Reply from a notification's card** (`VoiceDialog.startReply`). The conversation opens at
  "What's your reply to <sender>?" with no "What can I do?", for that notification alone and
  through the offer of its action that the card held when Reply was pressed. From there it is
  the conversation above, and it counts as a `reply` command. It speaks as the assistant
  does, so it cuts off the read.
- **Media.** Play, pause, next and previous go to `MediaControl.transport`; "play <name>"
  asks the active player to search for it.
- **Retries.** An answer not understood, or silence, is asked again once with a retry
  line ("Sorry, which one? Say first or second."); a second one gives up (`gave_up`).
- **Prompts.** Each listen primes the recognizer with the words it expects: the contact
  names then the commands, or the names or places being chosen between then the answers.
  Names go first: with tiny.en, a prompt that ended in names made whisper drop the first
  words heard ("Text John, I'm on my way" came back as "I'm on my way"). Dictation is not
  primed. Answers allow for what whisper tends to write: "Cancelled." is a cancel, and a
  reply that starts with yes followed only by words like "send it", "go ahead" or what
  whisper makes of them ("Yes, and this.") is a yes; "Yes, hold off" is not understood and
  is asked again, since a yes sends a message.
- **Taps.** A row or pin on the panel picks it; Send or Go confirms; Done ends listening;
  Cancel ends the conversation silently (`cancelled`).
- **The end.** The last sentence stays on the panel for 2 s, then it closes. A press in
  those 2 s starts a new request at once (the lab's first run lost one there).

Contacts are read on the phone for one request, held in memory only, and never saved,
logged or reported.

### Speaking and listening around other speech

The assistant's sentences are their own speech kind, `ASSISTANT`, through `Speaker.assistant`
and the same `SpeechRules` queue as everything else:

- skipped during a call (`in_call`) and by the gate (no engine, no Bluetooth, and so on);
- **not** gated by the trip panel's voice toggle, since the driver has just pressed the
  voice button;
- it cuts off a notification being read (`interrupted_by_assistant`), and a notification
  tapped while it speaks is dropped (`assistant_playing`);
- a turn prompt is never cut off: `Speaker.assistant` waits for one being said, then
  speaks. A turn prompt due while the assistant speaks cuts it off as it would anything;
- listening also waits, up to 10 s, for a turn prompt to finish (`Speaker.speakingGuidance`),
  so the microphone does not hear the car's own voice: before the start tone, and again
  after it, since a prompt may begin while it plays (`MicOpening`). The 10 s run from the
  first wait, not afresh after the tone.

The report's speech section carries `assistant_requests`, `assistant_started` and the
outcomes on a line of their own.

### Listening tones

Every listen is bracketed by two short tones, so the driver knows when to speak and when
the assistant has stopped hearing without looking at the screen (`ListenTones.kt`):

- **Start**: two rising notes (660 Hz, then 990 Hz) just before the microphone opens.
  **Stop**: the same notes falling, as soon as it closes, whether the utterance ended,
  a press or Done ended it, nothing was heard, or the microphone failed. A cancel (Cancel
  on the panel, focus lost, Voice input turned off, the session ending) is silent.
- **Ordering.** The microphone opens only after the start tone has played out and a
  further 250 ms (`ListenToneRules.ECHO_MS`) for Bluetooth's delay, so the car's
  microphone does not hear the tone as speech. Played out is the track's own report that
  its last frame was played (its playback marker), not a time since it was started, so a
  slow start delays the microphone rather than cutting the tone short; a tone that never
  reports it is taken as played 1 s after its length (`ListenToneRules.PLAYED_LIMIT_MS`).
  What was heard goes on (to the recognizer or the next sentence) once the stop tone has
  played, so the assistant's voice never talks over it; the panel says "One moment…" as
  the microphone closes, not after the tone.
- **Stopped before the microphone opens.** A press or Done during the start tone, or
  while the microphone waits on a turn prompt after it, means it never opens: the stop
  tone plays and the turn goes on as though nothing was heard (`voice: stopped before the
  microphone opened` in the event log).
- **Sound.** 90 ms notes, 30 ms apart, faded in and out over 8 ms, at 0.3 of full scale,
  after `SpeechQueue.LEAD_IN_MS` (300 ms) of silence so a Bluetooth link waking from idle
  does not clip them. Played as `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, the stream turn
  prompts use, so they follow the same volume.
- **The truck-only rule.** Only to an A2DP output: the track is held to it
  (`setPreferredDevice`, which failing fails the tone) and kept silent until the platform
  reports it actually routed there, since a preferred device is only a preference. A tone
  routed anywhere else, Bluetooth going mid-tone included, is stopped at once (`voice tone
  off bluetooth`). With no A2DP output, during a call, over a turn prompt, or without the
  listen's focus (refused, or lost and not yet regained) a tone is skipped (`voice tone
  start skipped`, `voice tone stop skipped`) and listening goes on. The lab's
  `lab_speech_bluetooth` passes the gate as it does for
  speech, and plays without waiting for a route.
- **Focus.** `ListenTones` takes transient exclusive focus before the start tone and gives
  it back after the stop tone, and is its only holder for the listen: the capture between
  takes none, since a second grant would take it from the listen and hand it back only as
  the stop tone was due. So music neither masks the start tone, plays into the
  microphone, nor returns before the stop tone. The request has its own listener
  (`ListenFocus`): lost to a turn prompt, a call or another app, for good or for a while,
  a tone playing ends at once (`voice focus lost`) and the next is skipped until focus is
  regained, as it is when a turn prompt is done. Refused (`voice focus refused`), both
  tones are skipped and listening goes on without focus.
- **Speech warm-up.** As each listen begins, `Speaker.warmUp` has the engine render
  "Okay." to an unlinked temporary file that is closed unplayed, so an engine that has
  unloaded its voice or dropped its server connection is ready when the answer is said.
  Nothing reaches the speakers, so the microphone cannot hear it. It is skipped while
  anything is being said or rendered (the engine is warm then), before the engine is
  ready, and with no A2DP output; `speech engine warm-up` in the event log marks one.

The figures are a first guess, not yet tuned on the truck: whether 250 ms covers SYNC's
Bluetooth delay and echo, and whether the tones are loud enough over road noise.

### Report and privacy

`[voice_assistant]` in the session report holds `voice_parts` (each part on, off or
no_permission), `voice_conversations`, `voice_listens`, `voice_retries`, the last and
slowest place search in ms, `voice_commands` (counts by kind: navigate, text, call, reply,
media, play_search, cancel, unknown) and `voice_outcomes` (counts by kind: routed,
sms_sent, called, replied, cancelled, gave_up, mic_failed, no_contact, no_match and the
rest). The event log says `voice: command <kind>`, `voice: step <step>` and
`voice: outcome <kind>`.

No words, names, numbers or places go into the report or the event log: not the
transcript, the message, the contact, the phone number, the notification's sender or the
place searched for or picked. Every `toString` of the dialog's types names kinds and
counts only. The words are drawn on the car's screen and nowhere else. Audio is zeroed
once transcribed.

### Lab hooks (debug builds only)

The emulator has no car microphone and no model file grant. These hooks stand in
for them, each only when `applicationInfo.flags` has `FLAG_DEBUGGABLE`:

- **Lab speech model.** With no model chosen and `files/lab-speech-model.bin` present,
  `SpeechModel.file` returns that file's URI, opened like any grant.
- **Lab microphone clips.** When `files/lab-voice/` holds any `*.pcm` (16 kHz mono 16-bit
  little-endian), `CarMic.start` takes the first by name, deletes it, and plays it in
  place of the car's microphone: in real time, 20 ms frames, through the real
  `UtteranceDetector`, ending where the detector ends it. The note is
  `voice mic: lab clip` and `[voice_mic]` counts `mic_lab_clips`. With no clip queued,
  capture goes the real way (in the emulator, `mic_failed`: no audio from a car microphone).
- **Lab voice switches.** The lab intent's `lab_voice_parts` extra (a comma list from
  `destinations,text,call,reply,media`, or empty) turns Voice input on and sets exactly
  those parts. The note is `lab voice parts: <list> (debug build)`.
- **whisper for the emulator.** `tools/whisper-build.sh x86_64-linux-android` builds
  `libwhisper_jni.so` for x86_64 Android (`-march=x86-64-v2`: the emulator's CPU model hides
  AVX2, FMA and F16C from its guest even when the host has them); the processor check there
  needs `ssse3 sse4_1 sse4_2 popcnt` on every `flags` line, as arm64 needs `asimdhp asimddp`.

### Testing and verified state

- **Host tests.** `VoiceCommandsTest` (commands, answers, contact matching, prompts),
  `VoiceDialogTest` (every step, retry, give-up and outcome, and that no `toString` holds
  words) and `DashboardVoiceTest` (the mic bubble, panel and pins).
- **Real speech, host (`VoiceAudioTest`).** eSpeak NG clips of the phrases in
  `tools/voice-clips/phrases.tsv` go through the real `UtteranceDetector`, the real
  whisper model and the dialog. Make the clips once, then pass the model and clips to the
  build:

  ```sh
  ./tools/voice-clips.sh    # writes ~/.cache/openauto-android/voice-clips
  WHISPER_MODEL=~/.cache/openauto-android/whisper/ggml-tiny.en.bin \
  VOICE_CLIPS=~/.cache/openauto-android/voice-clips ./tools/android-build.sh
  ```

  Without either variable the test is skipped with a summary line. Every row must be
  understood except those `phrases.tsv` marks as known misses, which are run, printed and
  named in the summary. With tiny.en (1 December 2026) those are "Navigate to the Walmart
  on 79 in Rockdale" (eSpeak's "79" heard as "17") and "Call mom on mobile" (written "Call
  my mobile"). The run also showed whisper hearing "Text John" as "Next, John", which the
  dialog reads as a text when a contact's name follows. Whisper takes about 5 s per
  utterance on the host whatever its length, since it always reads a 30 s window. The
  same clips mixed with synthetic brown noise are printed but not asserted.
- **Real speech, emulator** (`LAB_REGION=austin ./tools/emulator-lab.sh assistant`). The
  same clips are queued in `files/lab-voice/` and spoken to the app through the hooks
  above, with the tiny.en model and lab contacts: a voice route to the Walmart in
  Rockdale, a pick from five numbered pins in Round Rock, an unknown request retried then
  cancelled, a text confirmed by the emulator's modem, a call to Mom at home, and a press with no clip
  (`mic_failed`). It checks the outcome counts and that no name, number, message, place or
  transcript reaches the report or event log. Details: [verification.md](verification.md).
- **Not yet**: a real voice, a real phone, the car's microphone, and the car's voice
  button on the truck.
