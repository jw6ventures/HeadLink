# Verification

[← Back to the README](../README.md)

How HeadLink is tested, what each kind of test can and cannot prove, and where every
feature stands today. The commands live in [development.md](development.md); this page
says what their results mean.

Everything has been tested against one car and one phone: a 2024 Ford F-150 with SYNC 4.0
("the truck") and a Pixel 9 on GrapheneOS. James drives with the app daily, so the basic
paths (projection, map, media, wired and wireless start) get used on every drive. The
status table below records only what was checked and written down, not what has simply
not gone wrong yet.

## What counts as evidence

From strongest to weakest:

1. **Truck**: a saved session report from the truck, or James watching the car's own
   screen or cluster. Only this can pass a gate.
2. **Pixel**: the real phone, with its own codecs, GPU, ART and Android services, but no
   head unit.
3. **Lab**: the app or the Rust engine against the lab receiver, in the emulator or over
   adb to the Pixel.
4. **Host**: Rust tests and JVM tests on the desktop.

Three rules came from mistakes:

- **A schema field name is not evidence.** The vendored protobuf schemas are reverse
  engineered. Their structure has always been right, but their names have been wrong at
  least four times (`AudioFocusResponse` field 2 is `unsolicited`, not `granted`; the
  satellite counts look swapped; two files at the same pin disagree on `width`/`height`).
  Record a value and only act on it once a head unit's behaviour settles it (spec.md §8.1).
- **A simulator written from the same reading as the source cannot check that reading.**
  `hu-sim` and the source agreed on every early mistake. The Prodigy receiver is the
  independent reader, and the truck is the only authority.
- **A lab pass about an absence is only as good as the time it watched.** "The source sent
  nothing" is now timed from the first script tick, not from receiver start, which in the
  emulator is minutes before Android boots.

## Test layers

### Rust tests and `tools/check.sh`

`check.sh` builds the pinned host OpenSSL, then runs `cargo fmt --check`,
`clippy -D warnings`, `cargo test` and a release build with networking off, and checks the
generated protobuf code is current (`tools/proto-gen.sh --check`).

The tests cover framing and fragmentation (`core/aap-wire`), TLS against independently
generated identities (`core/aap-tls`), required-field validation (`core/aap-proto`), the
session from version request through projection and shutdown against `hu-sim`
(`core/aap-session/tests/`), and the JNI start/stop/report contract (`core/aap-jni`).
Failure paths the lab cannot reach live here, for example
`a_panic_while_driving_still_stops_the_io_threads`.

**Proves:** the engine's logic, deterministically. **Cannot prove:** that a head unit reads
any message the way the code does.

### `tools/hu-sim`

A test-only head-unit peer (`tools/hu-sim/src/lib.rs`): its own TLS client on plain
OpenSSL, discovery, ping, shutdown, and every projection service the source uses, with
switchable misbehaviour. It shares only framing and generated message types with the source.
It is also the only peer that sends a mid-stream `UPDATE_UI_CONFIG`
(`ui_config_after_media`); the Prodigy lab receiver never does. Treat anything checked only
against `hu-sim` as unproven on a real head unit.

### JVM host tests (`tools/jni-host-test/`)

`tools/jni-host-test.sh` compiles every `*Test.java` against the app's **release** Kotlin
classes, the vendored OsmAnd-java classes and VTM, and runs them on HotSpot. `android-build.sh`
runs them after every build, and so does CI. They cover the app's pure logic: dashboard
layout and hit-testing at 1080p, 800x480 and Ford's 726x480 content area, settings and
their repair, routing, guidance, voice prompts, traffic, weather, OsmAnd reading and
search, favorites, recent destinations, and the wireless state machines. Many also check that no place, name,
key or digit reaches a report.

**The dashboard's words.** A host JVM has no Android resources, so `Wording.java` reads
`res/values/strings_dashboard.xml` and builds the table from it. Every test that draws or names
something passes `Wording.WORDS`, and no test keeps an English table of its own.
`DashboardWordsTest` fails when a key has no entry, when the file has an entry no key uses, and
when the dashboard behaves differently with every word changed.

