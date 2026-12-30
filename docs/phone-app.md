# The phone app

[← Back to the README](../README.md)

This page covers HeadLink's screen on the phone: what each tab holds, what every setting
does and its default, the Setup checklist, diagnostic reports, and the permissions you
are asked for. How the features work underneath is covered elsewhere:
[connecting.md](connecting.md), [protocol.md](protocol.md), [dashboard.md](dashboard.md),
[navigation.md](navigation.md), [audio-and-speech.md](audio-and-speech.md). Getting map,
routing, OsmAnd, weather, HERE and certificate files onto the phone is in [data.md](data.md).

## Shape of the screen

There is one main activity, `ConnectionActivity`, with five tabs in a bar along the bottom:
**Home**, **Setup**, **Maps**, **Settings** and **Diagnostics**. Diagnostics shows only
while its switch in Settings is on. Setup shows only while it lists something, required or
optional; with nothing left to do its tab goes away, and an open Setup page moves to Home.
When Setup has required items, its tab reads `Setup (N)`.

- **Where.** `app/src/main/kotlin/com/jw6ventures/headlink/ConnectionActivity.kt` builds
  every page (`buildViews`) and renders them all from one `SessionController` listener
  (`renderState`). `PhoneViews.kt` has the cards, rows, ⓘ buttons, the large button and
  the tab bar. `StatusText.kt` has the Home sentence and the Setup checklist, both pure
  JVM. `EverydayText.kt` puts reasons and errors shared with the event log into the
  app's everyday words where a screen shows them. `OsmAndMapsViews.kt` has the OsmAnd maps card.
  `AppSettings.kt` stores the choices.
