# The dashboard: what the car screen shows

HeadLink does not mirror the phone or project another app. It draws its own picture, the
**dashboard**, and encodes it as the H.264 stream the car displays. The picture has
three parts:

- a **header** across the top: clock, speed, compass, weather, two icons, signal and battery;
- a **map pane** filling a third, half or two thirds of the width;
- beside it: the **media pane** on top, and two **tiles** under it. What each tile holds is
  chosen on the phone; favourites (the trip panel during a route) and notifications to begin
  with. A place's card or a weather alert takes a tile over until it is dealt with, and a call
  opens a pop-up over all of them.

What is shown also depends on what there is to show: see [Panes](#panes).

![The dashboard at Ford's 726x480 content rectangle, day palette, with the Gas, Food and
Shop buttons down the map's left edge](images/p11/p11-5-poi-left-day-726x480.png)

![During a route at 800x480: the turn card over the map, the trip panel in the favourites
tile, traffic on the line. This render is older than the POI buttons, which now also
appear at the map's left edge](images/p9/p9-traffic-route-800-day.png)

Routing, guidance, traffic and search logic are covered in [navigation.md](navigation.md).
Speech is covered in [audio-and-speech.md](audio-and-speech.md). This document covers what
those features put on the screen.

## How a frame is made

**Where:** `ProjectionPipeline.kt` (scene thread `aap-scene`), `Dashboard.kt` (state and
layout), `DashboardDrawing.kt` (chrome), `DashboardRenderer.kt` (EGL/GLES compositing),
`MapEngine.kt` (VTM map).

- `Dashboard` is pure JVM and `@Synchronized`. Car touches, sensor events, phone
  status and media updates arrive on other threads. Once per frame the scene thread calls
  `Dashboard.mapCamera()` and then `nextFrame(now)`, which returns an immutable `Snapshot`.
  Pure JVM means `tools/jni-host-test` checks layout, hit testing and every rule without a
  device.
- `DashboardRenderer.draw` composites two textures into the encoder's input surface (an
  `EGL_RECORDABLE_ANDROID` window surface):
  1. **The map.** `MapEngine` drives VTM's `MapRenderer` by hand into its own framebuffer,
     sized to the pane. It uses its own framebuffer because VTM issues an unscoped
     `glClear`, needs depth and stencil, and only has to rasterise the pane. A parked
     car re-uses the last texture without redrawing.
  2. **The chrome.** A full-frame ARGB `Canvas` bitmap with the map pane punched
     transparent, blended over the map with premultiplied alpha. It is repainted and
     uploaded **only when the snapshot differs** from the last one drawn. Every value is
     rounded or put into words for this reason: whole degrees of rotation, distances in
     steps, the arrival time in minutes. A 1080p dashboard changes about once a second, so
     the map is the only per-frame cost.
- Frames run at the negotiated rate. The emulator held about 29 fps at 1920x1080. 30 fps
  is the accepted target for the map.
- **Why not Android views:** spec §8.2 forbids ordinary views on an encoder Surface. The
  chrome is painted with `Canvas`, and every glyph (sun, moon, maneuver arrows, weather
  icons, the history clock) is drawn with paths rather than taken from a font, so it can
  never fall back to a missing glyph.
- **Why VTM:** its `MapRenderer` has no Android imports and draws into a caller-supplied
  EGL context. Its core has no dependencies, its native tessellator is 45 KB, and its
  licence (LGPL-3.0 with relinking waived) fits GPL-3.0-only. MapLibre would have needed a
  fork plus AndroidX and OkHttp. OsmAndCore and Organic Maps were far heavier. Projecting
  OsmAnd's own UI is off the table: it would need MediaProjection or trusted-display and
  injection permissions (spec §4, §5.2). The integration is original glue, with no VTM
  source changed.
- **A map that will not start does not stop the dashboard.** `MapEngine.start` failures are
  kept. The pane then draws `map: <reason>` (no map data, an unreadable file, missing
  shaders), and the clock, sensors and media keep working. A frame that throws ends the
  attempt with a named reason (`failScene`) rather than crashing the process.

**GL state traps.** VTM shares the context and assumes it owns it. Each of these failed
silently and is now handled in `DashboardRenderer`:

- **Blend function.** VTM's layers change blend, depth, cull and scissor. Setting blend
  once at start-up made the chrome vanish, but only once tiles had data.
  `resetCompositorState` re-establishes all of it every frame.
- **Array buffer.** The compositor's quads use client-side vertex pointers, so the array
  buffer is unbound *before* they draw. If VTM's last VBO stays bound, the pointer is read
  as an offset into it. The result was a whole frame of clear colour on every frame the
  map rasterised: a flicker.
- **Vertex attribute arrays.** Their enable state is saved and restored exactly, because
  VTM caches it and skips calls its cache thinks are redundant.
- **Clear colour.** `MapEngine.drawFrame` sets the clear colour from the theme's
  `map-background` itself, every frame. VTM's cached clear colour does not survive the
  compositor's own clear, and for a long time every map was drawn on black.

`MapEngine` has three more traps of the same kind, each of which once gave an empty pane
with no error:

- **The `assets/` prefix.** VTM's jars are plain JARs, so their assets are classpath
  resources, not Android assets. `MapAssets` reads them through the classloader and adds
  the `assets/` prefix VTM leaves off. `MapEngine.start` checks that the shaders are
  present before building anything.
- **Leave the tile source open.** `openMapFile` keeps the source open after its header
  check, because the tile layer reads through it.
- **Check redraws before the not-dirty return.** `drawFrame` takes VTM's redraw request
  *before* its early return. Otherwise tiles that finish on loader threads never appear.

**The test scene.** The setting `scene=demo` (`DemoScene.kt`, `SceneRenderer.kt`) replaces
the dashboard with the old numbered-button test pattern. Its colour patches and
calibration crosses are what `tools/lab-receiver` samples and the touch calibration aims
at. `scene=dashboard` is the default.

**When the car takes the screen** (SYNC's own pages, the reversing and parking
cameras): `ProjectionPipeline.setFocused(false)` stops drawing, and the `Dashboard` keeps
all its state. On regain the encoder, EGL surface and renderer, map engine included, are
rebuilt before drawing resumes, and presentation times keep rising. The map reloads its
tiles; the route, favourites, open cards and keypad are as they were. Why the rebuild is
needed is in [protocol.md](protocol.md).

**Privacy.** Caller names, notification text, player names, keypad digits, POI names and
positions are drawn and nowhere else. `Snapshot.toString()` prints only the frame number,
the flex source and whether the keypad is open. Every `report()` line is counts and states.
The album, the player's name and the drive details (distance, speed, altitude, gear) are held
to the same rule; the report says only which panes were chosen and how often they changed.

## Wording

**Where:** `res/values/strings_dashboard.xml` (the English), `DashboardWords.kt` (the keys and
the table), `DashboardResources.kt` (resources to table).

- **One source.** Every fixed label, message, unit and stand-in name the dashboard draws is
  written in `strings_dashboard.xml`. Kotlin holds no copy of it to fall back on.
- **The keys** are the enum `DashboardWord`. A key says how many placeholders its pattern has,
  and text with a figure or a name in it is one entry (`+%1$s min traffic`), never pieces
  joined in code.
- **The table**, `DashboardWords`, is pure JVM and immutable. A missing entry, or a pattern
  with the wrong placeholders, throws when the table is built and never while drawing.
- **How it is passed.** `ProjectionService` builds one with `dashboardWords(resources)` for the
  session and hands it to `ProjectionPipeline`, which gives it to `Dashboard` and the classes
  that make its text. Drawing code takes it from `Snapshot.words`. Nothing holds it
  process-wide. The call and notification services, and the phone screens that share a
  formatter with the dashboard, build their own the same way.
- **State is never read back from wording.** `TurnState`, `OpenNow`, `OfferCause` and
  `TurnCard.rerouting` carry what the code decides on.
- **Not in the table:** turn instructions (`Maneuvers.kt`), and everything spoken and the voice
  dialog, which keep their own English even where the same word is also drawn; the `map: …`
  and `gear …` diagnostics; the map and traffic attributions; data such as road, player and
  place names; the clock's AM and PM; and what reports, session notes and settings store.

**To add a word:** the key in `DashboardWord`, its line in `DashboardResources.kt` (the `when`
does not compile without it), and `dashboard_<key in lower case>` in the XML.

Host tests read the same XML ([verification.md](verification.md#jvm-host-tests-toolsjni-host-test)).

## Layout

**Where:** `DashboardLayout` in `Dashboard.kt`; `PaneMeasures`, `PaneBoxes`, `MediaBoxes` and
`CallPopupBoxes` in `PaneGeometry.kt`.

The scene is laid out in the car's **content rectangle**. That is the default
`scene_area=content`; `frame` uses the whole video frame. Every size is a proportion of
that rectangle, so one layout serves every screen:

- `margin` = width / 96, `header` = height / 9;
- below the header, the map and the **side** share `width − 3·margin` as *Map share* says;
- the side is the media pane over the tiles. At a third and at half the tiles are beside each
  other. At two thirds the side is too narrow for that and they are **stacked**, under a media
  pane reduced to its text and buttons.

With both tiles shown and something playing:

| Display | Map share | Map pane | Media pane | Tiles | Media button | Favourite row | End route |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Ford 726x480 (800x480, 37 px side insets) | third | 235x413 | 470x203 | 231x203 each | 93x95 | 52 | 87x95 |
| | **half** | 353x413 | 352x203 | 172x203 each | 66x95 | 52 | 62x95 |
| | two thirds | 470x413 | 235x146 | 235x102 over 235x151 | 69x95 | 53 | 89x95 |
| 800x480 | third | 258x411 | 518x201 | 255x202 each | 102x93 | 51 | 97x93 |
| | **half** | 388x411 | 388x201 | 190x202 each | 73x93 | 51 | 68x93 |
| | two thirds | 517x411 | 259x147 | 259x98 over 259x150 | 75x93 | 52 | 99x93 |
| 1920x1080 | third | 620x920 | 1240x450 | 610x450 each | 243x205 | 113 | 228x205 |
| | **half** | 930x920 | 930x450 | 455x450 each | 173x205 | 113 | 161x205 |
| | two thirds | 1240x920 | 620x331 | 620x208 over 620x341 | 180x205 | 118 | 232x205 |

The header is 53, 53 and 120 tall, a map bubble 44, 48 and 115 across, and the turn card 82,
82 and 184 tall (123, 123 and 276 with its lane row), at every share.

- **Half share is the yardstick.** `PaneMeasures` holds the sizes targets have there, and no
  other arrangement goes under them: a wider map costs text, art and rows in view, never the
  size of a button. Map bubbles are the same size at every share, so they do not move under a
  learned finger. `PaneLayoutTest` checks this for every arrangement there can be. The
  exceptions are by nature: the idle strip's Resume is one header tall, a player's row is as
  wide as its pane, and a weather view or an alert, which is closed by touching it anywhere, is
  as large as its tile.
- **A narrow map** (a third) has no room for everything along its bottom edge. There the
  Home Assistant bubble stands above the credits, the traffic credit is on top of the ODbL one
  with the zoom stack above both, and a faster route's Take and Keep go across the whole
  card under the turn and the offer.
- **Tightest case.** The 726x480 rectangle is the one the host tests hold every element
  to: no overlap, nothing cut, at every size, with the map on either side.
- **Map side.** The map is on the left by default; the *Map side* setting moves it,
  during a projection too ([below](#settings-changed-while-projecting)).
  Which side falls to hand depends on the car, and only the driver's seat can tell.
- **Relayout.** The car can change the content rectangle mid-session. SYNC 4 sends
  `UPDATE_UI_CONFIG` with new insets a second or two in. `ProjectionPipeline.relayout`
  swaps the layout, sets the bitrate to the new rectangle and asks for a keyframe.
  `DashboardRenderer.fitMap` resizes the map framebuffer and quad on the same frame.
  Before that fix, the map kept its start-up size. The chrome punched a wider hole, and a
  black strip fixed to the screen showed past the map's edge; panning or zooming never
  moved it, because it was not part of the map. The report's `map_engine=… resizes=N`
  counts these.

**Touch.** Car touches arrive already mapped to frame pixels (see
[protocol.md](protocol.md)), so hit testing uses the layout directly.

- **Press and release.** Every button acts on press and release on the **same target**.
  A slide off, a cancel, or a drag that ends on a button is not a press. The pressed
  target is lit.
- **Hit areas.** Targets are square even when drawn round, and a margin apart, so a
  finger at arm's length can hit the corner of a round bubble without reaching the next
  one.
- **Ownership.** A gesture belongs to whatever it came down on until the last finger
  lifts. The open keypad claims presses first. A finger on a card or button over the map
  is never a pan. Lists (favourites, notifications) use `TouchList` (`FlexTile.kt`): moving
  more than a fifth of a row turns the gesture into a scroll for good.

### Minimum text size

**Where:** `TextFloor.kt` (the steps), `TextSize.kt` (the sizes), `TextDrawing.kt` (the one place a
paint is given one), `WeatherSpace.kt`.

No text is smaller than a share of the content rectangle's height. The driver picks the share
on the phone:

| Step | Share | At 480 lines | At 1080 |
| --- | --- | --- | --- |
| Standard (default) | 1/36 | 13.3 px | 30 px |
| Large | 1/30 | 16 px | 36 px |
| Larger | 1/26 | 18.5 px | 41.5 px |

- **A floor, not a scale.** Only text designed smaller than the step is raised to it. Everything
  else is as it was.
- **Nothing moves.** Panes, tiles, rows and buttons are the same boxes at every step. What changes
  is inside them: raised lines are spaced apart where they would meet (`TextSize.Scale.stack`).
- **Too wide at the floor:** text that shrinks to fit stops at the floor. Then a short form is used
  where there is one (the trip panel's time drops "arrive ·" and, if it must, AM/PM; End route,
  Hang up and Couldn't resume go on two lines), else the text ends in "…".
- **Too tall at the floor:** a list shows fewer, taller rows. A card of three places shows two at
  every step at 480 lines, and at 1080 in a tile of the usual height
  (`DashboardLayout.poiPlacesShown`).
- **The weather view** (`WeatherSpace`) keeps its temperature at the designed size. The lines raised
  under it first close up. Then the place goes on one line, and the condition and the feels-like
  line share one, cut where it is too long. After those the rain line goes, the temperature
  shrinks, and last the hours go. Only the short tile beside a strip of media gets that far, at Large
  and Larger, and the rain line alone at 1080 lines and Larger, with an alert over an old reading's
  long place. Fewer hours are shown where a raised one is too wide.
- **Exempt, and nothing else** (`ExemptText`): the map's credit, the traffic provider's credit, and
  SPEED and LIMIT on the US sign, whose number is not exempt. Labels on the map itself are the map
  engine's and are not covered, nor are the phone's own screens.

A drawing asks `layout.text` for a size and gives it to the paint with `Paint.use` or
`Paint.shrink`. A `TextSize` can be made no other way, and the build fails on a drawing that sets
`textSize` itself.

Verified: host tests. `DashboardTextTest` runs this drawing code on stand-ins for
`android.graphics` in every arrangement, at three displays, on both sides and at every step: every
text is at the floor, inside its tile and clear of the others. `WeatherTextTest` holds the weather
view's temperature to its designed size and its hours to being there. `TextFloorTest` covers the model.
The stand-ins measure in Roboto's widths; a phone with another system font is not covered. The
`settings` lab run picks each step while projecting ([verification.md](verification.md)). Not yet
seen on the truck.

### Settings changed while projecting

**Where:** `LiveDisplay.kt`, `ProjectionService.displayChanged`, `Dashboard.displayChanged`.

The settings screen hands each saved change to the running dashboard as a `DisplayChange`,
which holds only what changed. Nothing reconnects, and neither the encoder nor the map
restarts. A lab attempt keeps the speed unit and map side of its extras until those are
changed on the screen. The demo scene takes none of it.

- **From the next frame:** speed unit, clock, marker colour, the limit badge and tint, and
  the over-limit margin, whose number stays when the unit changes. Every distance on
  show changes with the unit, a place card's too. A question the voice assistant has
  already asked stays as it was said.
- **Not under a finger:** the map's side, the lane row and the minimum text size, which move the
  layout or change how many rows a card has, wait for the lift, and what has just moved takes no press at first ([Panes](#panes)). The arrangement,
  the map's position, zoom and orientation stay. A later relayout keeps the new side.
- **Map zoom:** under [Map pane](#map-pane), "Adaptive zoom".
- **Day/night:** the same as pressing ☀/☾, but not counted as a press. The phone's row
  follows ☀/☾ too.

Verified: host tests (`LiveDisplayTest`), and the emulator lab's `settings` script at 726x480
([verification.md](verification.md)). Not yet on the truck.

## Panes

**Where:** `PaneRules`, `PaneSettings` and `PressGuard` in `DashboardPanes.kt` (pure);
`Dashboard.settle`; the settings are in [phone-app.md](phone-app.md#settings).

`PaneRules.arrange` takes the settings and what there is to show, and returns an
`Arrangement`: the map's share, the media pane's shape and what each tile holds, with no
pixels in it. `DashboardLayout` places it. `Dashboard.settle` asks again at the start of
every frame and of every press, and swaps the layout when the answer differs. Panes change
in one step: nothing is animated, and a frame on which nothing changed costs one comparison.

### What the tiles hold

*Left tile* and *Right tile* each take Favorites and trip, Notifications, Weather, Drive
details, or Nothing.

- **The same choice in both** is shown once, across the row.
- **Nothing** gives its room to the other tile. Nothing in both gives the media pane the side.
- **The trip panel is always shown while a route exists**, because End route is the only way
  to cancel from the car. It takes the Favorites tile. With none chosen it takes the left
  tile, and what was there moves to the right one if that is free.
- **A tapped notification's card** opens in the tile its list is in, never in another.
- **Other cards** (a POI card, the tapped weather view, a weather alert, and a call that is not on
  the pop-up) need no tile of their own. One takes a tile that is showing nothing if there is
  one, else the right tile, and never the trip panel's. The tile is back when the card has been
  dealt with. On a stacked side a card has half the height, for its buttons: the other tile
  gives way to it, or during a route the media pane does.

### What the panes do by themselves

Each has a switch on the phone, all on to begin with. Off, that part of the dashboard stays
as it was before there were any.

- **Shrink the media pane when idle.** After 5 s with nothing playing or paused, the media
  pane becomes a strip one header tall: the most recently used player, Resume and the expand
  button. The tiles get the rest. The 5 s keep a gap between tracks from moving anything.
  Playing or pausing something brings the pane back at once.
- **Hide empty tiles.** Favorites with none saved and Notifications with none to show (or
  paused by Ⓟ) give their place to the other tile. With both empty, the media pane has the
  whole side, and while idle it keeps its list of players there, four rows of it.
- **Larger map on a route.** One step: a third becomes half, half becomes two
  thirds, and two thirds stays. It goes back when the route ends.
- **Call pop-up.** See [Calls and the keypad](#calls-and-the-keypad).

While the call pop-up, the keypad or the voice panel is open, the map has at most half, so
their keys and buttons keep their size.

### Expanded by the driver

Three panes have an expand mark, two arrows apart; the same place, with the arrows together,
puts the pane back.

| Pane | Where to press | What it shows |
| --- | --- | --- |
| Map | a bubble above **+** | the map over everything under the header, with its bubbles, the turn card and the speed limit; nothing of the trip panel |
| Media | the cover art, or the strip's or the narrow pane's right | larger art, title, artist, album and player, and two rows of player apps, which scroll; while idle, the players alone |
| Favorites or trip | the label strip, or the trip's figures along the top | larger rows of places, five at once; or the trip's figures and the next four maneuvers, each with its instruction |

- **One at a time**, and it stays until it is put back. It is not saved: a session starts in
  the normal view.
- **A card or a call that arrives** is shown in the normal view, and the expanded pane is back
  when it has been dealt with. Expanding a pane while a card is up puts it over the card; a
  second call is a new card, and so is one that arrives while the expand button is held.
- **While the call pop-up, the keypad or the voice panel is open** nothing expands, and the
  map's bubble for it is not drawn.
- **Notifications and Weather do not expand**, and neither does the list of players while the
  media pane is idle at its usual size: its rows are targets from edge to edge.

### Nothing moves under a finger

- **While a finger is on the glass** the layout does not change, whatever arrives. It changes
  on the next frame after the last finger lifts. When the car takes the screen or gives
  it back, a gesture in flight is cancelled (`Dashboard.cancelTouch`), because its lift may
  never come.
- **For 300 ms after a target appears or moves** (`PressGuard`) it takes no press, so a press
  aimed at what was there before does nothing. All of that gesture is dropped, so it does not
  pan the map either. Each part of the screen is timed by itself: what did not move is pressed
  at any time.
- A route that starts under a finger on a favourite, or a call under one on a notification,
  still cancels that press, as they did before.

The report counts `dashboard_pane_changes`, `dashboard_presses_held`,
`dashboard_expand_presses` and the pop-up's openings, and says which panes were chosen.

### Drive details

**Where:** `DriveDetails.kt`. The tile shows five figures, each a dash where there is no
reading:

- **Time** and **Distance** since this session began, added up from the speed. Only moving
  time counts (0.5 m/s and over), and a silence of more than 10 s adds nothing. A reading is a
  message in which the speed or the position changed: frames, and messages that only repeat the
  last speed, add nothing. The phone's speed counts once the car's has been silent for 10 s.
- **Average**, over the moving time.
- **Altitude** from the car, in steps of 10 ft or 5 m. **The scale is a reading of one
  value**: the truck once sent 11490, taken as hundredths of a metre
  ([references.md](references.md)). A height no road has is a dash. It needs checking against
  a known height on a drive.
- **Gear**, by the car's own code; one this build does not know is a dash.

Verified: host tests (`PaneLayoutTest`, `DashboardPanesTest`, `DriveDetailsTest`,
`AppSettingsTest`), and still frames of the real drawing code rendered on a desktop at
726x480 and 1920x1080, below. **Nothing in this section has been seen in the emulator lab, on
a phone or on the truck**, including whether the 300 ms and 5 s feel right.

![Each map share and the panes that move by themselves, at 726x480 in an 800x480 frame; the
map is a stand-in](images/panes/automatic-726x480.png)

![Calls, expanded panes and drive details at 726x480; the map is a stand-in](images/panes/calls-expanded-726x480.png)

## Header

**Where:** `DashboardDrawing.drawHeader`, `DashboardLayout.header*`.

Left to right: **clock**, **speed**, then the **compass**: a needle, the compass point and
the bearing, as in `NE 30°`. The compass, heading and bearing always stay, because they
are the quick check on the map's arrow.

Right to left: **battery**, **signal**, **☀/☾**, **Ⓟ**, then the **weather** item while
*Show weather* is on, then the **Home Assistant** button while it is set up and on. The
middle of the header stays empty; the turn moved to the turn card.

- **Home Assistant button.** `DashboardLayout.homeAssistant*`, `HomeAssistantClient`. A
  header-height square a margin left of the weather item, or of Ⓟ while weather is off,
  wherever the clock, speed and bearing still fit beside it (1080p and 800x480). Where they
  would not (726x480), it is a bubble in the map pane's bottom row, right of recentre,
  instead; the choice is fixed per layout so it never moves mid-drive (James, 28 October
  2026). A tap calls the saved service once; the button shows an accent ring while
  sending, then green with a tick or red with a cross for 4 s. `HomeAssistantTest`.

- **Clock.** Setting *Clock*, `ClockFormat`: 24-hour, the default, or 12-hour. The 12-hour
  header clock is written `6:40`, with no AM/PM. The time now is never ambiguous, and
  726x480 with the weather item leaves only about 5 px spare after `23:59`, the speed and
  the bearing; `WeatherTest` fails if anything widens it. The trip panel's arrival time
  draws a small `PM`. The same setting formats weather hours, alert end times and the
  phone's route line.
- **Speed.** Setting *Speed unit*, mph (default) or km/h. A missing speed is drawn as
  `— mph`, so it reads as "no reading" rather than a failed drawing.
- **Over the limit.** While the road being driven has a known speed limit and
  *Show speed limit* is on, the speed and its unit turn the palette's `warning` colour when
  the speed is over it by more than the setting *Over-limit margin* (`SpeedLimitMargin`): 0,
  5 or 10 in the speed unit, or 5%, 10% (default) or 15% of the limit. The whole numbers on
  screen are compared: at 10%, 71 in a 65 is not tinted and 72 is. There is no smoothing, so the colour can switch back and forth right at the
  threshold. With no limit or no speed reading there is no tint, and nothing in the header
  ever moves or changes size for it. The tint does not need the badge on the map: it goes on
  while a faster-route offer hides the badge.
- **Speed and bearing sources.** Each is taken independently:
  - **Speed:** the car's `car_speed`, else its `gps_speed`, each only at a validated
    scale; otherwise the phone's.
  - **Bearing:** the car's, when its scale validated; otherwise the phone's.

  Ford's bearing arrives as degrees × 1e6, and that scale is confirmed on a drive.
  [protocol.md](protocol.md) covers sensor scales.
- **Signal** (`PhoneStatus`, `SimSignal`). Four bars for the primary SIM, which is the
  default data subscription. Beside them goes the network type (`5G`, `LTE`, …), or `wifi`.
  Under the bars there is one row of four dots per extra SIM, up to 3. Unlit bars and dots
  are drawn faint, so four bars always read as a scale. A SIM with no service is a row of
  hollow rings; a missing row means no such SIM. This needs the optional
  `READ_PHONE_STATE` permission.
- **Battery.** The glyph fills with the level, with a bolt while charging, then the
  percentage. At 15% or less, and not charging, it turns the warning colour.
- **Ⓟ: notification pause.** Thin and grey while notifications may show. Bold and in the
  accent colour while paused, because a pause left on is the mistake worth seeing. Saved
  across sessions. It does not hide calls or weather alerts, and does not touch the phone's
  Do Not Disturb.
- **☀/☾: day/night.** See [Day and night](#day-and-night).
- **Diagnostics line.** Setting *Diagnostics*, off by default. A small second line:
  - `gear` (Ford sends Park as 101, Drive 100, Reverse 102);
  - the car's own `driving=` and `night=` words;
  - `sats used/visible`;
  - `scale inferred` when a shown value rests on an unconfirmed divisor;
  - `src vehicle|phone|none`, the position source.

  With the line off, the main line moves to the header's middle.

Verified: the header has been on the truck since the dashboard became the default. The
multi-SIM dots, the battery crossing 15% and real network types have been seen only in
host tests and the emulator, which shows `wifi`. The 12-hour clock is host-tested only.

## Day and night

**Where:** `DayNightMode` in `DisplayChoices.kt`, `Dashboard.resolveNight`,
`DashboardPalette.kt`, `MapEngine.setNight`, map themes in
`app/src/main/resources/assets/oaa/dashboard-{dark,light}.xml`.

- **The setting.** *Day/night* is Automatic (default), Day or Night. Tapping ☀/☾ on the
  dashboard cycles Automatic → Day → Night → Automatic and saves the result. The icon
  shows the palette in use, with a small accent "A" while Automatic chose it.
- **Automatic** follows the car's `NIGHT_DATA is_night` **every time it changes**.
  `Dashboard.restriction` counts only `true` or `false` as a night signal. A `-` (a
  driving status arriving alone) is not day.
- **Before the car says anything,** Automatic draws the palette the last session
  ended in (`last_resolved_night`), else night. Guessing day used to theme the map day and
  then reload every tile for night a moment later. The service also hands any night
  signal already held to the pipeline before it starts.
- **One value for both.** `resolveNight` sets the chrome palette and the map theme alike,
  so they never disagree.
- **The Ford's "always night" was a pin.** Every recorded SYNC 4 session sent
  `is_night=true` once, even at noon. That was the truck's display pinned to dark mode,
  not SYNC behaviour, so Automatic is right to follow the flag. Whether SYNC sends a second
  `NIGHT_DATA` at dusk is still unseen; it needs a drive with the display unpinned.
- **Palettes** (`DashboardPalette.DAY`, `NIGHT`). They have the same roles, and host tests
  hold both to contrast rules (4.5:1 for text). Day is light grey, not white: in sunlight a
  dark screen is a mirror, but nothing should be paper-bright beside the map. Its accent
  and warning colours are darker than night's so they still read on light tiles. Answer
  green and Decline red are separate roles in each palette.
- **Map themes.** Both are original work against VTM's rendertheme schema; no VTM theme is
  vendored. They share the same rule tree and differ only in colour, and `MapThemeTest`
  checks this.
  - **Night:** navy ground `#151a2b`.
  - **Day:** warm light grey ground `#e9e7e1`.
  - **Day route casing:** the route's cyan is weak on the day ground, so a dark teal
    casing is drawn under it with the day theme only.
  - **Fallback:** a theme that fails to parse falls back to VTM's NEWTRON for that theme
    alone.
- **The switch.**
  - **Cost.** A theme change drops every tile. Each theme is parsed once and kept.
    `MapEngine` holds the old picture until the visible tiles have reloaded, capped at
    1.5 s, so no half-drawn map is shown. VTM's loader pause costs about 100 ms on the
    scene thread per switch.
  - **Interrupted reads.** Pausing interrupts loader threads, and an interrupted
    `FileChannel` read closes that channel for good. `MapLoaderInterrupts` reopens the
    data source before that loader's next tile.

Verified: on the truck, Automatic has only ever seen the pinned "night". Real day/night
switching, the switch timings, and the day palette in sunlight are lab-only (emulator,
1920x1080, `daynight` script).

## Media pane

**Where:** `MediaDrawing.kt`, `MediaBoxes` in `PaneGeometry.kt`; `MediaControl.kt`,
`MediaPlayers.kt`, `Player.kt`.

The media pane takes the whole top row of the side. A quarter of a half made the
transport buttons smaller than a fingertip.

- **Its shapes** (`MediaForm`): full; a strip while idle; compact, text over buttons with no
  art, on a stacked side with two tiles; the whole side when neither tile has anything to
  show; and expanded by the driver. See [Panes](#panes).
- **Now playing.** Cover art at the left, capped at a third of the pane's width. Title,
  artist, and the album with the player app's name, truncated with an ellipsis. Then three
  transport buttons: previous, play/pause, next.
  - **Buttons** go through `AudioManager.dispatchMediaKeyEvent` to whatever is playing.
    That needs no permission and always works.
  - **Reading** what plays needs the notification-listener grant
    (`MediaAccessService`); without it the car is told a stopped, empty state rather
    than a guess. What is published on the car's `media_info` channel, and the
    wheel buttons, are covered in [protocol.md](protocol.md) and
    [audio-and-speech.md](audio-and-speech.md).
  - **Progress** sits between the artist and the buttons: elapsed time, a bar, and the
    track's length, from the session's position and `METADATA_KEY_DURATION`. The phone
    polls once a second and the dashboard carries the position forward between polls
    while playing, so the clock ticks rather than jumps. It is left out when the player
    gives no length (live radio and streams). Not a touch target; the car's
    rewind and fast-forward already seek. The report counts frames drawn with it, never
    the track or the position.
  - **Cover art** is copied and scaled to at most 512 px when the track changes, because
    the framework may recycle its own bitmap mid-frame. It is drawn on the dashboard only,
    never sent on `media_info`: the art field is unbounded, and Ford's limit is unknown.
- **Idle** (nothing playing or paused with a session). The pane lists up to two **player
  apps**, each row a **Resume** target: for good with *Shrink the media pane when idle* off,
  else for the 5 s before it becomes a strip with the first of them. The expanded pane lists
  them all, in the same order.
  - **Sources:** apps with a live media session, and apps exporting a
    `MediaBrowserService` that have a launcher activity. The launcher requirement drops
    system services such as Bluetooth.
  - **Order:** by real use; packages seen playing are remembered in app-private
    preferences.
  - **Resume** plays a live session, or uses Android's media resumption
    (`EXTRA_RECENT`) for a killed app. The row greys with "Starting…" while it waits, or
    shows "Couldn't resume" for 4 s.
  - **Excluded:** Telecom's `HeadsetMediaButton` session, which has no playback state. It
    used to show as "Phone Calls" during every call.
  - **Without notification access** a small line says more players could be listed.

Verified: transport buttons and the now-playing text are verified on the truck, with
Spotify. Real cover art and Resume have been exercised only in the emulator, with a lab
player app. The progress row is host-tested only, not yet seen on a phone or car.

## Favourites tile and trip panel

**Where:** `DashboardDrawing.drawFavorites`, `drawTrip`; `Favorites.kt`, `Favorite.kt`.

- **Favourites.** The tile lists saved places, three rows at a time at half share, scrolling;
  as many more as fit where it is taller, and two on a stacked side.
  - **Why three rows:** a row is pressed from the driver's seat, so fewer and bigger rows
    beat more and smaller ones. Even so, each is about 50 px tall at 480-line displays,
    the smallest target on the dashboard.
  - **Tap a row** to route there.
  - **Recent destination:** the place last set as a destination that is not a favourite sits
    on top, with a drawn history icon. Only that one is listed, and it is never added to the
    saved list. The phone's Home screen lists the last five.
  - **Empty:** the tile shows "No favorites yet / Add them on the phone", sized to fit.
  - **Editing:** the list is edited on the phone and reaches a running dashboard live.
- **Trip panel.** While a route exists, the panel takes this tile's place, and has one even
  where no tile was given to favourites ([Panes](#panes)). The favourites
  keep their scroll position underneath. It shows:
  - the arrival time, large, from the clock plus the route's remaining time, rounded to
    the minute;
  - the time and distance remaining, with "+7 min traffic" when traffic is in the figure;
  - the next two maneuvers after the current one, each an icon and a distance; none where a
    stacked side is too short for them, and more when the panel is expanded;
  - a bottom row, a media button tall, of three buttons a margin apart:
    - **End route**, the widest (62x95 at 726x480, 161x205 at 1080p), with "End" over
      "route" in bold, which reads larger on two lines than on one now that it shares the
      row (17 px at 726x480 rather than 10).
    - **Routes**, a road forking into two arrows, lit while open. See below.
    - **The voice toggle**, a speaker glyph, slashed when off. A warning mark shows when
      speech cannot happen now (no engine, or no A2DP output). What it switches:
      [audio-and-speech.md](audio-and-speech.md).

    Routes and the toggle are each two sevenths of the row (41x95 at 726x480, 107x205 at
    1080p), narrower than tall, so End route stays the biggest target (James, 25 November
    2026).

  While re-routing, or with no fix yet on the route, the figures are dashes rather than
  stale numbers.
- **Routes** shows the other ways to the destination and lets one be taken. A press:
  - zooms the map out of following to frame the rest of the route, the car and every
    other route, under the turn card (`MapControl.fit`, as the traffic offer frames its two
    routes), and frames them again as they arrive;
  - asks for the other routes (`LiveAlternatives.ask`): those already on the map at once,
    else a look now, whether or not *Show other routes on the map* is on;
  - puts what it found in place of the two later maneuvers: "Finding routes…", "Tap a time
    to take it", or "No other routes".

  Each other route is the usual grey line with its "+N min" bubble; tapping a bubble takes
  that route. Routes closes, and the map goes back to the car at its old zoom, on that
  tap, a second press, recentre, Take on a traffic offer, a new route (a re-route), or the
  route ending. A map the driver has panned or zoomed is left where they put it. With the
  setting off, the bubbles go again when Routes closes.
- **End route is never hidden while a route exists.** It is the only way to cancel from
  the car, and the fix for a mistaken tap, so no undo banner exists. Arrival ends the
  route by itself 30 s after "You have arrived".

What a route does, arrival, recents and favourites storage: [navigation.md](navigation.md).

Verified: the tile and panel are host-tested and rendered in the lab. Tapping a favourite
and End route have not been recorded on the truck.

## Flex tile

**Where:** `FlexRules` and `FlexSource` in `FlexTile.kt`; `DashboardDrawing.drawTile`.

The flex tile is whichever tile a card has taken ([Panes](#panes)): the right one unless the
left has nothing to show or the trip is on the right. The highest-priority source that has
something to say wins, and the label follows what is shown:

| Priority | Source | Label |
| --- | --- | --- |
| 1 | A call, in any phase; with the call pop-up on, once it is minimised | incoming call / calling / call / **Muted** / on hold / call ended |
| 2 | A POI card (tapped marker, or search ahead) | gas, food, shop, places, gas ahead… |
| 3 | The weather view, opened from the header | weather |
| 4 | A weather alert at or above the chosen level, not dismissed | weather alert |
| 5 | A tapped notification's card, in its list's tile only | notifications |
| 6 | What the tile was given on the phone. Notifications says "No notifications" or "Notifications paused" where *Hide empty tiles* is off | its own |

- **What wins.** A call outranks everything, because a missed call costs more than a
  missed message. Ⓟ hides neither calls nor alerts: it pauses notifications, not safety
  information.
- **A call closes any open POI card or weather view, and they do not come back.**
- **One tapped view at a time.** Opening the weather view closes the POI card, and the
  reverse.
- **A notification's card gives way to all four sources above it**, and does not come back
  after them.
- **Auto-close.** An untouched POI card closes after 60 s, an untouched weather view after
  30 s, and a notification's card 30 s after its notification has been read. A tile given to
  Weather is not a card: it shows the same view for good, and while it is on the screen tapping
  the header's item opens no second one. While something covers that tile, the item opens the
  card as usual.
- **The trip panel never displaces the flex tile.** During a route, one tile is the trip
  and the other is whatever is happening.

### Notifications

**Where:** `NotificationFeed.kt`, `NotificationCard.kt`, `MediaAccessService.kt`.

*Notifications on the dashboard* is off by default, and off means the listener reads
nothing.

- **Which ones:** only alerting notifications. Not ongoing, silent, minimum-importance,
  group summaries, media, calls, this app's own, or apps the driver excluded.
- **How they are held:** in memory for the session, newest first, never written or logged.
- **What a row shows:** two rows show at once. Each has the sender or title, large, and
  "App · text", small. Who and which app is what a glance needs; the rest is for reading
  aloud.
- **Tap a row** to have the notification read aloud. The row flashes for 800 ms and stays
  lit while it is spoken ([audio-and-speech.md](audio-and-speech.md)). Its card opens over
  the list whether or not anything is spoken.
- **Removed on the phone** means removed from the tile.
- **Un-pausing Ⓟ** re-reads the phone's shade, so nothing that arrived during the pause is
  lost.

**The card** (`NotificationCard`) shows the sender or title, the app's name, and the row's
own text wrapped over the lines above the buttons (two at every size). Nothing more is
fetched or kept than the row holds. An update changes what the open card says and offers,
not how long it stays.

- **Back** returns to the list. The row stays and a read goes on.
- **Dismiss** takes the row away and stops its read. The phone is not touched: the
  notification stays in the shade, unread, and none of its actions is fired.
- **Reply** starts the voice assistant at "What's your reply to <sender>?"
  ([audio-and-speech.md](audio-and-speech.md)). It is drawn only while it would work: *Voice
  input* on, a speech model chosen, *Reply to messages by voice* on and usable, and a reply
  action held for this notification (`FlexRules.canReply`; the service checks the settings
  every second).
- **A tap on the rest of the card** stops the read of its notification. With nothing being
  read it does nothing.
- **It closes** 30 s after the read ends, however it ended, or 30 s after the tap when
  nothing was read; with any of the three buttons; when its notification leaves the list;
  with Ⓟ; and when something above it takes the tile.

**A dismissed notification** stays hidden for the session, through a pause and any re-read
of the shade, and "reply" by voice does not find it. It comes back as a new row when an
update makes the phone alert again: default importance or higher, and without
`FLAG_ONLY_ALERT_ONCE`. `NotificationRules.alertsAgain` reads that from the notification
itself and not from when it last sounded, so a message that arrives while the phone is on
Do Not Disturb brings it back too. A messenger may leave a conversation's alert to its
group's summary (`GROUP_ALERT_SUMMARY`; Telegram does once two chats are waiting). That one
comes back when the summary is posted, alerting, within 5 s of the update, whichever came
first (`GroupAlerts.kt`). An alert from before the dismissal does not count. Its
siblings, posted again to alert only once, stay hidden, and so does an update with no
alerting summary, which is how AndroidX marks a silent one.

During a pause nothing is read, so the re-read after it applies the same rule to each
notification's last post alone. If a messenger alerted for a dismissed chat and then posted
it again silently within that pause, as Telegram does when another chat gets a message, that
chat stays hidden.

The dismissed list is keys only, in memory, and is forgotten when the session ends or
notifications are turned off; one removed on the phone is dropped from it. What matches an
update to its group's summary (key, group and post time) is held apart from it, in memory,
and goes after 5 s, checked every second. *Notifications on the dashboard* is checked every
second of the session: turned off on the phone, it closes the card and empties the list
at once.

The report counts cards opened (`dashboard_notification_cards`), closed by the timeout and by
Back, dismissals, replies started from a card, and dismissed notifications that came back
(`notifications_dismissed_returned`). Never whose, or from which app.

### Calls and the keypad

**Where:** `CallControl.kt`, `CallCompanionService.kt`, `CallState.kt`.

*Call controls* is off by default. Two routes are chosen per session:

- **Telecom (full controls).** A no-UI `InCallService`, declared disabled in the manifest.
  - **Enabled** only while the setting is on and HeadLink is connected to the car. Disabled at
    session end, and again at launch in case a crash left it on.
  - **Binding.** Telecom binds a third-party no-UI in-call service only with
    `MANAGE_ONGOING_CALLS`. `CALL_COMPANION_APP` stopped working in Android 11. The
    app-op is granted once over adb:
    `adb shell appops set --user 0 com.jw6ventures.headlink MANAGE_ONGOING_CALLS allow`.
    The app-op alone is what Telecom honours.
  - **What it adds:** answer, decline, hang up, **mute** (state read back from Telecom, so
    a mute pressed on the phone shows too) and **keypad tones**.
- **Call notification (fallback).** Without the app-op, the dialer's `CallStyle`
  notification actions give answer, decline and hang up only. This route also covers a
  call already ringing before the companion is bound.

**The pop-up.** With *Call pop-up* on, a call opens over the side beside the map, whatever is
expanded: what kind of call it is and **Minimise** along the top, the caller large, the running
time once connected, and the same buttons as below at several times the size. Hang up has the
whole width.

- **Minimise** goes back to the normal view with the call as a card on a tile, for the rest of
  that call. The card's mark, or a press anywhere on it but its buttons, opens the pop-up again.
- **A new call**, ringing during another one included, opens it afresh.
- **It closes** when the call ends.
- **Off**, a call is the card it was before there was a pop-up.

On the tile:

- **Ringing:** the caller, then **Answer** (green) and **Decline** (red), each half the
  tile and full height: the biggest targets the tile can give. The words are drawn on
  them too.
- **Connected:** the caller and a running duration, over **Mute**, **Keypad** and
  **Hang up**. Mute is lit while muted, and the tile label reads "Muted", because a
  forgotten mute is the common mistake. A button that cannot work on this route is not
  drawn.
- **The keypad** pops up over the whole side beside the map, the call pop-up included; inside the tile the keys would be
  too small. It has 1–9, *, 0, #, an echo strip, and Close.
  - **Tones:** a tone starts on press and stops on release, so a held key is a held tone.
  - **Closing:** it closes itself when the call can no longer take tones.
  - **Digits** are often PINs. They are drawn in the echo strip and held nowhere else. Key
    presses are not even written to the event log.
- **Where actions run:** the service carries out every action on the main thread, never
  from the render thread.

Verified: emulator only, with the lab player app's calls, on both routes. What SYNC shows
over the dashboard when the phone is also paired for calls is unknown.

## Weather

**Where:** `Weather.kt` (model, parser, rules, words; pure), `WeatherFeed.kt` (read loop;
pure), `WeatherProvider.kt` (ContentResolver, notifier receiver, `object Weather`),
`WeatherDisplay.kt`, `WeatherDrawing.kt`.

**Source: Breezy Weather's content provider.** HeadLink has no `INTERNET` permission, so
weather has to come from another app on the phone.

- **Why not the Gadgetbridge broadcast:** it has no alerts and anyone can forge it.
- **Why not Breezy's sharing library:** it is JitPack-only and brings kotlinx.serialization.
- **What is read:** the provider (`org.breezyweather.provider.weather`, guarded by
  `org.breezyweather.READ_PROVIDER`) returns gzipped JSON. HeadLink reads it with the same
  streaming JSON reader as the traffic feed, capped at 4 MB inflated.
- **Refusals.** It refuses a provider owned by any package but `org.breezyweather`; a
  debug build of HeadLink also accepts `org.breezyweather.debug`, for the lab. It also
  refuses provider major versions other than 0.
- **No refresh requests.** Breezy offers no way to ask for a refresh, so HeadLink shows
  how old the reading is instead.

**When it reads:** only while connected to the car and *Show weather* is on. It reads
when a session starts, on Breezy's update-notifier broadcast (a cue with no data in it, so a
forged one costs only an extra read), and every 15 min as a backstop. Reads run one at a
time off the main thread. The reading is held in memory only and dropped at session end.
A failed read keeps the last good reading, so its age still shows. A refusal drops it.

**Which place:** Breezy's current-position location, else the one nearest the car's (or
phone's) fix, else the first. Location ids are never saved; Breezy says they can change.

**Staleness is shown, not hidden.** Every view carries a place line, such as
"Waco · 40 min ago":

- older than **3 h**, the line leads with "old" and the item is dimmed;
- a place more than **50 km** from the fix says how far, as in
  "old · 62 km away · Waco · 4 h ago";
- the flags lead, so a line too long for the tile loses the place or the age, never the
  warning.

**On the dashboard** (*Show weather* is off by default):

- **Header item:** a drawn condition glyph and the temperature, `78°F`. Moon variants
  are used at night.
  - **Width:** fixed at 2.2 headers, so the clock and speed never move. The unit letter
    is dropped (`78°`) only if it does not fit.
  - **No reading:** a dimmed `—`.
  - **Alert in force:** a warning mark in the alert's colour.
  - **Units:** Breezy's own, never converted.
- **Weather view:** tap the header item to open it in the flex tile, or give it a tile of its
  own on the phone. A tile too short for the hours leaves them out. During a call the tap
  is counted and does nothing. It shows:
  - now: glyph, temperature, condition, "Feels 84°" when it differs by 3° or more, and
    today's high and low;
  - the next 4 hours, with rain chance from 20%;
  - an alert strip if any alert is active, whatever its severity;
  - the place line.

  With no reading it shows why, for example "Permission not granted", so a tap always
  says something.
- **Alert card:** shown for an active alert at or above *Alerts shown from* (Minor,
  Moderate, **Severe** default, Extreme). It has the alert's colour bar, the headline in
  up to three lines, "until 21:45" and "+1 more". Tapping dismisses that alert for the
  session. An upgraded alert, which arrives under a new id, shows again. The description
  and instructions are never read.
- **Speaking alerts:** *Speak weather alerts* (on by default) speaks the headline once per
  alert, only while the trip panel's voice toggle is on
  ([audio-and-speech.md](audio-and-speech.md)).

Setup, the settings card and the permission prompt: [phone-app.md](phone-app.md). Getting
Breezy set up: [data.md](data.md).

Verified: host tests (`WeatherTest`), and the emulator against a stand-in Breezy
(`tools/breezy-standin`, never to be installed on a phone). **The field names follow
Breezy's source and have not been checked against a real blob from the Pixel.** Use the
debug extra `--ez lab_weather_capture true` to capture one. Not seen on the truck.

## Map pane

**Where:** `MapControl.kt` (camera and gestures, pure), `MapEngine.kt`,
`DashboardDrawing.drawMapOverlay`, `PoiMarkers.kt`, `PoiMarkerArt.kt`. Map data, routes,
traffic colours and alternatives: [navigation.md](navigation.md).

- **Gestures.**
  - **One-finger drag** pans and stops following. Panning starts only after 24 px of
    travel, so a pinch's wobble does not drop the car.
  - **Two fingers** pinch to zoom and twist to rotate. Pinch works on SYNC 4.
  - **A still press of 800 ms** picks the place under the finger as a destination. That
    is longer than Android's long press on purpose: a tap lingering over a bump must not
    set a route.
  - **Range.** Zoom runs from about level 16 by default, between level 4 (all of Texas)
    and 19.
- **Adaptive zoom** (`AdaptiveZoom.kt`, `MapControl.adapt`). While following, the zoom
  follows speed: street detail in town, a wider view on the highway. Setting *Map zoom*,
  on by default; a dashboard built without saved settings (host tests, lab runs) has it
  off, so the fixed level 16 they were written against stays.
  - **Bands** are fixed, in mph: under 20, 20 to 40, 40 to 55, over 55. Each one's level
    is a setting, 12 to 18; the defaults are 17, 16, 15 and 14 (about 500 m to 4 km
    across a pane). A speed must be 2 mph past a band's edge to cross it, so a steady
    40 mph does not flick between two.
  - **Waits.** A faster band must hold 3 s before the map zooms out, a slower one 6 s
    before it zooms in, so a red light does not pump the map. Accelerating through
    several bands waits once. A lost speed holds the band on show. Both are settings.
  - **Glide.** A change eases over 1.5 s (a setting; 0 jumps), evenly in zoom levels, so
    out reads as fast as in.
  - **Speed** is `Dashboard.guidanceSpeed`, the same as the spoken prompts use: the car's
    own, else the phone's. It is never reported; the band changes are counted.
  - **The driver wins.** A pinch or + or − holds the zoom where it was put until recentre
    is pressed. A panned map, the offer's two-route view and Routes' overview are left alone.
  - **Changed on the phone while projecting** (`AdaptiveZoom.change`). A new level for the band
    on show is glided to at once, without a wait. New waits and a new glide count from the next
    change of band. Switched on, the speed picks a band at once, as when a session starts.
    Switched off, the map stays at the level on show and no
    longer follows the speed; the next session starts at the fixed level. The driver still
    wins: a held zoom stays where it was put until recentre, and then the new settings hold.
- **Floating bubbles.** Each is an eighth of the pane:
  - bottom-left: **recentre**, and the **compass** above it, which flips north-up and
    heading-up. The orientation is saved. While Voice input is on, the **mic bubble**
    sits a margin above the compass (see "Voice assistant" below).
  - bottom-right: **+** above **−**, above the attribution. Zooming does not stop
    following, but holds adaptive zoom until recentre.
  - above **+**: the map's **expand** button ([Panes](#panes)).
  - The top of the pane is kept for the turn card.
- **Heading-up** holds the last heading when the bearing drops out. Spinning the map at a
  junction, where it is being read, is worse than being a few degrees stale.
- **Car marker.** A dot, which becomes an arrow along the bearing above 5 mph and goes
  back to a dot below 4 mph.
  - **Colour:** setting *Marker colour*, one of seven fixed colours, each with a rim that
    shows on both themes. Blue is the default. A free colour picker could choose a colour
    with no workable rim.
  - **Position:** the marker sits at the pane's centre while following; once panned, it
    moves to wherever the car is on screen.
- **Position source.** The car's own fix is used when it has one: it needs no Android
  location permission. The phone's fix is the fallback. The map pane follows whichever
  wins.
- **Turn card.** During a route, a plate across the top fifth of the pane shows:
  - the maneuver icon, drawn from the same maneuver value the instrument cluster is sent;
  - the distance, large;
  - the street, or the instruction if the map names no street;
  - in place of these, `Rerouting…` or `You have arrived`.

  Near a maneuver whose lanes the map has, the card grows by a **lane row** (below).

  It is drawn even with no map installed. While it shows, the followed car sits half a
  card lower, in the middle of the uncovered map. When a faster route is offered, the card
  divides (`OfferLayout`).
  - **Layout.** Side by side is the default (`defaultOfferLayout`). At 726x480 it takes
    99 px of the pane against stacked's 143, and gives Take and Keep 91x44 against 67x47.
    It costs the street name and a smaller icon. Stacked keeps the turn exactly as it is.
  - **Framing.** The map frames both routes below the card (`MapControl.fit`). It measures
    in the rotation on show and zooms out only, never in. Any drag, pinch, twist, zoom or
    compass press hands the map back to the driver. Take, Keep or recentre returns it to
    following at the old zoom.
- **Lane row** (`LaneDrawing`, `DashboardLayout.laneCell`). Under the icon, distance and street,
  which stay as they were, one cell for each lane of the road, from the left. The card grows by
  half its height for it. Which lanes, and how near the maneuver they show, is in
  [navigation.md](navigation.md#lane-guidance).
  - **Drawing.** A lane the route uses has its arrow in the accent colour; the other lanes are dimmed.
    A lane with several directions has all its arrows, and only the one the route takes is in the
    accent. The app draws the arrows itself.
  - **What moves.** Whatever sits under the card goes down with it: the speed limit badge, the POI
    buttons, the followed car and a framed route. Where a row of POI buttons would then reach
    the bottom-left bubbles, under an offer, it starts one bubble further right; on a third-width
    map at 1080p, too narrow for that, they stand two abreast with the third below. On a third-width map at
    1080p the badge is drawn smaller, to stay clear of the expand button. With no lane row
    everything is where it was.
  - **Minimum size.** The cells share the row and shrink with the number of lanes, to no less than
    60% of the row's height (`LANE_MIN_WIDTH_PERCENT`): 24 px at 726x480 and 800x480, 55 px at
    1080p. That is from renders of 2 to 10 lanes: at 24 px a lane with two arrows still reads as
    two. With more lanes than fit there is no row and the card keeps its normal height. The most
    that fit:

    | Map share | 726x480 | 800x480 | 1920x1080 |
    | --- | --- | --- | --- |
    | third | 8 | 9 | 9 |
    | half | 13 | 14 | 15 |
    | two thirds | 16 | 16 | 16 |
    | third, during an offer | 3 | 3 | 3 |
    | half, side-by-side offer | 5 | 5 | 5 |
    | two thirds, side-by-side offer | 7 | 7 | 8 |

    16 is the most a route holds. A stacked offer at half and two thirds takes as many as no offer.
  - **During a faster-route offer** the row is in the turn's own part of the divided card, in both
    layouts, and Take and Keep keep their size.
  - **Under a finger.** The card waits to grow or shrink until the finger lifts, like the panes. A
    faster-route offer that comes while a row is up waits too, and is put up with the layout made
    for it. With no row an offer is put up at once.
    If the maneuver is passed under the finger, its row stays, empty, until the lift.
  - **Setting:** *Show lane guidance*, on by default. Off removes the
    row and nothing else; the cluster has its own switch.
- **Speed limit** (`SpeedLimitSign`, `SpeedLimitDrawing`). With a route or without, a
  badge in the pane's top-right corner shows the limit of the road being driven, under the
  turn card when there is one.
  - **Shape** follows the *Speed unit*: in mph the US sign, a white plate with a thin black
    border a margin inside its edge and SPEED, LIMIT and the number under each other in
    black; in km/h a white disc with a red ring, holding the number alone. A sign keeps its
    own colours by day and by night.
  - **Number:** as signed when the sign is in the driver's unit, else converted and rounded
    to the nearest whole one.
  - **Size:** one and a half map bubbles tall, 55x66 px in mph at 726x480. The words are about
    10 px tall there, and exempt from the [minimum text size](#minimum-text-size): they give the
    sign its look, and the number is what is read.
  - **During a faster-route offer** there is no badge, in either unit and either offer layout.
    Bubbles, pins and touches are then as if it had never been there, and it is back on the
    frame after the offer goes. The header's tint goes on meanwhile.
  - **Not a control:** a touch on it is a touch on the map, and never on a place's marker
    hidden under it.
  - **Moving bubbles keep clear:** a "+N min" bubble or a voice pin that the map would put
    under the badge is drawn, and pressed, at the nearest place clear of the badge, the
    buttons and every other bubble (`BubblePlacement`). With no such place it is left out for
    that frame.
  - **Hidden** where the map has no limit for the road and, when no route is being followed,
    while the app is not sure which road the car is on or has had no new position for
    10 s. It stays while the car says it stands, as at a red light. Where the limit comes from is in
    [navigation.md](navigation.md#speed-limits).
  - **Settings:** *Show speed limit*, on by default, removes both the badge and the header's
    tint when off, and ends the lookup of the road's limit (`RoadLimits`). Back on, a new lookup
    starts, so with no route the badge is back once the app is sure of the road again.
    *Over-limit margin* counts from the next frame.
- **Lines on the map** (`MapEngine`, `TrafficLines`):
  - **Route:** cyan `#22C7F0`, 9 px at 240 dpi. The day theme adds a `#0B4F6C` casing
    4 px wider underneath.
  - **Traffic on the route ahead:** amber `#F59A00` for slow, red `#F2362B` for queuing,
    and closures dashed `#7A0A0A` on `#F4EFEA`. Each has a near-black edge. At most 8
    pieces are drawn, and a piece is re-cut every 50 m the car moves along it.
  - **Live alternatives:** grey on a darker edge, under the route.
- **POI buttons** (Gas, Food, Shop). They are round bubbles holding each kind's marker
  icon, in the left column from the top of the pane, or below the turn card. Where the
  column would reach the compass, they sit in a row instead.
  - **State:** off at every session start, never saved.
  - **Markers:** a lit button shows that kind's markers from OsmAnd maps. They are
    two-thirds of a bubble across, drawn under the street labels, at most 25 per kind
    nearest the centre.
  - **Colours:** violet `#D500F9`, orange `#FF6D00` and green `#00B050`, chosen away from
    both themes, the route cyan and the accents.
  - **Tapping a marker** opens its card in the flex tile with Go and Close. A pile under
    the finger lists up to three places, as many as have room for both their lines
    ([Minimum text size](#minimum-text-size)): two at 480 lines.
  - **During a route,** a button press searches ahead along the route, and the card
    offers **Add stop**.

  [navigation.md](navigation.md) covers both searches.
- **Attribution.** `© OpenStreetMap contributors (ODbL)` sits on its own plate in the
  bottom-right whenever map data is drawn, as the licence requires. `Traffic © HERE`
  appears whenever traffic is drawn, is counted in the time, or shaped the route, even
  with no map. It sits on its own line above the ODbL credit, ending a margin short of
  the − bubble. At 726x480 the two credits together are wider than the room between the
  corner stacks, so they cannot share a line.
- **Theme lessons** (in the theme files):
  - **Order.** VTM assigns draw levels in file order, so every casing is declared before
    every carriageway. Declaring a road's casing and surface together scars every junction.
  - **Toll tags.** Toll rules match `yes|true` and its exact complement. (Until 0.12 the
    Mapsforge writer stored `toll=yes` as `tl_yes`, and toll highways vanished until the
    rules matched it; OsmAnd tiles pass the tag through unchanged, so that value is gone.)
  - **DPI.** `CanvasAdapter.dpi` is 240, not 320. VTM drops a street label wider than its
    way, and at 320 most residential streets lost their names.
  - **Label priority.** Street labels outrank place and water names.

Verified:

- **Truck:** the map, pinch, the turn card, and guidance on the cluster.
- **Never seen on the truck:** the resize fix, the POI buttons and markers, the
  divided offer card, adaptive zoom, the lane row, and the speed limit badge and tint. Whether the badge
  reads at arm's length on the Ford screen needs a drive.
- **Lab and host tests only:** the zoom buttons pressed through the lab receiver, and
  marker colours.

## Voice assistant

**Where:** `Dashboard.kt` (`VoiceButton`, `VoicePanelView`, `VoicePinView`,
`Dashboard.voicePanel`, `takeVoicePress`, `DashboardLayout.voiceBubble`, `voicePanel*`,
`voicePin`), `DashboardDrawing.drawVoiceBubble`, `drawVoicePanel`, `drawVoicePins`. The
conversation itself, the parts and the privacy rules: [audio-and-speech.md](audio-and-speech.md),
"The voice assistant".

- **Mic bubble.** A bubble like the others, holding a microphone drawn from strokes, at
  the top of the bottom-left stack, a margin above the compass. Gas, Food and Shop stop a
  margin above it. It is not along the pane's bottom edge beside recentre or the Home
  Assistant bubble: at Ford's 726x480 a third bubble there reaches the traffic credit.
  - **Shown** only while Voice input is on.
  - **Lit** (accent fill, microphone in the on-action colour) while a conversation is
    open, so the driver can see the assistant is listening or waiting.
  - **A tap** starts a conversation, ends listening early, or skips a question being
    said, the same as the steering wheel's voice key. The press is taken by the service
    through `takeVoicePress`, once.
- **Conversation panel.** Over the same side as the keypad (the media pane and both
  tiles), so the map and its pins stay in view beside it. Top to bottom:
  - the **title** ("What can I do?", "Which one?", "Send to <name>?");
  - the **status** in the accent: "Getting ready…", "Listening…", "One moment…";
  - the **body**: a message wrapped to four lines, or the **pick list**, at most 5 rows
    of a label and a second line (a contact's number kinds, a place's detail and
    distance);
  - the **buttons**: the primary in the accent (Send, Go or Done) when the step has one,
    then Cancel.

  A tap on a row picks it, the primary confirms or ends listening, and Cancel ends the
  conversation silently. A press and release must land on the same row or button. The
  panel closes 2 s after the last thing said.
- **Numbered pins.** When a destination search finds several places, each is a numbered
  pin ("1" to "5", matching the rows); one found place is one pin. They are the live
  alternatives' plates, filled with the accent and numbered in the on-action colour so
  they stand apart from a "+6 min". A tap on a pin picks it, like its row; a pin off the
  pane is not drawn and takes no press. New pins frame the map on them alone, without
  the car, so a town far away is shown on its own; `MapControl.fit` never zooms in,
  so one pin only re-centres. When the pins go, the map goes back as Routes' close does.
- **Privacy.** The panel's words are drawn and never logged. `report()` adds
  `dashboard_voice_presses`, `dashboard_voice_panel_taps`, `dashboard_voice_pin_taps` and
  `dashboard_voice_pins_max` (the most pins drawn on the pane in one frame): counts only.

Verified: `DashboardVoiceTest` (the bubble's fit and press, the panel's own taps, a pin
acting as its row, and the report's counts, at 726x480, 800x480 and 1920x1080 with the
map on either side) and the emulator lab (`tools/emulator-lab.sh assistant`, see
[verification.md](verification.md)). Not yet seen on the truck.