**The dashboard's text.** `DashboardTextTest` runs the app's own drawing on stand-ins for
`android.graphics` (`tools/jni-host-test/graphics/`) that record what is written and measure it in
Roboto's widths. In every arrangement `PaneLayoutTest` covers, at 726x480, 800x480 and 1920x1080, on
both sides and at every *Minimum text size*, it fails on a text under the minimum, over another or
outside its tile, and on a box the setting moves. The texts that may be smaller are a list in the
test. `WeatherTextTest` draws the weather view the same way, and holds its temperature to the size
it had before the setting. `DashboardTextTest` also reads the app's sources and fails on a text size set by hand
([dashboard.md](dashboard.md#minimum-text-size)). It cannot show how the text looks: that is for
renders.

`JniContractTest` runs under `-Xcheck:jni` against a host build of `libaap_jni`. Any
`WARNING in native method` or `FATAL ERROR` fails the build.

Some tests take real data when you point them at it, and skip that part otherwise (the
summary line says so): `OBF_DIR=<dir of OsmAnd .obf>`, the only real data since 0.12
(`ROUTING_SEGMENTS` and `MAP_FILE` went with BRouter and Mapsforge). The files are too big for the repository, so CI runs only
the data-free checks. `LabDrive.java` and `LabTraffic.java` are compiled but not run: they
generate lab drive fixtures and the traffic stand-in's scenarios (served as HERE and, converted, as TomTom).

**Cannot prove:** anything about ART, Android APIs (storage access, Telecom, telephony,
TextToSpeech, Bluetooth, HTTP), GL rendering, or timing on the phone.

### `tools/verify-apk.sh`

Run on the debug, unsigned release and debug-signed release APKs by every build. It does
not run the APK. It fails the build if any of these change:

- package name, minSdk 33, targetSdk 36, arm64-v8a only;
- **the exact permission list** (adding one has to be a visible act; spec.md §5.2);
- one launcher activity, `ConnectionActivity`; the wireless probe activity unexported;
- `allowBackup=false` with data-extraction rules; no cleartext; no network security config
  in a release build;
- exactly five services, each with its export flag, guard permission and foreground type
  pinned (`ProjectionService`, `WirelessLinkService`, `WirelessCompanionService`,
  `MediaAccessService`, and `CallCompanionService`, which is disabled in the manifest);
- `<queries>` limited to media browsers, TTS engines and Breezy's one provider authority;
- the accessory filter (`Android` / `Android Auto`);
- exactly `libaap_jni.so` and `libvtm-jni.so`, stored uncompressed, 16 KiB aligned;
  `libaap_jni.so` needs only libc/libdl/libm/liblog, exports only `JNI_OnLoad`, and carries
  OpenSSL 3.5.8;
- no `com/google/android/gms` or `gearhead` reference anywhere in the dex.

`android-build.sh` also checks that the debug-signed release APK is not debuggable.

### CI

`.github/workflows/ci.yml` runs `fetch-deps.sh`, `check.sh` and `android-build.sh --online`
from an empty cache; the signed release workflow is in [release.md](release.md). A cold cache fetches some parent POMs and BOMs that a warm local cache
never does. Those fail Gradle dependency verification only in CI, and
`--write-verification-metadata` does not add them. After changing dependencies, run the
Gradle step against a fresh `OPENAUTO_CACHE` and add any reported artifacts by hand, after
checking their hashes against Maven Central.

### Emulator smoke (`tools/emulator-smoke.sh`)

The debug APK, with an x86_64 `libaap_jni.so` added, in a headless AOSP API 36 emulator
with CheckJNI: launch, identity creation and TLS self-test, Connect and Stop without an
accessory, saved report, relaunch, no crash in logcat. It proves the native library loads on
ART and nothing more. Its UI checks look for `Stage: ARMED` on the screen it opens, and that
line now lives on the hidden Diagnostics tab. Since the phone app was rebuilt it has been
reported failing at "no button Connect". That is a stale check, not a regression.

### The lab receiver (`tools/lab-receiver.sh`)

A head unit built from the pinned OpenAuto Prodigy protocol library
(`tools/lab-receiver/receiver.cpp`) with freshly generated credentials. It decodes the
video with libavcodec and judges the **decoded picture**, so it shares no code with the
source. It can face `source-harness` over TCP, the app in the emulator, or the app on the
Pixel.

| Script | What it checks |
| --- | --- |
| `taps` | taps each demo-scene button; the picture changes to that button's colour |
| `focus` | drops and restores video focus, then a regain and loss back to back; the app must stop drawing while the head unit holds the screen |
| `stall` | withholds acknowledgements; the source must wait and recover |
| `transport` | media buttons; the now-playing channel and the picture both follow |
| `audio` | measures received PCM against the 440/880 Hz tone the source says it sent; `LAB_UNDERFLOW_AFTER=N` injects underflow reports |
| `navigation` | decodes the cluster messages and times them against the advertised floor |
| `none` | projection only |

`LAB_MARGINS=74x0 LAB_TOUCH=1920x882` gives Ford's geometry. `LAB_SENSORS=all` advertises
Ford's nine sensor types and fills seven of them.

**Where it is not a car:**

- **It grants navigation focus by reflex.** It answers a focus request by echoing the
  request's payload, so it grants anything, and a hand-back (`NAV_FOCUS_NATIVE`) comes back
  looking like a refusal. What it *records* (requests sent) is evidence; what it *answers*
  is not.
- **It never sends `InstrumentClusterStart`**, unless the lab adds one. Ford doesn't send
  it either, which is why the app's "send regardless" box is on by default.
  `LAB_NAVIGATION_CLUSTER=none` reproduces Ford; `LAB_NAVIGATION_FORCE=1` ticks the box.
  `LAB_NAVIGATION_LANES=1` has the source send lanes: `source-harness` one fixed maneuver, the
  app those of its route. The receiver prints each step's `lane_shapes`, `LaneShape` numbers from
  the left with the recommended ones starred. Without it, a step with lanes fails the run.
- It hardcodes the navigation channel as 9 (Ford uses 11, `hu-sim` 11), which usefully
  catches a source that hardcodes either.
- Its `upcomingRoad` field actually holds the instruction text, and road names land in
  `actionCues`. Same lesson as the schema names.
- It never sends `UPDATE_UI_CONFIG`, so a layout change mid-session is never exercised.
- Its taps land at button centres, so it cannot see a touch offset smaller than a button
  (Ford's 37 px origin error passed the lab).
- It has no stuck state. The congestion restart has no effect there.
- It has no wireless bootstrap: no Bluetooth, no Wi-Fi join.
- It is a fast, forgiving decoder. It says nothing about latency, smoothness, or whether a
  real head unit accepts the bitstream's profile and level.

### Emulator lab (`tools/emulator-lab.sh`)

The debug APK in the emulator, projecting through `adb reverse` to the lab receiver in the
same Podman pod. The pod has no network, so the APK runs with its real permission set. This
is where the dashboard, map and navigation are checked. It catches the failures that leave
no error: an empty map pane, lost chrome, a frozen map. Four such defects in the first map
build were invisible to every check that does not rasterise a frame. Runs take about six
minutes (emulator boot dominates) and about ten for drives; run them in the background.

Besides the receiver scripts above, the app-side scripts are `track` (map follows a moving
position), `guidance`, `daynight`, `controls`, `endroute`, `calls`, `speech`, `card`, `voice`,
`traffic`, `weather`, `congestion`, `assistant` and `settings` (each display setting changed on
the phone's Settings tab while a parked vehicle's route is projected). The `LAB_*` switches set up the conditions:

| Switch | Effect |
| --- | --- |
| `LAB_OBF="<file.obf>[:<file.obf>…]"` | the OsmAnd maps to install, colon-separated; mounted read-only and moved into the debug app's `files/lab-obf/`, which a debug build reads beside the maps folder (a folder grant cannot be scripted). Unset, the region's own file goes in for every run that needs a map, a route or places (Massachusetts, or `Us_texas_austin_northamerica.obf` with `LAB_REGION=austin`); `none` runs map-less. With two or more the report must say `data=obf:N` and no map failed |
| `LAB_ROUTE=1` or `LAB_ROUTE="lat,lon lat,lon"` | asks for a cross-town route through the debug intent once projecting (lab position to Boston Common, or downtown Austin to Guadalupe Street by the university); opt-in, but set for the `settings` script |
| `LAB_DESTINATION=1` | deliver destinations the real way: a `geo:` VIEW, then an OsmAnd text share; checks the route line appears in the decoded picture |
| `LAB_DRIVE`, `LAB_GUIDE_DEST`, `LAB_DRIVE_SPEED` | drive a recorded street route that misses a turn (default `tools/lab-receiver/drives/lexington.csv`; `austin.csv` with `LAB_REGION=austin`, both written by `LabDrive.java`, which refuses a destination whose last turn is inside twice the arrival radius) |
| `LAB_REROUTE=fail` | guidance only: after the first route, the debug-only `lab_routes_fail` intent extra makes every search fail with an ordinary routing error for the rest of that lab attempt (`Routing.labFailFor`), driving `lexington-return.csv` (`austin-return.csv` in Austin); the cluster must go REROUTING, then ACTIVE on the old route. Once the attempt is over a lab route must be computed again: the run's `LAB_ROUTE`, else the region's parked position to its guidance destination (the Battle Green; Guadalupe Street by the university with `LAB_REGION=austin`). 25 Nov 2026: Massachusetts `20261125T002312Z` and Austin `20261125T004742Z` passed. Austin's destination was the university, `30.2849,-97.7341`, until that day: its route's last turn is 29 m before its end, inside the follower's 30 m arrival radius, so the vehicle arrived before the destination step could be sent and the receiver failed "the last maneuver before arriving was not DESTINATION" (`20261125T002820Z`). Guadalupe Street's (`30.2875,-97.7417`) is about 650 m before; with it Austin guidance `20261125T004355Z`, voice `20261125T005141Z`, osmand `20261125T005530Z` and `LAB_ROUTE=1` under navigation `20261125T010858Z` passed too |
| `LAB_TRACK=1` | adds the synthetic drive to any script, without checks |
| `LAB_REGION=austin`, `LAB_POI`, `LAB_POI_AHEAD` | Texas data, OsmAnd places on the map, search ahead on a route |
| `osmand` script (`LAB_REGION=austin`) | OsmAnd routing with traffic held: a HERE stand-in jam on I-35, then downtown to Taylor (57 km) shared; passes when the route comes back traffic-priced with no coordinate in the report. After the projection ends it presses Home and shares Guadalupe Street again, so nothing holds the maps open; that route must come back too (0.10.0 failed "no OsmAnd maps open" there on the Pixel; the lab does not reproduce that race). `LAB_OSMAND_EXPECT=fail` for a build from before the 2026-11-13 fix |
| `assistant` script (`LAB_REGION=austin`, the lab player) | the voice assistant on real synthesized speech: eSpeak NG clips (`tools/voice-clips.sh`, run by the script when a clip is missing from `$OPENAUTO_CACHE/voice-clips/`) recognised by whisper.cpp with `ggml-tiny.en.bin` (`$OPENAUTO_CACHE/whisper/`, or `LAB_WHISPER_MODEL`), built for x86_64 Android (x86-64-v2: the emulator's CPU model hides AVX2 from its guest; `emulator-cpu-flags.txt`) in the lab container and injected beside `libaap_jni.so`. The debug-only hooks take the model from `files/lab-speech-model.bin`, play queued clips from `files/lab-voice/` through the real end-of-speech detector instead of the car's microphone, and set the parts from `lab_voice_parts`. Contacts John Smith and Mom are added, the three permissions granted with `pm grant`, and the modem is on. Six scenes, pressed by the receiver on `/out/assistant-go-<n>`: a `VOICE_SESSION_REQUEST` to the Walmart in Rockdale (`routed`, one pin, the map moved; `renders/assistant-rockdale.png`), the mic bubble to the second Walmart in Round Rock (`routed` from a pick list; `dashboard_voice_pins_max=5` in a `lab_report` snapshot), key 84 with "What's the weather like" then "Cancel" (one retry, `cancelled`), the mic bubble texting John (`sms_sent`), key 84 calling Mom at home ("Calling Mom, home.", `called`, and the call log's outgoing call to the home number; the emulator's modem ends such a call at once as a remote hang-up), and the mic bubble with no clip (`mic_failed`: the real capture path gets no audio from a car microphone). Scenes 1 and 5 avoid "on 79" and "on mobile", which tiny.en misses on these clips (the known misses in `phrases.tsv`). Each scene waits for the `voice: outcome` note; the report must hold the six outcomes, a retry, every clip played, an assistant utterance per speaking turn, and no name, number, message, place or transcript. Not evidence of the head unit's microphone channel, real voices or cabin noise |
| `card` script (the lab player; the `assistant` script's clips and speech model, no map) | a tapped notification's card: opened, its read stopped by a tap on it, drawn in both palettes, Back, a second row's card with no Reply, Dismiss, a silent update that must stay hidden and an alerting one that must bring the row back, the 30 s timeout, then Reply answered by two clips and sent through the lab player's inline reply action. Then two conversations of a group whose summary alerts for them, dismissed: hidden after an update with no summary, back after the summary alerts, whichever is posted first, without the sibling posted again silently. Last, *Notifications on the dashboard* turned off on the phone with a card open, which must empty the tile. `renders/card-*.png`; run it at 800x480, with `LAB_MARGINS=74x0`, and with `LAB_VIDEO_CONFIG=1920x1080`. 24 Dec 2026, all three passed: `20261224T203108Z`, `20261224T203113Z`, `20261224T203118Z` |
| `LAB_PANES=auto` | let the dashboard's panes move by themselves; by default their switches are seeded off, since the receiver aims at the arrangement that stays put |
| `LAB_FAVORITES`, `LAB_RECENT`, `LAB_REORDER=1` | seed the favorites tile and the newest recent destination; drag a row on the phone |
| `LAB_NIGHT`, `LAB_MARKER`, `LAB_DIAGNOSTICS` | day/night signal and seeded display settings |
| `LAB_NAVIGATION`, `LAB_NAVIGATION_CLUSTER`, `LAB_NAVIGATION_FORCE` | the cluster channel and Ford's no-announcement behaviour |
| `LAB_NAVIGATION_LANES=1` | turns on *Send lanes to the cluster*; the receiver prints the lanes of each step that has some, and fails on a step whose lanes have none recommended. Not yet run |
| `LAB_AUDIO=1` | adds the USB audio channel to any script |
| `LAB_TRAFFIC=offer\|closure\|off\|drive\|render` | live traffic against the HERE stand-in (`tools/here-standin/`, scenarios written by `LabTraffic.java`). Every run, pass or fail, keeps the whole logcat, `top.txt` and the adb server's transport trace (`adb.*.log`, copied by the one exit trap that also stops the sampler, the stand-in and the emulator). `offer` and `render` also check, apart from its saving, that the first offer came from the way round of a look before that look ended. 24 Nov 2026 with the second traffic review's fixes, all five passed: `offer` `20261124T222653Z` (first offer 19 s after the traffic arrived, 5 min against the host's 5; the a2 update stopped look 1 within 140 ms of being laid on the route, and look 2's way round was taken at 14 min against the host's 13 to 16), `closure` `20261124T221147Z` (one re-route round the closure 30–130 m ahead, not through it), `off` `20261124T221442Z`, `drive` `20261124T221828Z`, `render` `20261124T222503Z`. The render failure just before (`20261124T222243Z`) was the first form of the offer-order check, which wanted the look's end in the report although render saves it while look 1 still searches. The earlier `offer` failure (`20261124T194609Z`) was the emulator's adb link dropping (adbd "host-17: connection terminated: write failed" at the same millisecond as the app's IO_EOF), not the app |
| `LAB_TRAFFIC_SELECTION=here\|tomtom\|here_tomtom\|tomtom_here`, `LAB_TRAFFIC_TANDEM=combined\|failover` | which provider the `LAB_TRAFFIC` run uses (default `here`, `combined`). The stand-in serves TomTom tiles and incidents converted from the same scenarios, with its own key. Every run checks `traffic_selection`; `off` expects zero connections. The other runs check the stand-in's counts: `tomtom_tiles` and `tomtom_incidents` at least 1 when TomTom is held, else 0, and HERE `flow` at least 1 when HERE is, else 0. `offer` and `render` also check `traffic_providers_held`: `HERE+TomTom` for Combined; for Failover the first provider, because the stand-in always answers it. 25 Nov 2026, all five passed: `LAB_TRAFFIC=offer LAB_TRAFFIC_SELECTION=tomtom` `20261125T045011Z` (delay 646 s, host 646 s; 18 tiles and 2 incident requests; first offer 5 min, taken 14 min, host 13 to 16), `LAB_TRAFFIC=closure LAB_TRAFFIC_SELECTION=here_tomtom` `20261125T045309Z` (one closure re-route, held `HERE+TomTom`, 24 requests, none after off), `LAB_TRAFFIC=offer LAB_TRAFFIC_SELECTION=here_tomtom LAB_TRAFFIC_TANDEM=failover` `20261125T050550Z` (held `HERE`, no TomTom request), `LAB_TRAFFIC=off LAB_TRAFFIC_SELECTION=here_tomtom` `20261125T050841Z` (no connection) and the default `LAB_TRAFFIC=offer` `20261125T051228Z` (HERE unchanged, no TomTom request) |
| `LAB_ALTERNATIVES=off` | seeds Show alternatives off, so the way round alone decides the traffic offer; the offer run's checks are unchanged and the report must say the bubbles were off. 25 Nov 2026: `LAB_TRAFFIC=offer LAB_ALTERNATIVES=off` passed, `20261125T003201Z` (first offer 5 min from look 1's way round, kept; a2's 14 min taken from look 2's way round, host 13 to 16 min) |
| `LAB_WEATHER=show\|tap\|alert\|stale\|unsupported\|off\|notifier` | weather against the Breezy stand-in (`tools/breezy-standin/`; never install it on a real phone) |
| `LAB_SPEECH_ENGINE` | eSpeak NG if `$OPENAUTO_CACHE/tts/espeak-ng.apk` is there (never downloaded by the script), else the lab player's silent stand-in, or none; the `assistant` script takes the stand-in unless `espeak` is named, since it checks the lengths the stand-in was handed, and refuses none; nothing in the lab listens to the audio |
| `LAB_CALL_ROUTE` | `telecom` (a real emulator modem call) or `notification` |
| `LAB_CONGESTION_*`, `LAB_APK`, `LAB_NATIVE_TREE` | a head unit that falls behind; A/B against an older build |
| `LAB_WIRELESS_TCP=10.0.2.2:5288` | runs the session over the wireless transport's TCP path (no Bluetooth or Wi-Fi join) |
| `LAB_VIDEO_CONFIG`, `LAB_MARGINS` | screen size and Ford's content area |
| `LAB_SCREENS=1` | photographs each phone tab; the only lab view of the phone's own screen |

`tools/route-line-pixels.py` counts route-coloured pixels in the decoded frames, which is how
the destination run proves the line was drawn.

Lessons that keep paying:

- **Sometimes run without map data** (`LAB_OBF=none`; until 0.12, without `LAB_MAP`). A dashboard with no map data is what a new user sees,
  and it once crashed on the first night signal.
- **Auto-start in the emulator** (not part of `emulator-lab.sh`): link with
  `cmd companiondevice associate`, wake with `cmd companiondevice simulate-device-event <id> 2`,
  and launch the debug build with `--ez lab_wireless_observe true`. **Use an address with
  letters** (for example `02:AB:CD:EF:12:34`, entered lower case): an all-digit address hid
  a lower-case MAC bug that the truck found.
- **The emulator's CPU timings are not speed evidence.** It always runs the debuggable APK,
  which ART runs largely unoptimised.
- uiautomator sees only views on screen. Poll the saved report for app state instead.
- The emulator APK needs an x86_64 `libvtm-jni.so` injected (the lab script does it), or the
  phone's route preview crashes.
- The receiver's 1500 ms navigation-floor check can fail on emulator jitter behind 1080p
  video. Rerun before chasing it.
- The `taps` script presses demo-scene buttons, but the app now projects the dashboard by
  default, so its button checks fail on any build. That failure is not a regression.
- `tools/emulator-lab.sh`'s container block is one single-quoted string: no apostrophes in
  it, comments included.
- That string is one argument, which Linux limits to 128 KiB, and it is close to that. A
  script's own steps can go in a file the block sources, as `tools/emulator-lab-card.sh` and
  `tools/emulator-lab-settings.sh` are.

### Pixel lab (`tools/pixel-lab.sh`)

The same receiver against the **installed** debug APK on the Pixel, over `adb reverse`,
with Ford's geometry by default. It exercises real codecs, the GPU and real timing, and it
caught a transport duplicate-send bug the emulator never hit. Use it as the last check
before a drive.

- **Always pass `--user 0`.** The Pixel has several Android users. `am start` without it
  targets the foreground user, and `run-as` reads user 0, so lab intents go astray.
- The lab intent is refused unless the session is idle and the identity has loaded. Start
  the activity plainly, wait, then start it again with the extras; `am` must say the intent
  was "delivered to currently running top-most instance".
- An expired identity is refused with a note in the event log unless the intent has
  `--ez lab_allow_expired_identity true`. The saved setting is neither used nor changed.
  `source-harness` has `--allow-expired-identity` for the same purpose.
- Lab-socket attempts never pin a certificate, so they leave the truck's pin alone.
- Install with `adb install -r --user 0` and never uninstall: that drops the imported
  identity and pins.

### On the truck

Each connection attempt saves a report on the phone. Release builds ignore lab intents and
block `run-as`, so reports come off through Diagnostics → Export saved reports.
`android-build.sh` also writes `app-release-debugsigned.apk`: a non-debuggable build that
installs over the debug one and keeps the app's data. Time CPU-bound work only on it: a
94 km route took 23.9 s on the debug APK and 0.8 s on release.

## Feature status

"Truck" means checked and recorded there. "Lab" means the emulator lab unless it says
Pixel lab. Most features also have host tests for their logic.

| Feature | Verified | Note |
| --- | --- | --- |
| Wired USB session, TLS, discovery | Truck | Ford rejects a self-generated identity (auth status −3); an imported one works |
| Allow an expired certificate | Host | loading, import, gates, texts and reports; what needs a phone or a car is under Open items |
| First-use trust and pinning | Truck | pin survives lab runs |
| Start when plugged in | Truck | wired auto-launch seen on the October wireless builds |
| Video at 800x480 and 1080p | Truck | 1080p needed the correct `UPDATE_UI_CONFIG` reply |
| Touch input | Truck | Ford sends content-origin, frame-sized coordinates; a ~8 px vertical residual is accepted |
| Pinch zoom on the map | Truck | James, by eye |
| Vehicle sensors (position, speed, gear, night) | Truck | bearing scale 1e6 confirmed by eye on a drive; satellite fields look swapped, unconfirmed |
| Owned map following position | Truck | by operator observation on a drive, drawn from Mapsforge; the OsmAnd-drawn map is not yet recorded on the truck |
| Turn-by-turn on the instrument cluster | Truck | no image bytes needed; "send regardless" is required on Ford |
| Offline routing and re-routing | Truck | by operator observation with BRouter; release routing timed on the Pixel. OsmAnd routing, the only router since 0.12, is host- and lab-tested and not yet recorded on the truck |
| Media controls and now-playing on Ford's UI | Truck | wheel buttons work without any audio streaming |
| App-owned audio over USB | Truck | off by default |
| Phone audio over Bluetooth A2DP | Truck | survives USB projection in both connection orders, and wireless; "phone stays silent" is assumed, not measured |
| Wireless: Connect wirelessly on Home | Truck | 58 min and 15 min drives ended cleanly; needs the app excluded from any VPN |
| Wireless: auto-start when the truck connects | Truck | about 9 s from Bluetooth connect to picture; SYNC sometimes ignores or drops the bootstrap |
| Wireless keep-awake (screen off) | Truck | a screen-off drive held 45–53 fps; the keep-awake-off comparison is not done |
| Wireless bootstrap retry | Host | the emulator has no Bluetooth |
| Standby for the truck's Android Auto button | Host | whether SYNC sends the button over a held link is unknown |
| Congestion recovery and stream restart | Lab, truck (partly) | SYNC accepts a phone-sent restart, but the driver sees it as a blink; whether it cures a wired spiral is unknown |
| Map pane resize after a layout change | Rust (`hu-sim`) | the lab receiver never sends the change; check `resizes>=1` in a truck report |
| Toll roads drawn | Host | theme rule checked against VTM's own rule builder; matches `yes\|true` since 0.12 dropped Mapsforge's `tl_yes` |
| Several maps drawn as one | Lab | two OsmAnd files, `data=obf:2` with no map failing (20261124T191525Z); before 0.12, Mapsforge files |
| Coverage refusal for a destination outside the maps | Host | turn card, trip panel and Home text not yet seen in the lab; the card in place of the old route's turns off a held route only in `GuidanceTest`; a held trip asked for again when maps change in the same folder, or changed while its request ran, has no test (Android-bound) |
| `NOT_CONNECTED`, track-only ends and stops, Allow tracks, Go around towns | Host | `OsmAndRoutingTest` on the Austin, Waco and Dallas maps, and the synthetic file for a stop only a track reaches and a place with no road but a track near it; the track-only turn card and the Home texts (`start_track_only`, `stop_track_only`, `route_not_connected` too) not yet seen in the lab |
| Re-route guard (the road ahead on a re-route) | Host | `RoadAheadTest`, and 84 re-routes to Schertz along SH 130, I-35 and MoPac with and without synthetic traffic ([navigation.md](navigation.md), "Re-route guard"); not yet seen on the Pixel, in the lab or in the car |
| Speed limit with no route, and off it | Host | `SpeedLimitLookupTest`, `SpeedLimitTest`, and 2,110 km of made drives with stops over the Austin and Dallas maps, at the truck's 200 ms between positions and at 1 s ([navigation.md](navigation.md#speed-limits)). Not checked on the Pixel, in the lab or in the car: the lookup's time on the phone, whether the truck goes on sending positions while stopped (`limit_lookup_fix_interval_ms`), and that the search and the picture are not slowed there |
| Route capture (Diagnostics) | Host | `RouteCaptureTest`, `AppSettingsTest`; the switch, Export and Delete not yet used on a phone |
| Maps, guidance and routing in the emulator lab on OsmAnd maps | Lab | 2026-11-24: track 20261124T183639Z, guidance 20261124T182715Z, guidance with `LAB_REROUTE=fail` 20261124T191016Z, navigation 20261124T185705Z, endroute 20261124T180643Z, daynight 20261124T183548Z (`map_theme_hold_timeouts=0`, longest hold 225 ms), `LAB_DESTINATION` 20261124T182501Z, osmand 20261124T185751Z, Austin places 20261124T180930Z and search ahead 20261124T181116Z |
| Upgrade cleanup of 0.11 data (`LegacyData`) | — | not yet run on a phone that had imported files or a drop folder |
| Day/night themes and toggle | Lab | the truck's display is pinned dark, so Automatic has never flipped on it |
| Header: compass, signal, battery | Lab | |
| 12/24-hour clock | Host, Lab | 12-hour in the header and the trip panel in the `settings` lab run, 28 Dec 2026; weather times and Home's route line not seen |
| Display settings changed while projecting | Host, Lab | `LiveDisplayTest`, `AdaptiveZoomTest`, `SpeedLimitLookupTest`, `VoicePromptsTest`, `VoiceDialogTest`; the `settings` lab script, 28 Dec 2026 (`20261228T220556Z`, `LAB_MARGINS=74x0`): each setting changed on the phone's screen, the report had each new value it carries. The script fails on a rebuilt encoder or a second video configuration; there was neither. Unit, clock, map side, marker, day/night and zoom level seen in the decoded frames. The vehicle was parked, so the limit badge, its margin and the lane row were switched but nothing showed; no speech was heard. Not yet on the truck |
| Minimum text size | Host, Lab | `TextFloorTest`, `DashboardTextTest`, `WeatherTextTest` and the layout tests at each step; the `settings` lab script, 29 Dec 2026 (`20261229T175359Z`, `LAB_MARGINS=74x0`): Large and Larger picked on the phone's screen reached the running projection, with one video configuration. A roundabout's exit number was moved beside its ring, and the weather view's room divided differently, after that run. The drawing at every step was also rendered with Android's own text on the emulator, at 726x480 and 1920x1080. Not yet on the truck |
| Zoom buttons, marker colour | Lab | |
| Turn card, trip panel, End route | Lab | how SYNC reacts to getting its cluster back mid-session is unseen |
| Lanes on the turn card | Host | `OsmAndRoutingTest` (synthetic file), `LaneGuidanceTest`, `PaneLayoutTest`; still frames of the real drawing code on a desktop JVM at three displays, by day and night. 25 Dec 2026: with no lanes, or the setting off, 576 such frames (every map share, side and offer layout, offers under a finger included) were pixel for pixel those of the build before. Not on a real OsmAnd file, in the emulator lab or on the truck |
| Lanes on the cluster | Host, Lab | off by default. 25 Dec 2026, `tools/lab-receiver.sh`: one fixed maneuver's lanes decoded as `4,1,1+5*,5*`, none with the switch off. Not yet sent from the app in the emulator lab; what Ford does with them is unverified |
| Street names on maneuvers | Lab | which cluster line Ford shows them on is unknown |
| Failed re-route recovery | Lab | `LAB_REROUTE=fail` |
| Re-route avoids an instant U-turn | Host | OsmAnd's car profile charges 300 s for setting off backwards; until 0.12 BRouter's 180 s no-go circle, a guess to tune |
| Route preferences | Host | 75 mph default and Learn my pace not signed off |
| Destinations shared from OsmAnd | Lab | a real OsmAnd share on the Pixel has not been read |
| Long press on the map to route | Host | the receiver cannot hold a press |
| Address search, places, search ahead | Lab | release timings on the Pixel not measured |
| Favorites tile, recent destination | Lab (rendered) | a row has never been tapped outside host tests; rows are ~52 px at 800x480 |
| Recent destinations (phone) | Host | `RecentsTest`: the list's rules and stored form. The Home card, and the `guidance` script's check that setting the destination records it once and the drive changes nothing, have not been run |
| Route preview and alternatives (phone) | Emulator | |
| Live alternatives on the dashboard | Lab | |
| Routes on the trip panel | Host, Lab | `DashboardTripTest`; the `endroute` lab script opens and closes it before End route (25 Nov 2026, `LAB_MARGINS=74x0`, `20261125T171801Z`: one look, "+1 min" shown). A bubble tap from Routes is host-tested only; not yet pressed on the truck |
| Saved route across a restart | Emulator | |
| Players with Resume (idle media pane) | Lab | |
| Dashboard panes: tile contents, map share, idle strip, hidden tiles, map growing on a route, expanded panes, drive details | Host | `PaneLayoutTest` (every arrangement at three displays and both sides), `DashboardPanesTest`, `DriveDetailsTest`, `AppSettingsTest`; still frames of the real drawing code on a desktop JVM with a stand-in map ([dashboard.md](dashboard.md#panes)). Not in the emulator lab, on a phone or on the truck |
| Dashboard wording from resources | Host, Lab | `DashboardWordsTest`. 28 Dec 2026: 476 still frames of the real drawing code on a desktop JVM, words read through Android's resources, at 1920x1080 and 726x480 in mph and km/h, were identical to those from before the move, and so were the dashboard reports ([dashboard.md](dashboard.md#wording)). Drawn again with every entry marked, those frames held no unmarked text but data, attributions, icon letters and the diagnostics line; the keypad, the voice panel, live alternatives and search ahead are not among them. The `calls`, `endroute` and `weather` lab scripts pass with it (`20261228T180337Z`, `20261228T180617Z`, `20261228T175759Z`) |
| Press guard (300 ms) and no change under a finger | Host | `DashboardPanesTest`; whether it is ever felt needs the car |
| Call pop-up, Minimise | Host | as above; no real or lab call has opened it |
| Dashboard notifications and pause | Lab | |
| A tapped notification's card: Back, Dismiss, Reply | Host, Lab | the `card` lab script; a dismissed conversation coming back from a real messenger is unseen; the group rules follow Telegram's source |
| Call card, mute, keypad | Lab | both call routes |
| Read-aloud and spoken turn prompts | Lab, truck (by ear) | heard on the truck: turn prompts fine, read notifications too quiet until both moved to the navigation-guidance stream (`Speaker.attributes`); no recorded drive check |
| Live traffic (HERE) | Lab, Pixel (partly) | Test button works with a real key; no drive |
| Live traffic (TomTom, both) | Host, Lab | `TomTomTrafficTest` passes (295 checks); the lab runs against the stand-in passed, 25 Nov 2026 (see `LAB_TRAFFIC_SELECTION`); no real key or drive yet |
| Weather (Breezy) | Lab | stand-in only; the Pixel capture of real Breezy data (debug extra `lab_weather_capture`) has never been done, so field names are unconfirmed |
| Dawarich | Host, Emulator (card) | `DawarichTest`; the client against a real Dawarich 1.26.1 over plain http in containers; the card, the disclosure, the sealed key and the queue across a restart, and a removal whose deletion fails, across a restart and a new key, in the emulator (24 Dec 2026). Sending over https and a drive not yet tried |
| Phone app tabs, diagnostics export | Pixel | in daily use |

## Gates

Gate names appear only on this page. G0–G10 are defined in spec.md §11.1. The W gates are
the wireless track. All ran on the Ford SYNC 4.0 and Pixel 9.

| Gate | Status | What it proved | Evidence |
| --- | --- | --- | --- |
| G0 build | Passed | sideloaded APK launches on GrapheneOS, native engine loads, no Google dependency | saved reports, 17 Sep 2026 |
| G1 transport | Passed | an ordinary app opens the factory USB accessory and answers the version request | saved reports, 17 Sep 2026 |
| G2 security | Passed | TLS completes and auth succeeds, with an imported identity | report `3812ebff` |
| G3 encrypted services | Passed | encrypted discovery with usable video and input; 30 s hold | report `c2407cff` |
| G4 display | Passed | the scene on the factory display for 60 s, later at 1080p | `da9398a5`, `709ffa9c` |
| G5 interaction | **Open** | touch has worked since the alignment fix; the recorded 5-minute run and five reconnections have not been done | — |
| G6 media | Passed | wheel buttons control the phone's player; track and app on Ford's UI | `7f869585` |
| G7 audio | Passed | app-owned audio audible over USB, focus taken and released, no underflows | `7f869585` |
| G8 map | Passed | owned map follows the vehicle on the factory display | operator, drive of 21 Sep 2026; report not filed |
| G9 navigation channel | Passed | maneuver icon, road name and distance on Ford's cluster | `1f4db62b`, `ad772b8a` |
| G10 navigation | Passed | offline route followed on screen and cluster; deliberate deviation re-routed | operator, drive of 21 Sep 2026; report not filed |
| W0 advertisement | Passed | SYNC advertises the wireless bootstrap service to a phone without Google's app | `a783868a` |
| W1 bootstrap | Passed | with a reply shaped like Android Auto's, SYNC hands over its Wi-Fi details (a normal AP, WPA2; SSID and BSSID hashes matched across drives) | `2d89e925` |
| W2 wireless projection | Passed | local-only Wi-Fi join, TCP and a full session; A2DP keeps playing | `2ea3281e`, `b5cbfdd2` |
| W3 auto-start | Passed | projection starts when the truck connects over Bluetooth, no tap | `e23690b9`–`fcb11a3a`, `a2c0e6da` |

**G5, to close it:** project the demo scene (Diagnostics → Projected scene). Tap all four
buttons and check that the counts rise on the car's screen. Keep projecting for five
minutes, with the app in the background for a minute and the phone screen off for a minute.
Then do five unplug and replug cycles without restarting the app, exporting a report each
time. Each report must have a new `generation`, `session_uuid` and `scene_token`,
`io_descriptor=closed`, and no `NATIVE_START_FAILED (BUSY or STALE_IO)`. Hour-long drives
and daily reconnects suggest it would pass, but nothing has recorded it.

## Open items

Built but not proven on the truck:

- Wireless bootstrap retry, and standby for the truck's Android Auto button. Standby's open
  question is whether SYNC sends the button press over a link the phone already holds, and
  with reason 0.
- Keep-awake: the run with it turned off has not been done, so causation is unproven. The
  "silent after version reply" starts may be SYNC waiting for its button; that is a theory.
- The congestion restart on a wired drive.
- The map pane's resize after Ford's mid-session layout change.
- Toll roads on the map.
- The re-route U-turn penalty.
- Route preferences.
- Display settings changed on the phone while projecting: none has been tried in the truck,
  nor the speed unit's change heard in a spoken prompt.
- Day/night Automatic: needs a drive with the truck's display not pinned dark.
- Favorites tap-to-route, the recent destinations, End route handing back the cluster.
- The dashboard's panes as a whole: each map share, tile choice, automatic change, expanded
  pane and the call pop-up, their reach and legibility from the seat, and the 5 s and 300 ms.
  The drive details' distance against the odometer, and the altitude's scale against a known
  height.
- Calls and dashboard notifications. Speech has been heard on the truck, but there is no
  recorded check of prompt timing or wording on a drive.
- Allow an expired certificate, by hand on a phone; none of it has been done yet:
  - Turning the switch on asks first. Cancel, Back and a tap outside each leave it off, and a
    dragged switch asks too. Turning it off doesn't ask, and the card says why at once.
  - With it on, importing an expired PEM asks before installing. Cancel, Back and a tap outside
    each leave the current identity; a rotation asks again; confirming installs it and keeps
    the pins.
  - The warning shows on the Phone certificate card and on Home, idle and while connecting.
  - The lab intent with an expired identity is refused without `lab_allow_expired_identity`,
    even with the setting on, and starts with it, even with the setting off.
- Live traffic on a drive, weather from the real Breezy, OsmAnd search and search ahead.
- The HeadLink package name. A new application id is a fresh install, and SYNC may treat
  the new device name as a new phone.

Known unknowns:

- Whether Ford's cluster icon matches the maneuver sent, whether it reads tenths of a mile,
  what it shows at a route's end, and which line carries the street name.
- Whether Ford's cluster draws lanes, ignores them or misbehaves when they are sent, and how
  many real maneuvers have `turn:lanes` in the map.
- Whether Ford sends a second night signal mid-session.
- Whether Ford keeps sending fixes while the vehicle is stopped. The route is held as
  "followed" while projecting for that reason.
- The satellite count field names (they look swapped).
- Release-build timings on the Pixel for alternatives with traffic no-go points, address
  search and search ahead.
- Whether the phone itself stays silent while A2DP plays in the truck.
- No minified APK has ever run. Minification is off; `app/proguard-rules.pro` is checked
  for name survival only.
- Whether the truck accepts an expired source identity. The one it accepted has a fixed expiry
  (December 2026). Not yet checked: with **Allow an expired certificate** on, connect with the
  expired identity and record whether it is accepted, ends in a TLS alert (`TLS_ALERT_PEER`), or
  completes TLS and gets `AUTH_COMPLETE` −3. This is a manual check after the release.