- **Why one activity.** Separate activities would have had to pass session state around.
  The tabs change where controls sit, not what they do. The [search](#search) and the route
  preview are screens of their own: each does one thing, returns, and holds no session state.
- **Why platform views.** The app uses no AndroidX, AppCompat or Material libraries
  (spec.md §2.2). The theme is `Theme.HeadLink`, a child of
  `Theme.DeviceDefault.DayNight`, drawn edge to edge. The content clears the status bar
  and cutout. The tab bar clears the navigation bar, or the keyboard while it is up.
- A USB attach always switches to Home, because the status card says what the attach did.
  The selected tab survives a rotation.
- The live report at the foot of Diagnostics is built only while that tab is open. It is
  the one costly part of a render, and every session event triggers a render.

**The ⓘ pattern.** Every label is a few words. The longer explanation each control used to
show inline is kept as a `*_help` string in `res/values/strings.xml` and opens in a dialog
from an ⓘ beside the control (`PhoneViews.helpButton`, `withHelp`, `labelled`). The ⓘ is a
48 dp target with the content description "About *label*". Rows with no help still keep
the 48 dp slot, so labels and values line up down a card. The help texts are the
authoritative user-facing description of each setting. This page summarises them and does
not repeat them.

## Home

From top to bottom: the status card, the large button, **Connect wirelessly**, the Your car
card (between drives, once one has been saved), the Route card, the Speech card, the Recent
destinations card and the Favorites card.

### Status card and the large button

`StatusText.of` turns the session stage and final category into one sentence, at most one
action (a failure also has **Show details**, below), and a colour (quiet, busy, good,
problem). The session notification uses the same sentence (`StatusText.notification`) and has
a **Stop** action.

| State | Card says | Action |
| --- | --- | --- |
| Idle, no car trusted yet | First time with this car? Tap Trust and connect, then plug in the USB cable | Trust and connect |
| Idle, Start when plugged in on | Plug in to connect | — |
| Idle, Start when plugged in off | Ready to connect | Connect |
| Idle, phone certificate expired and not allowed (before any other idle row) | This phone's certificate expired on *date*. It can't be used unless you import a new one or turn on Allow an expired certificate | Import certificate |
| Armed, nothing plugged in | Waiting for the car — plug in the USB cable | Stop |
| Armed, accessory doesn't match the filter | A USB device is connected, but it doesn't look like a car | Use it anyway |
| Waiting for USB permission | Allow USB access on the prompt | — |
| Handshake stages | Connecting to the car… | Stop |
| Connected | Connected to the car · routing to *destination* (or just Connected to the car) | Stop |
| `USB_PERMISSION_DENIED` | USB access was refused | Try again |
| `AUTH_FAILED` with `auth_status=-3` | The car didn't accept this phone's certificate. It may need one you import | Import certificate |
| `AUTH_FAILED` with `auth_status=-3`, or `TLS_ALERT_PEER`, when the attempt's certificate had expired | What it says otherwise, then: The certificate has expired, which may be why the car refused it | Import certificate |
| `TLS_CERT_POLICY` (car not pinned), and every ending after it until a car connects | This car is new to HeadLink. Tap Trust and connect to use it | Trust and connect |
| Unplugged, or `NO_ACCESSORY` | Unplugged | — |
| `IO_ERROR`, `IO_EOF`, `KEEPALIVE_TIMEOUT`, `FLOW_CONTROL_TIMEOUT` | The connection to the car was lost | Try again, Show details |
| `VERSION_TIMEOUT`, `TLS_TIMEOUT`, `AUTH_TIMEOUT`, `DISCOVERY_TIMEOUT`, `SETUP_TIMEOUT` | The car didn't answer in time | Try again, Show details |
| `TLS_ALERT_PEER`, `AUTH_FAILED` with any other `auth_status` or none, `CHANNEL_REJECTED`, `AV_SETUP_FAILED`, `INPUT_BINDING_FAILED`, `VIDEO_FOCUS_DENIED` | The car refused the connection | Open Diagnostics, Show details |
| `VERSION_UNSUPPORTED`, `TLS_NO_COMMON_SUITE`, `TLS_ERROR`, `TLS_ALERT_LOCAL`, `CAPABILITIES_INSUFFICIENT`, `DISCOVERY_INVALID`, `FRAME_INVALID`, `UNEXPECTED_MESSAGE` | The car and HeadLink couldn't agree on how to connect | Open Diagnostics, Show details |
| `USB_OPEN_FAILED` | The phone couldn't open the USB connection | Try again, Show details |
| `WIRELESS_NOT_CONNECTED` | Couldn't reach the car over Wi-Fi | Show details |
| `FGS_START_FAILED`, `NATIVE_START_FAILED`, `ENCODER_FAILED`, `INTERNAL_ERROR` | HeadLink couldn't start on this phone | Open Diagnostics, Show details |
| Any other category | The connection ended unexpectedly | Show details |

- Ordinary endings go back to the idle sentence: Stop, a planned end of a diagnostic run,
  or the car closing the session (`CANCELLED`, `PROJECTION_COMPLETE`,
  `PEER_SHUTDOWN`, `HOLD_COMPLETE`, `STAGE_LIMIT`).
- An unplug mid-session ends as a stop or an I/O error, not `NO_ACCESSORY`. Home detects
  it from `accessory detached` in this attempt's event log.
- While an expired certificate is allowed, a second line stands under the sentence, idle and
  while connecting: "This phone's certificate expired on *date*. The car may refuse it"
  (`StatusText.homeWarning`). It is only on the phone, and no attempt pops anything up.
- Whether a refusal mentions expiry comes from that attempt's record
  (`Attempt.identityExpired`), not from the clock when the card is drawn.
- **Show details** shows the raw category name on the card and becomes **Hide details**. Only
  the rows above that list it have it, and every new ending starts with it closed. It is the
  one approved exception to the card's one-button rule: it stands under Open Diagnostics
  where a row has both, and is the card's only button on the others. TalkBack reads it with
  its state, expanded or collapsed. Diagnostics still shows the raw `Stage:` and
  `Last result:` lines.
- The large button is **Connect** (or **Try again** on the rows that say so, or **Trust and
  connect** whenever the sentence says to tap it) while idle, and **Stop** otherwise. It is enabled under the same conditions as Diagnostics' own Connect
  and Stop. The card's own button carries only what the large one can't: Open
  Diagnostics, Use it anyway, Import certificate, Show details.
- **Open Diagnostics** shows the Diagnostics tab for this visit without saving the switch,
  because the saved switch also puts a debug line in the dashboard header.
- **Trust and connect** asks for confirmation, then ticks the per-attempt "Trust the next
  head unit" box and connects. If no attempt starts (the certificate was still loading), the
  box is cleared straight away so it can't arm a later Connect. Pinning is covered in
  [protocol.md](protocol.md).
- **A car refused as unknown** (`SessionController.headUnitRefused`): with another car
  already trusted, plugging into a new one starts by itself and fails the pin check. The
  same confirmation then opens by itself, once (`ConnectionActivity.offerTrust`), or the
  next time the screen is in front. The status row stands until a car completes TLS,
  because the car re-attaches after a refusal and those attempts end as `VERSION_TIMEOUT`
  or `IO_ERROR`.
- **Connect** asks for the notification permission if it isn't held, at most once per
  attempt, and arms either way. A plug-in start never asks. It may run behind the lock
  screen where nobody would see a prompt.

The plug-in start (**Start when plugged in**) and its rules (filter match, a pinned
car, saved stop-after = projection, waiting up to 30 s for the phone certificate) are in
[connecting.md](connecting.md). Once an auto-started session is past the USB permission
step, the screen moves itself to the back. A failed start leaves it showing.

**Verified:** host tests (`tools/jni-host-test/StatusTextTest.java`) and the emulator lab.
The wired plug-in start with the phone locked in a pocket has no truck run on record.

### Connect wirelessly

Shown while idle. Until a car has been trusted over USB it is hidden, and a line
says to connect over USB first. It goes to the car used last (saved as `wireless_device`, outside
`SavedSettings`, and never reported). The first time, it goes to the only paired car;
if there is more than one, or on a **long press**, it asks you to pick from the paired
devices, cars listed first. The first tap asks for **Nearby devices**. While the link is
being set up, the button reads **Cancel wireless**. The line under it shows
`WirelessLink.lastStatus`, or a hint when there is none yet. In order, the status reads:
"Reading the car's wireless setup over Bluetooth…", a retry countdown if the car didn't
finish its setup, "Joining the car's Wi-Fi…", "Connecting to the car over its Wi-Fi…",
"Connected wirelessly", and "Wireless ended (…)". After a session that failed, that last one
gives the status card's sentence for the failure (`StatusText.wirelessEnding`); the raw
category is on the card, in Diagnostics and in the event log. While standing by it reads
"Waiting for the car. Press Android Auto on the car's screen…", and once that button is pressed,
"The car's Android Auto button was pressed. Setting up over Bluetooth…". The same text
appears in the wireless notification (`res/values/wireless_probe.xml`). Once connected, the large Stop ends a wireless session as it ends a wired one. A tap while
the app is standing by for the car's Android Auto button replaces the standby. The
transport is covered in [connecting.md](connecting.md). **Verified:** truck.

### Your car

`ParkingSpot` remembers where the car was when the last drive ended. `ProjectionService`
keeps the drive's last position, the car's own fix or else the phone's while the car had
none (the same order guidance uses), and saves it when the session ends for any reason:
unplugged, the wireless link dropped, or stopped from the phone. One spot is kept (its own
`parking` preferences file), replaced by the next drive that has a position. A drive with
no position keeps the old spot, and lab-socket runs never save one. The report notes only
that a spot was saved, never where.

While idle, the card reads "Saved where the drive ended, at 5:40 PM" (with the date if it
was an earlier day, in the Clock setting's format) and has two buttons:

- **Walk to car** opens OsmAnd (`net.osmand.plus`, else `net.osmand`) with
  `https://osmand.net/map?end=<lat>,<lon>&profile=pedestrian`, which OsmAnd reads as a
  pedestrian route from its current location to the spot. Without OsmAnd, any maps app
  gets a `geo:` point labelled "Your car"; with none, a message says to install OsmAnd.
- **Forget** clears the spot and hides the card.

**Verified:** not yet tried on a phone or in the car. The OsmAnd link format was read from
OsmAnd's source (`IntentHelper.parseNavigationIntent`, October 2026).

### Route card

- **The route in words** (`StatusText.routeSummary`): "Routing to Home · 12 mi · 18 min ·
  arrive 6:40 · +7 min traffic". While a route is being followed, the distance and time
  are what is left to go (`RouteClock.figures`); otherwise they are the route's totals. The
  arrival uses the saved Clock setting and is left out when it isn't known. Waiting for a
  position, finding a route, and no route found each have their own wording. A
  destination no map covers shows the coverage refusal instead ("No OsmAnd map with roads
  in your maps folder covers …", or the mirrored-longitude hint). With Allow tracks off, a
  destination or stop only a track reaches says so, naming the place, and where to turn it
  on (`destination_track_only`, `stop_track_only`); a start only a track reaches also says
  to drive onto a road (`start_track_only`). Points no road in the maps joins name the
  destination and say a map between them may be missing (`route_not_connected`).
- **Search box.** Looks like a text box and opens the [search screen](#search).
- **Clear route**, and **Preview route and
  alternatives**, which opens `PreviewActivity` in its own `:preview` process. That
  process keeps VTM's statics apart from the car's map. If the route changed while the
  preview was open (a re-route or a new destination), the choice is not applied.
  Routing, search and preview are covered in [navigation.md](navigation.md).

**Verified:** emulator lab. The preview is emulator-only.

### Search

A tap on the Route card's search box opens `SearchActivity`, a full screen with the keyboard
up. Back, or its arrow, closes it and changes nothing.

- **Nothing typed** lists the favorites and recent destinations, nearest first.
- **Typing** searches the OsmAnd maps from three characters, 250 ms after the last
  keystroke; a newer keystroke stops the older search. Addresses, places, towns, ZIP codes
  and saved places come in one scrolling list of up to 100. A saved place comes before a map
  result that matches as well.
- **A row** has a picture of what it is, its name, a second line, how far it is in the
  chosen unit, and **Open now** or **Closed now** when the map has hours it can be sure of.
  One that isn't what was asked for is marked **Not an exact match**, with the reason under
  it: "No 1101 on this street. Nearest is 1099."
- **A tap** sets the destination (source `search`, `favorite` or `recent`) and closes the
  screen.
- **Coordinates**, a `geo:` URI, an OsmAnd link or two points `lat,lon lat,lon` are not
  searched: one row offers to go there, or to route between them.

| Filter | Choices |
| --- | --- |
| Gas, Food, Shop | One kind of place. Works with nothing typed: the nearest are listed |
| Open now | Only places whose hours in the map say so; those with no hours are left out |
| Type | Addresses, places, cities and ZIP codes, saved and recent |
| Where to search | Near me; in a town, by name: its streets, and anything else within 15 km of its middle; near the destination; along the route, within the search-ahead width. The last two only while there is one |
| Distance | From the search point: 1 to 50 mi, or 2 to 100 km. With no position known it says so, and lists nothing rather than guess |

Filters combine and act at once. **Clear** removes them all, and they end with the screen. A
kind of place or Open now is about places only, so choosing one lets go of another type, and
the other way round. "Near me" is the car while connected, otherwise the phone's last
cached fix.

With no maps folder the screen says where to choose one, and saved places still work. With
nothing found it says so, and offers **Clear filters** when there are any. For the few seconds
the maps' names are first being read, it shows what it has and says more may follow.

What is typed, filtered and found is never saved, logged or reported, and the keyboard is
asked not to learn from it. How the search works is in
[navigation.md](navigation.md#osmand-maps-search-and-places).

![Closest matches called out, day and night](images/search/search-not-exact-day-night.png)

![Food open now with nothing typed, day and night](images/search/search-filters-day-night.png)

**Verified:** the filters and rows in host tests (`SearchFiltersTest`). The pictures are the
real screen over the real Austin map, drawn on a desktop with Robolectric. It has not been
run in the emulator or on a phone.

### Speech card

It names the default text-to-speech engine and flags one that holds the network
permission: "Speech: X (this engine can use the network)". **Text-to-speech settings**
opens Android's own screen, where the engine, voice and rate are chosen. The engine is
looked up again whenever the screen returns. See [audio-and-speech.md](audio-and-speech.md).

### Recent destinations

The last five places set as a destination, newest first (`RecentsCard`, `Recents.MAX`),
whether or not they were driven to. A favorite is never listed here. Each row shows the name
large and the coordinates small. With none, the card shows a one-line caption instead.

- **Tap** routes there and moves the place to the top.
- **Touch and hold** offers Save as favorite or Remove. Saving follows the Favorites card's
  rules and messages: refused at 50, and for a point already saved. The saved place leaves
  this card. Remove asks for confirmation and finds the place again by value.
- **Clear all** asks for confirmation. It is hidden while the list is empty.

The card follows the list live while the screen is open. The event log records counts only
("recent destination removed (4 kept)"). What records a recent is in
[navigation.md](navigation.md#favorites-and-recent-destinations).
**Verified:** the list's rules in host tests (`RecentsTest`). The card has not been run in
the emulator or on a phone.

### Favorites

The card heading reads "Favorites · N of 50" (`Favorite.MAX`). Each row shows the name
large and the coordinates small.

- **Tap** routes there, the same as tapping the place on the dashboard tile.
- **Drag ≡** reorders the list. The row follows the finger by translation and is moved
  once, on release, because removing the view mid-gesture would end the gesture.
- **Touch and hold** offers Rename, Move to top or Remove. Remove asks for confirmation.
  Each action finds the place again by value when it is confirmed, so a list that changed
  behind the dialog never loses the wrong entry.
- **Save current destination** appears while a destination is set. It uses the
  destination's label, or its coordinates, and won't save the same point twice.
- **Add by coordinates** opens a name and location dialog that accepts the same forms as
  the search box. It is disabled at 50.

Names and coordinates are shown on the phone and the car only. The event log records
counts only ("favorite added (12 saved)"). The dashboard tile and its recent row are
covered in [dashboard.md](dashboard.md) and [navigation.md](navigation.md).
**Verified:** emulator lab.

## Setup

A checklist of what a drive still needs. Each item has one button that fixes it
(`SetupItem` and `SetupCheck.items` in `StatusText.kt`, `renderSetup` and `fix` in the
activity). The car's trust comes first, since nothing connects without it. Items
marked optional are listed last under their own heading and don't keep Setup from showing
**Ready**: a drive works without them. The items are listed in this order:

| Item | Listed when | Button |
| --- | --- | --- |
| No car trusted yet | No car is pinned | Trust and connect |
| No OsmAnd maps folder chosen | No maps folder is chosen. The map, routes and address search all read OsmAnd's maps, so nothing navigates without one. | Choose folder |
| Notification access is off | Something you turned on reads notifications (Media controls, Notifications on the dashboard, or Call controls without the adb grant) and access isn't granted | Grant access: the consent text, then Android's notification-access screen |
| Weather permission not granted | Show weather is on and Breezy Weather's permission isn't held | Grant |
| Location is off | Neither location grant is held. Optional. | Allow location: an explanation, then Android's prompt |
| Notifications are blocked | `POST_NOTIFICATIONS` is not granted. The session still runs, but its Stop may be hidden. Optional. | Opens the app's notification settings |

- Trust and connect is enabled only while idle with no certificate work running. Choose
  folder is always enabled, even during a session or a route computation.
- Location is asked for only from this button. The app never asks for it on its own
  (APP09).
- If Android won't show a prompt again because it was refused for good, Allow location,
  weather's Grant and the Nearby devices request open the app's system settings instead.

**Verified:** host tests and the emulator lab.

## Maps

The cards, in order:

| Card | What it holds |
| --- | --- |
| OsmAnd maps | The maps folder grant and the search and places settings (below). Moved here from the Settings tab in 0.12 |
| Route preferences | Below |
| Live traffic | Below |
| Voice guidance | Below |

There is nothing to import: the map, routes and search read the OsmAnd maps folder in
place (see [data.md](data.md)). Until 0.12 this tab also had Mapsforge map and BRouter
tile import, the drop folder, download links, **Remove a map or tile** and the "Route with
OsmAnd maps" switch, and Settings → Map had "Draw map from OsmAnd files"; all are gone.
On every start 0.12 releases any drop-folder grant and deletes leftover imported files.

### OsmAnd maps

`OsmAndMapsCard`, its own `poi` preferences file.

| Setting | Default | Effect |
| --- | --- | --- |
| Choose folder | none | A read-only folder grant to OsmAnd's maps. A caption says where OsmAnd keeps them (Documents/osmand when set to "Manually specified") and that the map and routes come from these files too. A status line counts the readable maps. |
| Markers per category | 25 | Gas, Food and Shop markers drawn at once (5–100) |
| Look ahead | 50 miles | How far along the route search-ahead looks |
| Corridor width | 0.5 mile | How far either side of the route still counts |
| Candidates to check | 5 | Places whose detour is routed (1–10) |

Distances are stored in miles and shown in the Speed unit. A value set elsewhere (the lab)
that isn't in the list is added to the list rather than lost. **Verified:** emulator lab.
The folder picker on the real phone has not been tried.

### Route preferences

A change saves at once and recomputes the route being shown, from where you are now
(`Navigation.optionsChanged`). Avoid highways and Avoid toll roads make roads cost more
without closing them, so a place reachable only that way is still reached; Avoid unpaved
roads closes tracks and unpaved surfaces, so a place reachable only that way gets no
route. Mechanics are in
[navigation.md](navigation.md).

| Setting | Default | Effect |
| --- | --- | --- |
| Avoid highways | off | Motorways and their ramps made much more costly |
| Avoid toll roads | off | Toll-tagged roads and booths all but closed |
| Use toll roads when | whenever faster | A toll route is taken only when it is at least this much faster than the best route without tolls (5% to 50%). When the route uses a toll road a second, toll-free search runs to compare. No effect while Avoid toll roads is on |
| Avoid unpaved roads | off | Tracks and unpaved or very rough surfaces closed |
| Go around towns | off | Goes round each city (10 km circle) and town (4 km) on the way, except where the trip starts and ends; routes can get much longer (Austin to Temple: 109 km, 70 min → 132 km, 116 min) |
| Allow tracks | off | Off, farm and forest tracks and roads of unknown class are not used at all; a destination or stop only a track reaches says so ("Only a track goes there") |
| Top speed | 75 mph (121 km/h) | The router's top speed, from 56 to 85 mph (OsmAnd's car profile alone allows up to 81 mph). It changes routes as well as times. |
| Time adjustment | as estimated | −15% to +30% on every estimated time; changes no route |
| Learn my pace | on | Corrects the time left by your pace learned across drives (per road kind, surroundings and 15 mile area) and by how this drive compares; Forget learned pace clears it |
| Show other routes on the map | on | Up to four grey alternatives with "+N min" while a route is followed, each a different way through ([Corridor alternatives](navigation.md#route-preview-and-alternatives)). Routes on the trip panel shows them while open even when off |

The 75 mph default was chosen in P6 because BRouter's own 56 mph timed Austin to Dallas at
3 h 42 min, and was kept for OsmAnd. James has not confirmed it. **Verified:** host tests
and the emulator lab.

### Live traffic

Off by default. It was the app's first network use (APP10 as amended, spec.md §5.2); the Home
Assistant button and Dawarich are the others. The
settings live in their own `traffic` preferences file (`TrafficSettings.kt`,
`TrafficPrefs`), because the keys are secret.

| Control | Default | Notes |
| --- | --- | --- |
| Use live traffic | off | Disabled until a key for a chosen provider is saved. The first turn-on for a provider shows what is sent, with that provider's terms (HERE's, TomTom's), and only **Turn on** enables it. |
| Provider | HERE | HERE, TomTom, "HERE, then TomTom" or "TomTom, then HERE"; the first named is preferred and its flow colours the route |
| Using both | Combined | Shown only with two providers. Combined asks both every refresh (flow from the first provider that answers, the preferred one unless it failed; incidents and closures from both); Failover asks the second only when the first has no key, is at its limit or fails |
| HERE API key | none | A masked field, kept out of autofill. Once saved, the card only says "A key is saved." **Remove key** turns traffic off when no chosen provider still has a key. |
| TomTom API key | none | As the HERE key |
| Test | — | One incidents request to each chosen provider with a key, for a fixed area of downtown Dallas; with two it lists them in the Provider order, e.g. "TomTom: …; HERE: …" for "TomTom, then HERE". It counts toward the limits and works only with traffic on. |
| Refresh every | 10 min | 5, 10, 15 or 30 min |
| Look ahead | 30 km | 15, 30 or 50 km |
| HERE monthly request limit | 4,500 | 2 to 1,000,000; HERE's free allowance is 5,000 |
| TomTom monthly incident request limit | 2,250 | 1 to 1,000,000; TomTom's free allowance is 2,500. Flow tiles are counted apart and capped at 180,000 a month (free: 200,000), not on the card |

Under the controls, a status section per chosen provider shows the month's count, the last fetch and the last
error (TomTom's also the month's flow tiles). The map credit names whose data is shown:
"Traffic © HERE", "Traffic © TomTom" or "Traffic © HERE, TomTom". A debug build pointed
at the lab's stand-in server says so on the card. Behaviour
is covered in [navigation.md](navigation.md). **Verified:** HERE's Test works on the Pixel
with a real key, and HERE's other behaviour in the lab. TomTom and both together pass the
host tests and the lab against the stand-in; no real TomTom key has been tried.

### Voice guidance

| Setting | Default | Effect |
| --- | --- | --- |
| Speak turn prompts | on | The same saved value as the speaker toggle beside End route on the dashboard. Either one changes both, and it is re-read whenever the screen returns. |
| Prompts: Early, Prepare, At the turn | all on | Which of the three prompts per turn are spoken |
| Timing | normal | Earlier (about a third more lead) or later (about a quarter less) |
| Detail | full | Brief: the distance and the turn. Full adds "then …" and "keep right" before an exit. |
| Say street names | on | Spoken only; the dashboard and cluster are unchanged |
| Announce rerouting | on | "Rerouting", once |
| Announce arrival | on | "You have arrived", once |
| Play a sample | — | Speaks a Prepare-style prompt the way a real prompt is spoken, even with prompts off, and then says why if nothing was heard (no engine, no English voice, no Bluetooth audio, in a call, focus lost…) |

Changes go to a running session immediately (`Guide.voiceChanged`). See
[audio-and-speech.md](audio-and-speech.md). **Verified:** emulator lab with a silent
stand-in engine. Speech has been heard on the truck by ear: a read-aloud notification was
barely audible while turn prompts were fine, which is why both now use
`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` (`Speaker.attributes`). No drive check is recorded.

## Settings

Each change saves at once. What it does to a projection already running differs:

- **At once, on the car's screen within a second:** Speed unit, Clock, Show speed limit,
  Over-limit margin, Show lane guidance, Map side, Minimum text size, Car marker colour, Day/night
  and the whole Map zoom card (`LiveDisplay`; how each looks: [dashboard.md](dashboard.md#settings-changed-while-projecting)).
  So do Hidden apps, the Weather card (`Weather.settings`), the Home Assistant button's switch,
  everything on the Dawarich card, and the Maps tab's Route preferences and Voice guidance.
- **At the next connection:** Map share, the Dashboard panes card, Read aloud and While
  speaking, which are read when a session starts (`ProjectionService.startProjection`,
  `Speaker.bind`).
- **Not while projecting:** controls that configure the session itself (media, audio,
  cluster) are enabled only while idle with Stop after = projection. Speed unit and Map side
  are enabled then too, and also while a dashboard projects.

**Dashboard**

| Setting | Default | Effect |
| --- | --- | --- |
| Speed unit | mph | km/h is the other choice. Every speed, limit and distance on the dashboard, in the spoken prompts, from the voice assistant and on the phone. Hidden with the demo scene, unless a dashboard is projecting. |
| Clock | 24-hour | 12-hour is the other choice. Covers the header clock, trip-panel arrival, weather times and Home's route line. The 12-hour header clock drops AM/PM for lack of room at 726×480. |
| Show speed limit | on | The limit of the road being driven on the map, with a route or without, and the header speed tinted when over it. With no route it is left out while the app is not sure which road that is. Off removes both. |
| Over-limit margin | 10% | How far over the limit the speed must be to be tinted: 0, 5 or 10 in the Speed unit (the number stays when the unit is changed), or 5%, 10% or 15%. Greyed out while Show speed limit is off. |
| Show lane guidance | on | Near a maneuver, the lanes of the road being driven and the ones the route uses on the turn card, where the map has them. Off removes the row; the cluster has its own switch. |
| Map side | map left | Map right is the other choice. Hidden with the demo scene, unless a dashboard is projecting. |
| Map share | half | A third or two thirds are the other choices: how much of the width the map takes. The media pane and tiles have the rest, with no button smaller than at half. Hidden with the demo scene. Takes effect the next time you connect. |
| Minimum text size | Standard | Large and Larger are the other choices: the smallest text on the dashboard, 1/36, 1/30 or 1/26 of the height it is drawn in. Smaller text is raised to it and larger text is left alone ([dashboard.md](dashboard.md#minimum-text-size)). Each choice shows its percent of Standard and, once the app has projected, its pixels on that screen: "Large · 120% · 16 px on 800×480". |
| Car marker colour | blue | White, yellow, orange, green, red or magenta |
| Day/night | automatic | Day and night are the other choices. Automatic follows the car's night signal. The dashboard's ☀/☾ button writes the same setting: this row follows it while the screen is open, and is re-read whenever the screen returns. |

**Verified:** the display settings above and the Map zoom card changed on this screen while a
dashboard projected, in the emulator lab (`settings` script, [verification.md](verification.md)).

**Dashboard panes** (hidden with the demo scene; all take effect the next time you connect)

| Setting | Default | Effect |
| --- | --- | --- |
| Left tile, Right tile | Favorites and trip, Notifications | Weather, Drive details and Nothing are the other choices, for either. Nothing in one, or the same in both, gives the row to the other. The trip panel is shown during a route whatever is chosen, and so are place cards, weather alerts and calls. Weather needs Show weather on. |
| Shrink the media pane when idle | on | After five seconds with nothing playing or paused, a strip with Resume |
| Hide empty tiles | on | No favorites saved, or no notifications: the other tile, or the media pane, gets the room |
| Larger map on a route | on | One Map share step more while a route exists |
| Call pop-up | on | A call opens over the side beside the map, with Minimise. Off, it is a card on a tile. Needs Call controls. |

What each does on the car's screen: [dashboard.md](dashboard.md#panes). **Verified:** the
stored form and defaults in `AppSettingsTest`; the card has been compiled and linted, not seen
on a phone.

**Phone certificate**

What the phone certificate is, the one in use (its fingerprint, or that it is still being
prepared), and **Import certificate** (a PEM; trusted cars stay trusted; file format in
[data.md](data.md#phone-certificate-pem)). Enabled only while idle with no certificate work
running.

**Allow an expired certificate** (`SavedSettings.allowExpiredIdentity`, off by default) lets
HeadLink use a certificate that is past its end date, or has one in its chain that is. Turning
it on asks for confirmation, because some cars might not accept one and possibly none will;
cancelling leaves it off. Turning it off does not ask. It can be changed only while idle with
no certificate work running, and changing it reloads the certificate. Automatic starts follow it
without asking. The card then says one of:

- off, and the certificate has expired: when it expired, and that it can't be used unless a new
  one is imported or the switch is turned on. Connect and both automatic starts refuse;
- on, and it has expired: its fingerprint, with the date and that the car may refuse it;
- otherwise, what it says without the setting.

**Verified:** the states and texts in `SourceIdentityTest`, `StatusTextTest` and
`JniContractTest`; the switch and both dialogs have not been seen on a phone.

**Starting**

| Setting | Default | Effect |
| --- | --- | --- |
| Start when plugged in | on | A USB attach connects, but only to a car already trusted |
| Link the car for wireless | not linked | Shows whether Android's companion-device link exists rather than a saved value. Turning it on asks for Nearby devices, picks the car and opens Android's companion-device dialog. Turning it off removes the link. Re-read on every return, since the link can also be removed in Android's settings. |
| Start wirelessly when the car connects | on | Enabled only with the link. On, the car's own automatic start offers are accepted as well as its Android Auto button. |

See [connecting.md](connecting.md) for the start rules, standby and the loop guard.
**Verified:** truck (wireless link and automatic start).

**Media**

| Setting | Default | Effect |
| --- | --- | --- |
| Media controls | on | The car's transport buttons control what's playing on the phone. Showing the track needs notification access. A line under the switch says whether access is granted, with a **Grant notification access** button when it isn't. |
| Audio out over USB | off | Sends the app's own audio (a test tone) over the USB audio channel. Phone audio goes over Bluetooth instead; see [audio-and-speech.md](audio-and-speech.md). |

**Instrument cluster**

| Setting | Default | Effect |
| --- | --- | --- |
| Turn-by-turn on the cluster | on | Sends the followed route's next maneuver to the cluster |
| Cluster distance units | imperial | Metric is the other choice. Shown only with turn-by-turn on, as are the next three. |
| Send even if the cluster stays silent | on | Sends without waiting for the car to offer the cluster. Required for Ford SYNC 4, which never offers one ([navigation.md](navigation.md)). |
| Send lanes to the cluster | off | An experiment: sends the lanes before each maneuver too. What Ford does with them is unknown ([navigation.md](navigation.md#lane-guidance)). |
| Demonstration sequence | off | Plays a fixed maneuver script instead of the route |

**Notifications and calls**

| Setting | Default | Effect |
| --- | --- | --- |
| Notifications on the dashboard | off | Alerting notifications in the flex tile. Needs notification access. Off, none is read. |
| Hidden apps · Choose | none | Shown with the above. A multi-choice list of the apps that have posted this session, plus those already hidden. Applies to a running session at once. The list is never reported. |
| Read aloud when tapped | on | Shown with the above. A tapped dashboard notification is spoken. |
| Call controls | off | Answer, decline and hang up from the dashboard. A line under it says whether mute and keypad work too, or shows the adb command that enables them (see Permissions). |

Notification and call content is held in memory for the drive only and never saved or
reported. See [dashboard.md](dashboard.md). **Verified:** emulator lab with the lab
player and Telecom. Neither the Pixel nor the truck is recorded.

**Weather** (off by default)

| Setting | Default | Effect |
| --- | --- | --- |
| Show weather | off | Header weather from Breezy Weather on the phone. Turning it on asks for Breezy's permission. With it off, nothing is read. |
| Status line, **Grant** | — | What the last read found, such as "Waco · updated 12 min ago". Grant appears when Breezy is installed but its permission is missing. |
| Speak weather alerts | on | An alert at or above the level is spoken once per drive, only while the dashboard's voice toggle is on |
| Alerts shown from | Severe | Minor, Moderate, Severe or Extreme |

A caption explains how to tick HeadLink under Breezy's own "update notifier" module so new
weather arrives straight away. That is Breezy's notifier. HeadLink has no update checker of
its own: it makes no network connection except for live traffic, the Home Assistant
button and Dawarich. See
[dashboard.md](dashboard.md) and [data.md](data.md). **Verified:** host tests and the lab
stand-in. Breezy's real field names have not been checked on the Pixel.

**Home Assistant** (`HomeAssistantCard`, its own `home_assistant` preferences file)

One dashboard button that calls a Home Assistant service. Server address (https only),
long-lived access token (masked, never shown again, stored AES-GCM sealed with an Android
Keystore key), service as `domain.service`, and an optional target (entity ids, comma
separated). **Save** checks every field and saves them together; **Check** sends only GETs
(the API, the service list, each target's state) and says what is wrong, with a nearest
match for a mistyped service. *Show the Home Assistant button* can be on only while the
address, token and service are saved, and reaches a running session at once. See
[data.md](data.md#home-assistant-button) and [dashboard.md](dashboard.md#header).
**Verified:** host tests (`HomeAssistantTest`). Not yet tried against a real server.

**Dawarich** (`DawarichCard`, its own `dawarich` preferences file)

Sends the drive's position to the operator's own Dawarich server. Server address (https
only), API key (masked, never shown again, sealed as Home Assistant's token is), device id
and interval. **Save** checks every field and saves them together; **Check** is one GET that
only a valid key is answered; *Send my drives to Dawarich* can be on only while the address
and key are saved, and turns on through a dialog that says what is sent and where. Saving a
different address while it is on asks again. Below are the last send, the points waiting and
the last problem, and **Clear waiting points**. Removing the address or key stores, in the
same write, that the waiting points are to be deleted (`dawarich_delete_waiting`); until the
files are gone the queue is neither read nor sent, also after a restart.

`DawarichSampler` records one point an interval to `DawarichQueue` (`files/dawarich/queue`),
and `DawarichUploader` empties it; `DawarichDrive` runs each on a thread of its own from
`startProjection` to `stopProjection`. A lab attempt records nothing. What each answer does is
in [data.md](data.md#dawarich). **Verified:** host tests (`DawarichTest`), and `DawarichClient`
against a real Dawarich 1.26.1 in containers (24 Dec 2026): a good and a wrong key for Check and
for an upload, the fields and device id as stored, and the same points sent twice kept once.
Not yet used on a phone or in a car.

The OsmAnd maps card moved to the Maps tab in 0.12; see [OsmAnd maps](#osmand-maps).

**Speech**

| Setting | Default | Effect |
| --- | --- | --- |
| While speaking | Pause media | Lower volume is the other choice. Covers read-aloud, turn prompts and weather alerts. |

**Voice input (experimental)** (`VoiceInputCard`, with `SpeechModelRows`; spec §2.1 as amended 11 and 30 November 2026)

One card, marked experimental in its title, its caption and its switch: voice input has
been tested only in the emulator lab with synthetic speech, not yet in a car. The switch
(off by default; turning it on asks for no permission), then the speech model rows, **Test
car microphone**, and one switch per voice part (destinations, texting, calling, replies,
media), each off by default with a line under it saying what it still needs. The rows
below the switch show only while it is on. The microphone is described in
[audio and speech](audio-and-speech.md#voice-input-the-cars-microphone), the assistant
in [the voice assistant](audio-and-speech.md#the-voice-assistant).

| Control | Default | Effect |
| --- | --- | --- |
| Choose speech model | none | A read grant on one file, a whisper.cpp model in ggml format, picked with the system file picker and read in place. Kept apart from the maps folder grant. The card names the format and nothing about where to get one. |
| Check model | — | Loads the model and recognises 5 s of quiet noise, then says the model's size, whether it is English-only, the load time and the 5 s time. A model loaded only for the check is let go after it. Says why when it can't: no file, unreadable, not a usable model (including all-F32 ones), a processor without Armv8.2 FP16 and dot product, or the library missing |
| Remove model | — | Gives up the grant and frees a loaded model |

See [audio and speech](audio-and-speech.md#speech-recognition). **Verified:** host tests
(`RecognizerTest`) only; the picker and a real model on the phone have not been tried.

**Diagnostics** (off). Shows the Diagnostics tab and adds the debug line to the
dashboard header.

## Diagnostics

The protocol and test options, the source identity, and the reports live here. Nothing was
removed when the screen was reorganised; it was moved here.

- **Top card:** the version (`versionName (versionCode)`), the raw `Stage: X (last
  completed: Y)` and `Last result:` lines, with an explanation when the head unit
  rejected the identity, the notification warning, the accessory and filter, **Connect**,
  **Stop**, **Scan accessories** and **Use listed accessory**.
- **Session** and **Projection** cards: the options below. Most are enabled only while
  idle, and only at the stop-after stage where they mean something. `SavedSettings.attempt`
  sends an option as off when the attempt won't reach its stage, but keeps the saved value.

| Option | Default | Notes |
| --- | --- | --- |
| Version profile | `match-1.7` | Also `legacy-1.5`, `legacy-1.5-any-minor`, `match-1.6` |
| Stop after | `projection` | Also `discovery`, `auth`, `version`. A plug-in start won't run a stage other than projection; Connect will. |
| TLS profile | `tls12-aead` | Also `tls12-cbc-compat` |
| Keepalive | `mirror` | Also `plaintext`, `encrypted` |
| Open every channel | off | |
| Resume the encoder in place | off | Off rebuilds the encoder when focus returns |
| Restart video when the car falls behind | on | Congestion recovery ([protocol.md](protocol.md)) |
| Keep Wi-Fi awake during wireless projection | on | 50 ms pings. Off pings once a second, to measure only. |
| Wait for video focus | off | |
| Keyframe interval | 1 s | Or 60 s, which is what Android Auto uses |
| AV setup field 1 | `codec-type` | Or `config-index` |
| Projected scene | `dashboard` | Or `demo`, the numbered test scene |
| Scene area | `content` | Or `frame` |
| Vehicle sensors | `all` | Or `restriction`, `none` |
| Software video encoder | off | |
| Video configuration | `largest` | Or 1920x1080, 1280x720, 800x480, `smallest` |
| Encoder frame rate | negotiated | Or 30, 60 |

**Per-attempt options** are never saved. Only Connect sets them, and a plug-in start
never does. Trust and position are cleared as soon as an attempt begins.

- **Trust the next head unit**: first-use pinning (spec.md §7.4).
- **Capture discovery response**: discovery runs only. The report then holds the head
  unit's name, serials, vehicle ID and Bluetooth address unredacted, so treat it as
  sensitive.
- **Keep unhandled messages**.
- **Save the encoded video**: projection only, tens of MB.
- **Record the vehicle's position**: puts latitude and longitude in the report. It is
  hidden when Vehicle sensors is `none`.

Saving these would let an unattended start pin an unknown head unit, or put the vehicle's
position into every later report without anyone choosing it.

Further cards:

- **Route**: the destination, where it came from, and the routing line. Below them,
  **Capture routes for replay** (off), **Export route capture** and **Delete route
  capture**. Unlike the per-attempt options, the switch is saved and stays on until
  turned off. While on, every route request for the destination is written to
  `files/route-capture/`, unsuccessful attempts, re-routes and automatic retries
  included: the start position (the vehicle or the phone), its heading, the destination,
  any via point, the routing settings, and what came back, road names included. It holds
  places, so it is its own file and never part of a report. Live traffic points are only
  counted, because HERE's data is never written anywhere. Delete confirms only once the
  files are gone and says when they could not be deleted. See
  [navigation.md](navigation.md), "Route capture".
- **Reports**: below.
- **Wireless probe**: opens `WirelessProbeActivity`. It asks for Nearby devices when
  opened, checks whether a paired device offers wireless Android Auto, can read its
  wireless setup without joining the Wi-Fi, and can connect. Each run is saved as a
  report. See [connecting.md](connecting.md).
- **Identity and trust**: the source identity's SHA-256 fingerprint, the TLS self-test
  result and the pinned head units. **Forget pinned head units** (confirmed; later
  attempts fail until first use is armed again), **Replace source identity** (generates a
  new self-signed one; pins kept), and **Third-party notices**. Importing an identity is
  in Settings. The identity buttons work only while idle with no identity work running. Why some head
  units need an imported identity is covered in [protocol.md](protocol.md).
- **The live report**: the full text of the current report, at the bottom.

## Settings storage

- **`SavedSettings`** (`AppSettings.kt`) is every choice above except traffic, the OsmAnd
  card, favorites and the wireless link. It lives in the private `settings` preferences
  file.
- **One field per write.** Each control writes only its own field, through
  `AppSettings.update`, which is synchronized. The dashboard writes day/night and the
  notification pause from its own thread while this screen sits behind it, and a
  whole-screen write would undo those. Listeners are attached only after the controls hold
  their saved values, so loading writes nothing.
- **Stored by string, not list position** (`"match-1.7"`, `ClockFormat.key`, and so on),
  so reordering a list in a later build can't turn one choice into another.
- **Repaired on read.** A stored value that a list no longer offers, a missing key, or a
  key of the wrong type reads back as the default (`SavedSettings.repaired`,
  `fromStored`). Keys are never renamed once shipped, because a renamed key would read as
  the default. `tools/jni-host-test/AppSettingsTest.java` pins the stored form.
- **Not settings fields**, so no screen write resets them:
  - `last_resolved_night`: the palette the last session ended in.
  - `last_projected_screen`: the size of the screen last projected to, which *Minimum text size*
    gives its pixels for.
  - `wireless_device`: the car's Bluetooth address.
- **Separate files:** `traffic` (holds the key), `home_assistant` (holds the sealed
  token), `dawarich` (holds the sealed key), `poi`, `favorites`, `map` (map
  orientation) and `played_players`.
- **Lab intents never touch saved settings**, or follow them: an expired certificate is refused
  unless the intent says otherwise, even with the setting on. In debug builds `handleLabIntent` builds its
  attempt from intent extras, so a lab run can't leave the truck with lab settings. The
  extras are listed in `ConnectionActivity`'s companion object and used by
  [development.md](development.md)'s lab scripts. Release builds ignore them.
- **No backup.** `allowBackup="false"`, and `res/xml/data_extraction_rules.xml` excludes
  every domain from cloud backup and device transfer. A new install, including the move
  to the `com.jw6ventures.headlink` package, starts with defaults. The certificate, pins,
  folder grants, favorites and settings all have to be set up again.

## Diagnostic reports

Every connection attempt, wired or wireless, and every wireless probe run is saved as a
plain-text report. Saving doesn't depend on the screen being open.

- **Where.** `ReportPersistence` (`SourceApplication.kt`) saves the current attempt's
  report (`SessionReport.compose`) to `files/reports/` on each session state change. A
  burst of changes is coalesced into one snapshot. `ReportStore` writes to a temporary
  file and renames it over the report, so a reader never sees a half-written file. The
  newest 50 are kept, named `report-<UTC start>-<8 id chars>.txt`.
- **Crash-safe.** An uncaught JVM exception appends a `[crash]` section (stack trace,
  capped at 32 KB) before the process dies. A native crash can't be recorded, but the last
  snapshot remains. At startup the newest report is checked, and Diagnostics' Reports card
  shows "Incomplete from a previous run" if it has a crash section or
  `attempt_complete=false`.
- **Export.** **Export report** writes the current attempt's report. **Export saved
  reports** writes all of them, newest first, into one `headlink-saved-reports.txt`. Both
  use Android's document picker, so the file goes wherever you choose. Nothing leaves the
  phone otherwise.
- **Sections:** app, device, attempt, trust, events, projection, routing, traffic, native
  session, native probe.
- **Never in a report:**
  - The accessory serial.
  - Raw wire data, unless a capture option was ticked.
  - Keys, including the HERE and TomTom keys, and providers' error text. The traffic
    section is counts, minutes, booleans and fixed setting names only.
  - Vehicle position, unless Record the vehicle's position was ticked for that attempt.
    Otherwise only whether a fix arrived.
  - Destination and favorite names; only which source set the destination.
  - Typed search text; counts only.
  - Notification and call content, and the hidden-apps list.
  - Weather places.
  - Wireless device names and addresses, and the Wi-Fi password.
- **What a report does include:** the source identity fingerprint and the pinned head-unit
  fingerprints, which are certificate hashes; whether the identity has expired and when; and
  in `[attempt]`, whether that attempt allowed an expired identity (`allow_expired_identity`)
  and whether it was expired when loaded (`identity_expired_at_start`, `-` if it never was).

The rules are in spec.md §10. **Verified:** host tests (`ReportStoreTest.java`). Saved
reports exported from the Pixel have been the evidence for truck runs.

## Permissions, in the order you meet them

Each optional permission is asked for only when you turn on the feature that needs it,
with what it is for explained first (APP09). The manifest's full list and reasons are in
spec.md §5.2 and `app/src/main/AndroidManifest.xml`.

| What you see | When | Effect of refusing |
| --- | --- | --- |
| Android's USB prompt for HeadLink | The first connection to a car. Ticking "use by default" lets later plug-in starts through without the prompt. | `USB access was refused` · Try again |
| Notifications (`POST_NOTIFICATIONS`) | The first **Connect**. Never on a plug-in start. | The session runs, but its notification and its Stop may be hidden. Setup lists it. |
| Notification access (a Settings screen, not a prompt) | **Grant notification access** under Media controls, or from Setup. The consent text says it exposes every notification on the phone. | Transport buttons still work. No track info, no dashboard notifications, and no call fallback. |
| Location (fine and coarse, so "approximate" works) | Setup's **Allow location** only | The map and routes use the car's position. Without either, nothing can be routed before you connect. |
| Nearby devices (`BLUETOOTH_CONNECT`) | The first **Connect wirelessly**, **Link the car for wireless**, or opening the wireless probe | No wireless |
| Android's companion-device dialog | Turning on **Link the car for wireless** | No wake-up when the car connects |
| Android's Wi-Fi network approval | The first wireless connection to a car's Wi-Fi ([connecting.md](connecting.md)) | No wireless |
| Breezy Weather's `READ_PROVIDER` | Turning on **Show weather**, or Grant | The weather item shows a dash |
| Contacts (`READ_CONTACTS`) and SMS (`SEND_SMS`), voice input (experimental) | Turning on **Text a contact by voice** | Without them, texting a contact by name can't be used; replies and destinations by voice still work |
| Contacts (`READ_CONTACTS`) and Phone (`CALL_PHONE`), voice input (experimental) | Turning on **Call a contact by voice** | Without them, calling a contact by name can't be used; the rest of voice input still works |
| `MANAGE_ONGOING_CALLS` app-op | Never prompted. Run once from a computer: `adb shell appops set --user 0 com.jw6ventures.headlink MANAGE_ONGOING_CALLS allow` (`CallControl.GRANT_COMMAND`, shown under Call controls) | Calls fall back to the dialer's notification: answer, decline and hang up, but no mute or keypad |

About `MANAGE_ONGOING_CALLS`:

- It is a `signature|appop` permission. `pm grant` refuses it, and the permission itself
  is never granted to this app.
- What Telecom honours is the app-op alone, so `CallControl.fullControlsGranted` checks
  the op, not `checkSelfPermission`.
- `--user 0` names the phone's owner on a multi-user phone.
- `CALL_COMPANION_APP` is not used: Telecom hasn't bound on it since Android 11.

## Other entry points

- **Share to HeadLink.** "Route here with HeadLink" appears in the share sheet for text,
  and HeadLink handles `geo:` links. `DestinationActivity` has no window: it sets the
  destination, shows a toast and finishes, leaving you in the app you shared from. See
  [navigation.md](navigation.md).
- **The session notification** opens Home and has **Stop**. While a wireless link is being
  set up, its own notification has **Cancel wireless**.
