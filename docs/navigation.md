# Navigation

HeadLink draws its own map on the car screen, routes offline on the phone, follows the
vehicle along the route, re-routes when it leaves it, and sends turn-by-turn to the
truck's instrument cluster. Everything here works offline except live traffic, which is
opt-in. The map and routing data are the operator's own OsmAnd `.obf` maps, read in place;
how to point the app at them is in [data.md](data.md).

This doc covers the map data, routing, guidance and the cluster. How the map pane, turn
card, trip panel and tiles look on the car screen is in [dashboard.md](dashboard.md).
Spoken turn prompts and announcements are in [audio-and-speech.md](audio-and-speech.md).

Code is in `app/src/main/kotlin/com/jw6ventures/headlink/` unless a path says otherwise.

**One privacy rule runs through all of it** (spec.md §10). A destination, its label,
coordinates, route geometry, road names and the cluster's instruction text never go into
the saved report or the event log. Reports carry counts, durations, choices and the
*source* of a destination (`send`, `favorite`, …), nothing more. The lab checks this by
grepping reports for marker strings.

| Part | Main files |
| --- | --- |
| Map | `MapEngine.kt`, `MapAssets.kt`, `MapLoaderInterrupts.kt`, `ObfMapSource.kt`, `ObfMapTiles.kt`, `app/src/main/resources/assets/oaa/dashboard-{dark,light}.xml` |
| Routing | `vendor/osmand/`, `OsmAndRouter.kt`, `Routes.kt` (`RouteRequest`, `Route`, `RouteEngine`, `RoutePlanner`), `Routing.kt`, `RouteOptions.kt` |
| Destinations | `DestinationParser.kt`, `DestinationActivity.kt`, `Navigation.kt`, `NavigationStore.kt`, `Favorite.kt`, `Favorites.kt`, `Recents.kt`, `RecentsCard.kt` |
| Guidance | `Guide.kt`, `RouteFollower.kt`, `Maneuvers.kt`, `TurnCommand.kt` |
| Cluster | `core/aap-session/src/navigation.rs`, `core/aap-session/src/projection.rs`, `NativeBridge.submitGuidance` |
| Preview, alternatives | `PreviewActivity.kt`, `RoutePreview.kt`, `LiveAlternatives.kt` |
| Live traffic | `Traffic*.kt` |
| OsmAnd maps | `Obf*.kt`, `AddressQuery.kt`, `AddressSearch.kt` and its parts (below), `SearchEngine.kt`, `PhoneSearch.kt`, `PoiMarkers.kt`, `SearchAhead.kt`, `AheadSearcher.kt` |

## Maps

**What.** The map is drawn by VTM 0.25.0 (`org.mapsforge:vtm*`, pinned from Maven Central
and checksummed in `gradle/verification-metadata.xml`; 0.25.0 is the last release there,
and newer ones are on JitPack only) from the OsmAnd `.obf` maps in the chosen folder,
through `ObfMapSource` ([Drawing the map from OsmAnd
maps](#drawing-the-map-from-osmand-maps)). `MapEngine` renders it into its own off-screen
framebuffer on the scene thread, and the dashboard composites that under its chrome. No
VTM source is changed: the glue is a `Map` subclass (`MapEngine.PaneMap`), an asset
adapter and the three renderer hooks driven by hand. With no maps folder chosen the
report's `map_engine` line says `error=no OsmAnd maps folder chosen` and the pane shows
the "no map data" background.

**Several maps at once.** Every map in the folder is drawn as one; a way in two
neighbouring regions' files is drawn once. Nothing switches when a drive crosses from one
region to the next.

**History.** Until 0.12 the map could also come from Mapsforge `.map` files imported into
the app (`MapData`, drawn through VTM's `MultiMapFileTileSource`), and from 0.9 that was
the fallback when no OsmAnd map had map data. The Mapsforge source, its import, header
check and `MapReadGuard` were removed in 0.12.

**Theme.** The map uses the project's own themes, `dashboard-dark.xml` (night) and
`dashboard-light.xml` (day), loaded through `StreamRenderTheme`. A theme that fails to parse
falls back to VTM's NEWTRON rather than a blank pane. Which theme is in force is the
dashboard's day/night choice ([dashboard.md](dashboard.md)). Rules that matter when
editing a theme:

- **Order is draw level.** VTM gives each instruction a level from its position in the
  file. Each theme is two passes over the same match tree: every casing, then every
  surface, with rail and paths below and labels above. Casing and surface declared
  together put a trunk's casing over a residential street's surface and scar every
  junction.
- **Check the data's real tag values.** Before writing a rule on a tag value, check what
  the source actually emits, and write a split as `v="a|b"` plus `v="-|a|b"` so every
  value lands in exactly one branch. A branch that matches nothing fails silently. (The
  Mapsforge writer stored `toll=yes` as `tl_yes`, and until the rules matched it every
  toll road in Texas drew no line at all. `ObfMapTiles` passes OsmAnd's values through
  unchanged, so 0.12 dropped `tl_yes` from the rules.)
- **Label size is set by `CanvasAdapter.dpi`** (240, `MapEngine.TARGET_DPI`). It scales
  fonts and line widths together. VTM drops a path label wider than its way
  (`LabelPlacement`), so a larger dpi (320 was tried) strips the names off most suburban
  streets. Labels carry explicit priorities, lower wins, with street names above place and
  water names.

**VTM traps that fail silently** (empty pane or missing chrome, no error). Each was found
by the emulator lab, never by a build or host test:

- VTM's jars carry their shaders and themes as classpath resources, not Android assets.
  `MapAssets` reads them through the classloader and must prefix `assets/`;
  `MapEngine.start` checks for `assets/shaders/base_shader.glsl` first.
- Never close a tile source after opening it to validate: the layer reads through it.
- VTM owns global GL state. Blend, depth, stencil, cull and scissor are set again every
  frame, and vertex-attribute enables are saved and restored around compositing.
- `Map.setTheme` throws on a map with no vector layer. `MapEngine` records whether a tile
  source was installed and skips theming without one, so a first run with no map data
  projects a "no map data" pane instead of crashing.
- **A failed block read became an empty tile** with Mapsforge files: VTM's
  `MapFile.processBlocks` logged a warning and the tile completed as `SUCCESS`, cached and
  never retried, which `MapReadGuard` turned into a retry until 0.12. `ObfMapSource` fails
  a tile with no reader open itself, so VTM asks for it again.
- **A theme switch can kill a tile loader.** VTM pauses loaders with
  `Thread.interrupt()`, and an interrupt mid-read closes the loader's `FileChannel` for
  good. `MapLoaderInterrupts` clears a stale interrupt before each query and gives an
  interrupted loader a fresh data source.
- **A Mapsforge file full of zeros read as an empty map with no warning** (history, before
  0.12): the tell was a route line on a blank pane and the report's
  `routing_named_roads=0/N`, back when street names were read from the map file. A
  zero-filled `.obf` is rejected for lacking a version field.

**Verified:** on the truck daily (map follows the vehicle), drawn from Mapsforge; the
OsmAnd-drawn map is not yet recorded on the truck. Toll-road rendering was
checked against VTM's own rule matcher; the day theme and `MapLoaderInterrupts` in the lab.

## Routing

**What.** OsmAnd's own router (OsmAnd-java, vendored in `vendor/osmand/`) over the `.obf`
maps in the chosen folder, through `OsmAndRouter`; details in [Routing on OsmAnd
maps](#routing-on-osmand-maps). There is no other engine and no setting to pick one.

**History: BRouter (P6.3 to 0.11).** Routing started as BRouter 1.7.10, vendored as
source in `vendor/brouter/` with its `car-vario.brf` profile, over operator-supplied
`.rd5` tiles. It was chosen as pure Java with no transitive dependencies and the smallest
data of the candidates (GraphHopper, Valhalla and OSRM were rejected), and vendored
because it publishes no Maven artifact. OsmAnd routing arrived in 0.8, became the default
in 0.9, and in 0.12 BRouter, its tiles, `RoutingData` and the import and drop-folder paths
were removed, along with BRouter's own traps (the profile cache keyed on a hash sum, long
trips failing "error re-tracking track" above 90 km/h, the 500-link island check). The
BRouter measurements below are kept where they explain a number still in use.

**The thread.** `RoutePlanner` runs every search on one daemon thread, `aap-route`. A
newer request terminates the running search instead of queueing behind it, and every
request is answered once. The ceiling is 300 s per search (`RoutePlanner.MAX_RUNNING_MS`,
five times BRouter's old 60 s default). `RoutePlanner.explore` runs background searches
(alternatives, search ahead) only while no route request waits, and any request stops
them. The thread runs at nice 4: behind the render and encoder threads at 0, but short of
`THREAD_PRIORITY_BACKGROUND`, which moves a thread into Android's background group and its
little cores.

**Speed: time CPU work on a release build only.** On the Pixel a 94 km route took 24 s in
the debuggable APK and 0.8 s in release (BRouter); ART runs debuggable code largely
unoptimised. Thread priority made no difference. Emulator lab timings (always debug) say
nothing about speed. `tools/android-build.sh` writes `app-release-debugsigned.apk`, which
installs over a debug build and keeps app data.

### Coverage refusal

Before any search, `OsmAndRouter` checks, on the routing thread, two points against the
routing sections of the open maps: the destination, and the via point (stop) when there is
one. The start is not checked. A point counts as covered when a box of `END_SNAP_M` round
it meets any top-level routing box, so a pin just past a map's edge that OsmAnd would snap
onto a road inside it is not refused by this check; a pass permits the search but does not
guarantee a route. Only files with routing data count, so a planet-wide basemap never
does. Without the check OsmAnd would end the route on whatever road it reached nearest, or
search to its time limit for nothing. A miss fails the request with one of three reasons:

| Reason | When | Phone text |
| --- | --- | --- |
| `NOT_COVERED` | No map covers the destination | "No OsmAnd map with roads in your maps folder covers …" (`destination_no_osmand_map`) |
| `MIRRORED` | Not covered, but its mirrored longitude is: a dropped minus sign | "did you mean −97.66843?" (`destination_mirrored`, `DestinationParser.mirroredLongitude`) |
| `STOP_NOT_COVERED` | The destination is covered but the via point (a stop) is not | `stop_no_osmand_map`, naming the stop |

**For the followed trip** (a destination set through `Navigation.set`), a coverage failure
marks the trip uncovered (`Navigation.uncovered`), is counted once per destination as a
`NO_ROUTING_DATA` refusal, and stops automatic re-routes and retries: none could succeed
until the maps change. The Home route card shows the reason's text
(`Routing.coverageText`). What the dashboard shows depends on whether a route is still
followed:

- **No route followed** (a first route that failed): the turn card says "No map covers
  this place" and the trip panel "no map here".
- **A re-route that failed** keeps the old route and its follower. On it, guidance
  continues and the dashboard shows that route's turns, not the coverage text. Off it, the
  line stays on the map but its next turn is no longer the way, so the turn card says "No
  map covers this place" instead, no prompt is spoken and the cluster is idle
  (`UpcomingTurn.stranded`) until the vehicle is back on the route.

**A standalone two-point request** (`lat,lon lat,lon`) that misses gets the reason's text
on Home only; it does not mark the held trip uncovered.

A new destination clears it. A change of maps (`Navigation.mapsChanged`) re-sends the held
destination at once, but only when the trip is held (uncovered, or only a track reaches its
destination or stop), not yet arrived, and no request is pending. A change is any listing
of the maps that finds a different set of routable files (`ObfLibrary.generation`): a
newly chosen folder, or files added, removed or replaced in the same one (the folder is
listed again when the maps are next used once the last listing is 15 s old). A refusal
answered from maps that changed while its request ran does not leave the trip held: it is
asked for again against the new maps (`Routing.stale`). With no maps folder chosen there
are no maps to cover anything, and Setup lists the folder.

### Points the maps hold but no road joins

Every point can be covered and still have no road between them: OsmAnd's Waco and Dallas
maps stop 8 km apart (32.13 and 32.20 °N), the Tyler map holding the strip between, and
Waco to Dallas failed with only the first two (2026-11-24). When OsmAnd's search runs out
of road on a leg ("Route is not found…"), the request fails with `NOT_CONNECTED`, worded
without places for the report: "no road joins all the route's points in the OsmAnd maps; a
map between them may be missing". OsmAnd does not say which leg, so neither does the app;
Home names the destination (`route_not_connected`: "No road in your OsmAnd maps joins the
start to …") and says to download the map between. It is an ordinary failure, not a held
one: `Navigation.retry` asks again as for any other.

### Track-only ends and stops

With Allow tracks off, a refused track is not loaded at all, so an end or stop on one would
be snapped to the nearest other road, possibly hundreds of metres off: the follower would
announce arrival there, or pass the stop by. When the route's start, end or nearest point
to the via point lands more than `END_SNAP_M` from the request's,
`OsmAndRouter.trackOnlyEnd` compares it with the same request searched with tracks allowed
(the hierarchy's route when there was one, else a diagnostic search); if allowing tracks
brings that point much closer, the request fails. A place with no road near it but a track
is not located by OsmAnd at all ("Start point is not located", "Intermediate point …", "End
point …"); when the same request with tracks allowed finds a route, that failure becomes
the same reason, else OsmAnd's own error stands. Checked in route order:

| Reason | Held? | What shows |
| --- | --- | --- |
| `START_BY_TRACK` | No: driving onto a road mends it, so it is retried like any failure | Home card `start_track_only` (names the start, says to drive onto a road or turn on Allow tracks); the dashboard's usual no-route wording |
| `STOP_BY_TRACK` | Yes, as for the destination (`Navigation.trackOnly`) | Turn card "Only a track goes there", trip panel "track only", Home card `stop_track_only` (names the stop and says to turn on Allow tracks) |
| `DESTINATION_BY_TRACK` | Yes (`Navigation.trackOnly`): no retries or automatic re-routes until the route options, the maps or the destination change, or the trip is cleared or restored | Turn card "Only a track goes there", trip panel "track only", Home card `destination_track_only` (names the place and says to turn on Allow tracks) |

If the diagnostic search fails or runs out of time, the refused route stands: running out
of time ends only that search, never the request; only the caller's stop does.

Coordinates are always `lat,lon`; a swapped pair is still valid numbers.

**Verified:** routing and re-routing on the phone during drives, release build, with
BRouter; for OsmAnd see [Routing on OsmAnd maps](#routing-on-osmand-maps). The coverage,
`NOT_CONNECTED` and track-only refusals are host-tested (`OsmAndRoutingTest`, Waco and
Dallas maps for `NOT_CONNECTED`).

## Route preferences

Maps tab → **Route preferences** (`RouteOptions`, stored by `AppSettings`). The road
switches are parameters of OsmAnd's car profile (`routing.xml`, unmodified), set per
request by `OsmAndRouter`. Avoid highways and Avoid toll roads make roads costly, not
closed. **Avoid unpaved roads closes them**: the profile's `avoid_unpaved` rules reject
tracks and listed unpaved surfaces and very bad smoothness (`routing.xml`), so a
destination reachable only that way can come back with no route.

| Setting | Default | OsmAnd |
| --- | --- | --- |
| Avoid highways / toll roads / unpaved roads | off | `avoid_motorway`, `avoid_toll`, `avoid_unpaved` |
| Use toll roads when | whenever faster; 5% to 50% faster or more | none; `OsmAndRouter` compares with an `avoid_toll` search (below) |
| Go around towns | off | none; `RequestRouter` prices city and town circles (below) |
| Allow tracks | off | none; off, `RequestRouter` refuses `highway=track` and `highway=road` (below) |
| Top speed | **75 mph** (121 km/h), 56 to 85 mph | `max_speed` (the car profile's own ceiling is 130 km/h, 81 mph) |
| Time adjustment | as estimated, −15% to +30% | `Route.withTimeScale` on every time |
| Learn my pace | **on** | `PaceTracker` |
| Show other routes on the map | on | `LiveAlternatives` |

**Why 75 mph** (measured with BRouter, P6, and kept for OsmAnd). `car-vario` shipped with
`vmax` 90 km/h (56 mph), which timed every untagged Texas interstate at 56 mph: Austin to
Dallas came out at 3 h 42 min against about 3 h driven. At 121 km/h it was 2 h 56 min.
OsmAnd's car profile on its own allows up to 130 km/h; the setting replaces that with its
own `max_speed`. A higher top speed also makes highways more attractive, so it changes
routes too.

**Use toll roads when** (whenever faster by default). Tolls cost money, so a toll road can
be asked to save a share of the trip's time before it is taken. When the route found
drives a `toll=yes` road or passes a `barrier=toll_booth` (what the profile's `avoid_toll`
prices), its `Route.searchCost` is put up by 100 / (100 − p) and the same request is
searched again with every such road and booth refused outright. Refused, not just
`avoid_toll`: that only lowers a toll road's priority to a tenth, which a short tolled
shortcut survives, so the comparison would have been against another toll route and the
toll road kept whatever saving was asked. The toll-free route is taken when it weighs
less: at 20%, a toll route weighed at 48 min or less beats a 60 min free
one, and at 49 min it does not. Weights, not free-flow times, are compared, so live
traffic's jams and towns gone round count in both. There is no toll-free route when the
trip starts, stops or ends on a toll road (the refused search would only start or end on
another road beside it), when no other road joins its points, or when the refused search
reaches one of them only from more than 250 m further off than the toll route; the toll
route is kept. A toll-free route that had to open a
closure never replaces one that keeps out of every closure. The toll-free search failing
for any reason (no route, out of time or memory, a map that will not read) keeps the toll
route; only the caller's stop ends the request. The route followed keeps
the raised weight, so the re-route guard and every later comparison see the same price.
A route on no toll road costs nothing more; one on a toll road costs a second search,
with the same time limit as the first. No effect while Avoid toll roads is on.

**Report.** `routing_toll_checked` (routes on a toll road compared with a toll-free one)
and `routing_toll_avoided` (those where the toll-free route was taken) in `[routing]`;
for the last route, `routing_toll_check` (`kept`, `avoided`, `no_toll_free`, `closed`,
`failed`, or `-` when no check ran) and `routing_toll_saved_percent` (how much less the
toll route weighed than the toll-free one, before the toll price). Each route's event
note ends with the same ("toll check: toll road saves 21.5%, asked 25%; toll-free route
taken", "toll-free search failed; toll road kept", and so on), and route capture writes
it as a `tolls` line. Percentages and outcomes only, no places.

**Allow tracks** (off by default). OsmAnd's car profile routes over tracks and
`highway=road` (roads of unknown class); with the switch off `RequestRouter.acceptLine`
does not load them at all. The highway hierarchy's shortcuts were built with them, so a
hierarchy route is kept only when it drives none, and searched again plainly otherwise; a
route that never goes near a track costs nothing more. A start, stop or destination that
only a track reaches is refused with its own reason rather than routed to a road well short
of it ([Track-only ends and stops](#track-only-ends-and-stops)).

**Go around towns** (off by default). OsmAnd's maps carry no per-road town class (BRouter's
`estimated_town_class`), so every city and town in the maps' address index becomes a circle
of the radius OsmAnd's own address search gives it, 10 km for a city and 4 km for a town,
and each metre of road inside costs 0.63 s (city) or 0.26 s (town) on top of its own time:
BRouter's lightest and middle town classes converted at its default top speed. Where
circles overlap a step pays its dearest one only. Towns whose circle holds the start, the
stop or the destination are driven through as usual, and only towns within 25 km of the
trip's box are read. The plain search is used whenever towns are priced. On the Austin and
Waco maps (2026-11-24, `OsmAndRoutingTest`), downtown Austin to downtown Temple went from
109.2 km and 70 min, 42.8 km of it inside the circles, to 132.4 km and 116 min with none
inside, in under a second, as BRouter's 109 to 132 km had; half those prices left 6.6 km
inside on a 146.9 km route. A map whose address index will not read is skipped.

**Learn my pace** compares, between on-route fixes, how far the route's time-to-go fell with
how much time passed. It starts at the first fix where the estimate falls (parking with a
route up does not count), skips fixes off the route or over a 30 s gap, phases in between
2 and 10 minutes of driving, and is held to 0.67–1.5. It applies to the time to the
destination, not to the next turn; a re-route keeps it and a new destination resets it.

**Learned across drives (0.11).** `PaceBook` keeps the same comparison across drives in
`learned_pace.txt` (app private files, no backup), credited per counted fix to four
buckets: all driving, the road class (highway = motorway/trunk, major = primary, minor =
secondary/tertiary, local, ramp), the class in urban/suburban/rural surroundings, and the
class in a quarter-degree grid square (about 17 by 15 miles at Austin). Surroundings come
from junctions per km over 1 km of route (OsmAnd's attached roads, not service roads or
tracks): 7 and up urban, 2.5 and up suburban, else rural. Each credit fades what a bucket
held by `exp(-s / 5 h)`. A stretch's factor starts at the time adjustment and is pulled
towards each bucket's ratio in turn, all, class, surroundings, square, each weighted 0
under 10 min of estimated driving and 1 from an hour. The route's times at that pace are
worked out once per followed route (`PaceBook.times`), and the drive's own `PaceTracker`
is measured against them, so it only carries how today differs. Learning is off with
Learn my pace off. Routes without road classes use the overall bucket only.
Routing → Forget learned pace deletes the file. The report has counts and the overall
factor (`guidance_pace_learned_*`), never squares.

A change that can alter the route recomputes the route on show from where the vehicle is
(`Navigation.optionsChanged`). The toll saving alone does not while Avoid toll roads is
on: it is kept, and counts once avoidance is turned off.

BRouter's two traps with these switches (a profile cache keyed on a hash sum that mixed up
`avoid_toll` and `avoid_motorways`, and long trips failing above 90 km/h, retried at lower
top speeds by `Router.computeStepping`) went with BRouter in 0.12.

Not offered: avoid ferries and shortest route (OsmAnd's car profile has `avoid_ferries`
and `short_way`, but neither has a switch here), turning re-routing off.

**Verified:** host tests. The 75 mph and Learn my pace defaults are not confirmed against
real drives.

## Position source

Guidance, the map and every route start follow one order:

1. **The vehicle's fix** from the head unit's sensor channel (`EVENT_VEHICLE` →
   `VehicleReading` → `Guide.onFix(…, "vehicle")`). Scales of the raw values are inferred
   by vote over many readings; see [protocol.md](protocol.md).
2. **The phone's fix** (`PhoneStatus`, GPS and network providers), only while the vehicle
   has none. It needs the location grant, which the app asks for only from Setup.

A new route's start (`Navigation.start`) is the vehicle fix while projecting, else a phone
fix no older than 120 s, else one `getCurrentLocation` request. With none, the destination
waits (`routing_destination_waiting=true`) and routes on the next vehicle fix. The sensor
channel answers before the video starts, and the session forwards a fix only when it
changes, so a parked vehicle sends one fix before any pipeline exists; it is held and
replayed when the pipeline starts, and that also wakes a waiting destination.

The direction of travel for a re-route is measured from the fixes over the last 15 m
(`Guide.HEADING_BASE_M`), not from the head unit's bearing field.

**Verified:** vehicle fixes on the truck. The phone as the guidance fix source has run only
on the emulator.

## Destinations

A destination is coordinates plus a label. Every source ends in `Navigation.set`, which
replaces any route on show and routes; coverage is checked on the routing thread
([Coverage refusal](#coverage-refusal)).

| Source | How | Report label |
| --- | --- | --- |
| Share sheet text (OsmAnd "Message", any app) | `DestinationActivity`, `ACTION_SEND text/plain` | `send` |
| `geo:` link (OsmAnd "Geo", Contacts, Calendar) | `DestinationActivity`, `ACTION_VIEW geo:` | `view` |
| The search screen's box: a point, a `geo:`, an OsmAnd link, or two points | `SearchActivity` | `typed` |
| A search result | `SearchActivity`, see [OsmAnd maps](#osmand-maps-search-and-places) | `search` |
| Long press on the projected map | `MapControl`, 800 ms within the pan slop, read at lift | `map` |
| A row of the favorites tile or of Home's Favorites card, or a favorite in the search screen | dashboard, `ConnectionActivity`, `SearchActivity` | `favorite` |
| A row of Home's Recent destinations card, or a recent in the search screen | `RecentsCard`, `SearchActivity` | `recent` |
| Go on a POI marker's card | dashboard | `map-poi` |
| Debug lab intent | `lab_route` | `lab` |

**Why shares from OsmAnd.** OsmAnd already does offline address search over maps the
driver keeps synced. Rejected: a Mapsforge `.poi` file (no house numbers), building an
address index from OSM (hundreds of MB per state plus a pipeline), and Android's
`Geocoder` (online, and usually absent on GrapheneOS). Typed address search over OsmAnd's
own files came later and complements shares.

**`DestinationParser`** (pure JVM, `DestinationTest`):

- `geo:` URIs: `q=lat,lon(label)` wins over the path; RFC 5870 parameters are skipped;
  labels are percent-decoded, stripped of control characters, capped at 200 characters.
- Share text: the first `geo:` line, else an `osmand.net/map?pin=` (or older `/go?lat=&lon=`)
  link, else exactly one bare `lat,lon` with a decimal point in both halves. The OsmAnd
  link's `#zoom/lat/lon` fragment is ignored: it is where the sender's map was looking.
- Refused, with a reason: `address-only` (`geo:0,0?q=<text>`, and `geo:lat,lon?q=<text>`,
  which Android defines as "search near"), and `no-location` (nothing readable, out of
  range, `NaN`, `0,0`). A route to a guessed address is worse than none.

`DestinationActivity` has no window (`Theme.NoDisplay`): it parses, toasts and finishes,
so the driver stays in the sharing app. The manifest adds no permission for it.

**The destination and route are saved** (`NavigationStore`, `files/navigation/current.bin`,
the preview's route format, written at version 9; saved routes and preview choices read
versions 2 to 9, and an earlier build cannot read a version 9 file): the destination, its
label and source, a chosen via point, and the route itself, plus whether traffic shaped it, its road names, exit
signs and lanes as computed. It is written off the main
thread when the route changes, deleted when the route is cleared or ends, and read when the
main process starts. The route is kept whole, not as something to recompute, because a
route set from the couch would not recompute the same from the truck; a restored route is
joined or re-routed like any other. The report says only `routing_restored=route|destination|-`.

**Verified:** shares, the `geo:` path and the saved route in the emulator. A real OsmAnd
share on the Pixel has not been recorded; the long press only in host tests (the lab
receiver cannot hold a touch).

## Favorites and recent destinations

`Favorite` (pure) and `Favorites` (preferences file `favorites`) hold up to 50 saved
places, names up to 60 characters. They are edited on the phone: add (prefilled with the
current destination), remove, drag to reorder, "Move to top". Changes reach a running
dashboard live through a `Favorites` listener in `ProjectionService`. A row press on the
dashboard's favorites tile routes there with source `favorite`.

**Setting a destination records a recent; arriving does not.** `Navigation.set`, where every
source ends, passes the destination to `Favorites.recordRecent`, whether or not a route is
found or the place is reached. Re-routes, retries, a chosen alternative, a trip restored at
process start and a refused share do not go through it, so they record nothing. The rules
are in `Recents` (pure):

- Newest first, at most five (`Recents.MAX`). A sixth drops the oldest.
- A destination within 50 m (`Favorite.SAME_PLACE_M`) of an entry replaces it and goes on top.
- A saved place is never a recent. Setting one as the destination changes nothing, and
  saving a place by any route removes the recents within 50 m of it (`Favorites.store`).
  Removing the favorite later does not bring them back.
- The name is the destination's label, else its coordinates, held to `Favorite.of`'s rules.
  A destination with no usable name is routed to and not listed.

They are kept in the `favorites` preferences file under the key `recent`, one place per line,
newest first. Builds before 0.13.11 kept one place there, the last arrived at; it reads as
the first entry.

Home's Recent destinations card lists all five ([phone-app.md](phone-app.md#recent-destinations)).
The dashboard's favorites tile gets only the newest: `Favorite.tile(saved, recent)` puts it on
top with a history icon. A tap on that row reports source `favorite`, as every row of the tile
does. The event log gets counts only ("recent destination recorded (3 kept)").

**Destinations never join the saved list by themselves.** An earlier version added every
arrival to it; the owner did not want every destination ever as a favorite. Don't bring that
back. Arrival changes neither list. It does stop `NavigationStore` saving the trip, so
unplugging during the "You have arrived" hold does not restore it next drive.

Tile drawing, scrolling and row sizes are in [dashboard.md](dashboard.md).

**Verified:** host tests, and lab renders of the tile. A row tap has not been seen to route
on the truck. The recents list and its card have not been run in the emulator or on a phone.

## Guidance

`Guide` (main thread) feeds every fix to a `RouteFollower`, publishes the next maneuver to
the cluster, the dashboard's turn card and trip panel, and the voice prompts, and re-routes.
It runs with or without a projection.

**Following** (`RouteFollower`, pure JVM). A fix is snapped to the route by flat
projection, over a window of 1 km ahead and 50 m behind while on the route, and the whole
route otherwise. Everything shown (distance and time to the next maneuver and to the
destination) derives from that one position, so the figures cannot disagree with each
other.

| State | Rule |
| --- | --- |
| `JOINING` | a new route, until a fix is within 40 m; gives up as off-route only beyond 250 m |
| `ON_ROUTE` | within 40 m (`ON_ROUTE_M`) |
| `OFF_ROUTE` | beyond 40 m for 4 s **and** 3 fixes |
| `ARRIVED` | within 30 m of the end |

The step cursor only moves forward while on the route, so GPS jitter back across a turn
just taken does not put that turn back up.

**Maneuvers.** `OsmAndRouter.command` reads each of OsmAnd's turn types as a
`TurnCommand` (the numbering saved routes store, so it never changes) with its roundabout
exit; `Maneuvers.of` maps the command to a raw `ManeuverType` value and an instruction.
The mapping is a reading of two schemas: a right-hand-traffic roundabout →
counter-clockwise roundabout (34) with its exit, a 180° U-turn → left, motorway exits →
slight off-ramps, off-route and beeline commands skipped. The follower adds the
`DESTINATION` step (39) itself, once. Times come from the route's own time at every
route point (OsmAnd's segment times), so a time to a maneuver moves with the route's speed
model, not the vehicle's momentary speed. (Until 0.12 BRouter's voice hints were read the
same way, through `btools/router/VoiceHintReader.kt`.)

**The time to the destination** is the route's time ahead, scaled by Learn my pace, plus
live traffic's delay ahead (`ArrivalTime.shown`). The pace keeps learning from the route's
own estimate, never the shown one, so a jam is not counted twice. The cluster, the trip
panel and Home all use this one figure.

**Re-routing.** Off the route, `Guide` asks `Navigation.route(reroute = true)` from the
vehicle with its heading, and the cluster says `REROUTING`. It asks again after 15 s if
still off. A new route is placed at once from the fix in hand, so the cluster goes straight
from `REROUTING` to the first maneuver. A failed re-route keeps the old route on the map; a
vehicle back on it is guided along it again. While the trip is held (no map covers it, or
only a track reaches it), no re-route can replace the route, so off it the turn card says
so instead of the old route's next turn, and nothing is spoken or counted down
([Coverage refusal](#coverage-refusal)).

**No route yet.** A start must lie near a road the car profile can use, so a destination
set off road (a field, a long private drive, a lot whose aisles are not mapped as roads)
can come back with no route. The destination is kept, and
`Navigation.retry` asks again from each fix once 10 s have passed and the vehicle has moved
50 m from where the last request started, or after 60 s wherever it is, until a route
arrives. A failed first route also drops any route still followed from an earlier
destination. Meanwhile the dashboard's turn card says `Finding route…` (computing, or
waiting for a position) or `No route yet, retrying…`, and the trip panel keeps End route;
the cluster stays idle. The report counts `routing_failures` and `routing_retries`. A
destination no map covers is different: see [Coverage refusal](#coverage-refusal); the
card says "No map covers this place" and nothing retries.

**A destination behind a gate** (history). BRouter snapped the destination to the nearest
way the car profile could use and checked, with a short search, whether that way's
network was cut off; upstream stopped that check at 500 links, so a pin on the Travis
County Expo Center (2026-10-31) stayed snapped inside a fairground's lots and failed with
"no route", until `Router.widenIslandCheck` raised it to 20,000. That code went with
BRouter in 0.12; how OsmAnd's router handles the same pin has not been checked.

**Why re-routes don't turn round.** The request's heading goes to OsmAnd as its initial
direction, and the car profile charges 300 s for setting off the other way, which
discourages a re-route after a missed turn from going back the way the vehicle came; it
does not prevent it where turning back is still cheaper. (BRouter
honoured `startDirection` only as a flat 40 s U-turn, which caused a second re-route
seconds later; until 0.12 `Router.behind` worked round it with a weighted no-go circle
behind the vehicle.)

**Via points.** A route keeps to `Navigation.via` (a chosen alternative or an added stop),
re-routes included, until the vehicle reaches it (within 50 m) or is on the route 50 m past
it (`ViaRelease.passed`). A re-route round a closure drops the via point.

**Arrival.** The cluster goes `INACTIVE` at once. "You have arrived" stays on the dashboard
for 30 s (`Guide.ARRIVAL_HOLD_MS`), then the route ends itself.

Thresholds (40 m, 4 s, 3 fixes) are reasoned, not measured; the report's
`guidance_max_on_route_offset_m` is how a drive says whether 40 m is generous.

**Verified:** on the truck: a route followed on the map and the cluster, every turn icon
sensible, and a re-route after a deliberate wrong turn (with BRouter). Arrival, the start
direction, the phone fix source and via release are lab or host only.

## Instrument cluster turn-by-turn

**What.** Maneuvers go to the truck's own instrument cluster over the `navigation` channel
(service type 10; channel 11 on Ford), as **semantic messages only**:
`NavigationState` (0x8003), `NavigationNotification` (0x8006: step, maneuver, road names)
and `NavigationNextTurnDistanceEvent` (0x8007: step distance, seconds to step and to
destination, current road). No image bytes and no arrival-time
string (the format is unrecorded and the source does not know the car's clock). The step
carries lanes only with an experimental switch on ([below](#lane-guidance)).

**What Ford advertises, and what it needs.** Ford's descriptor says
`minimum_interval_ms=400`, `type=2` (the schema calls it `NEXT_TURN_IMAGE`) and no image
dimensions. It needs no image: SYNC 4.0 draws its own icon, road name and distance
countdown from the semantic stream. `type` is kept as the integer and nothing branches on
its name; the enum is marked unverified upstream.

**The sequence** (`core/aap-session/src/projection.rs`, `navigation.rs`):

1. Open the channel during setup, opt-in and non-fatal.
2. Ask for navigation focus on the **control** channel (messages 13/14,
   `NAV_FOCUS_PROJECTED`), not on the navigation channel.
3. Treat `InstrumentClusterStart` (0x8001) as confirmation when it comes, never as a
   precondition (spec.md §8.1). **Ford never sends it**: it opens the channel in 5 ms and
   grants focus anyway. A source that waited for it sent nothing to this truck. So
   "Send even if the cluster stays silent" (`navigation_force`) is **on by default** and
   must stay on for this vehicle. The unforced path still exists for a head unit that
   announces.
4. With a route: `ACTIVE`, then a notification and a distance per update. `REROUTING`
   while re-routing (only from `ACTIVE`). `INACTIVE` on arrival or with no route; focus is
   kept so the next destination needs no new handshake.
5. At session end: `INACTIVE`, and the cluster handed back by asking for
   `NAV_FOCUS_NATIVE` (the enum has no release value).

**Timing.** The interval used is the larger of the head unit's floor and the source's own,
1000 ms by default (`navigation_interval_ms`), so on Ford the source's 1 s binds, not the
400 ms floor. One update is a notification and a distance together, and the interval is
enforced across the pair. The maneuver is restated every 5 s even if unchanged, so a
cluster that was not listening learns it. When the state returns to `ACTIVE` after a
re-route, the state goes at once but the new maneuver waits for the interval; clearing the
deadline there once broke the head unit's floor.

**Focus quirks.** Ford answers one focus request with two `PROJECTED` responses, and the
message has no `unsolicited` flag, so handling is idempotent. A `NAV_FOCUS_NATIVE` answer
is not a permanent refusal: a later grant starts the sequence. `InstrumentClusterStop`
pauses without withdrawing state. Responses after our own hand-back are ignored (the
Prodigy lab receiver echoes the request payload back, including the hand-back).

**Units** (`Units` in `navigation.rs`): imperial by default (feet under 1000 ft, then
`DISTANCE_UNIT_MILES_P1` in tenths), or metric. Tenths is a reading of a field documented
only as "one-decimal precision"; `display_text` carries the same distance as a string.
Imperial renders on the truck; metric has never been on a vehicle.

**Road names** go three ways: in the instruction ("Turn right onto Main Street"), in the
step's `road_info`, and the road being driven as `current_road` in 0x8007. Which of them
SYNC 4 draws where is unrecorded.

**Settings** (Settings tab → Instrument cluster): Turn-by-turn on the cluster (on), Cluster
distance units, Send even if the cluster stays silent (on), Send lanes to the cluster (off;
[Lane guidance](#lane-guidance)), Demonstration sequence (off;
plays a fixed six-leg script instead of the route, for checking the cluster parked). The
app writes `navigation_source=route` unless the demonstration box is ticked.

**Verified:** on the truck: the scripted sequence and a followed route, with icons that
matched the turns. Not seen: what the cluster shows when a route ends, whether `_P1` is
read as tenths, which line shows which road name, metric.

## Street names

Each stretch of the route is named by OsmAnd's router itself, from the roads the route
drives (`OsmAndRouter`): the label is the road's `name`, else its `ref` ("US 183"). A
stretch with neither stays unnamed; motorway ramps are usually unnamed in OSM.

`Route.roadStarts`/`roadNames` carry them; `Route.roadAt` gives the name at a point (live
traffic's offer reason uses it too, never HERE's descriptions). The report says
`routing_named_roads=<named>/<stretches>`.

**History.** BRouter's `lookups.dat` had no `name` tag, so until 0.12 `StreetNames` read
the names after each search from the Mapsforge files the dashboard drew, sampling the
route every 20 m past each maneuver and taking the road a majority of samples lay within
6 m of. It went with BRouter and Mapsforge.

**Verified:** host tests on a real route and map (with `StreetNames`, before 0.12), and the lab. On the truck a road name
appears on the cluster; which field it comes from is unknown.

## Speed limits

**What.** Each stretch of a route carries the signed speed limit of its road; with no route,
or off it, the limit is that of the road the vehicle is found to be on. The dashboard
shows the one being driven and tints the speed when it is exceeded
([dashboard.md](dashboard.md#map-pane)). Nothing is spoken or sent to the cluster.

**Where it comes from.** `OsmAndSpeedLimit` reads the road's own OSM tags from OsmAnd's
routing data: along a route while `OsmAndRouter` builds it, off one as the vehicle drives.

- **Which tag.** `maxspeed:motorcar` before `maxspeed`, and of either, the `:forward` or
  `:backward` one for the way the route drives the road before the one for both ways.
- **As signed.** The number and its unit are kept, not OsmAnd's metres per second. OsmAnd
  takes a mile as 1.6 km, so in its figures 75 mph and 120 km/h are the same, and 90 mph is
  the same as its marker for `maxspeed=none`.

`Route.speedLimits` holds them (`RouteLimits`), kept through scaling, `remainder` and the
saved route file. `RouteFollower` puts the current one in `NextStep.limit`, only while on the
route. A route saved by an earlier build has none until the next re-route or new
destination. The report says `routing_limited_stretches=<with a limit>/<stretches>`, never a
limit.

**With no route, or off it** (`SpeedLimitLookup`). Whenever guidance is not following the
route (`UpcomingTurn.onRoute`: no route, joining, off it, re-routing, arrived), the dashboard
shows the lookup's limit instead. On the route it is always the route's, "none" included.

- **Which roads** (`NearbyRoads`). Every road OsmAnd's car profile may drive, except
  `highway=service`, within 30 m of the fix and within 45° of the way the vehicle travels,
  by the profile's own one-way rules.
- **Being sure** (`SureLimit`). The nearest road's limit is taken only when every nearby road
  with a different limit, "none" counting as one, is at least 10 m farther; a limit already
  sure is kept down to 5 m. Roads are compared out to 40 m, so one just past the 30 m still
  counts against the nearest. Otherwise nothing is shown. Roads that share a limit never need
  telling apart.
- **Changing road.** The old limit goes at the first fix that is not sure of it. The new one
  shows once fixes spanning a second (0.9 s, for fixes that come a little early), at least
  two in a row, agree on it.
- **A road that crosses** never lends its limit, but one with a different limit that is 10 m
  nearer than the chosen road (5 m until the limit is sure) makes it uncertain: the vehicle
  has probably turned onto it.
- **The way the vehicle travels** (`TravelHeading`) is measured over 8 m driven at 3 m/s or
  more. Over a longer distance a turn is noticed too late.
- **A turn at 3.5 m/s (just under 8 mph) or more** is noticed by the last 0.9 s of driving
  alone, if that differs by more than 55° from the way before: at these speeds the 8 m can
  reach back before the corner. So after a turn of 75° to 130°, driven steadily or sped up out
  of, the new limit shows within 2 s of the first fix on the new road at one fix a second. This
  does not count while the vehicle brakes (1 m/s lost in that time) or in its first 12 m from a
  stop: its speed can lag, and the noise of a stop would pass for a turn.
- **Standing** (under 0.5 m/s by the speed spoken prompts are timed by) nothing changes, the
  way it travels or the limit shown: a standing vehicle cannot change road, but its fixes
  wander far enough to put it on the crossing street.
- **Crawling** (8 m at under 3 m/s, stops included) counts the metres driven by that same
  speed. 8 m that contradict the old way end it, and no limit shows. The new one takes 24 m
  measured from there on, since the fixes wander more over the longer time and a line from
  before a corner would cut it. So the new road's limit comes some 25 to 30 m after the turn,
  up to 45 m in stop-and-go at one fix a second. With exact positions at one fix a second
  that is 10 s at 3 m/s (7 mph), 18 s at 1.5 m/s and 26 s at 1 m/s, and the old limit goes
  after 3, 6 and 9 s. James accepted this
  for turns slower than about 8 mph (26 December 2026): the 2 s give way to being sure.
- **Losing the position.** 10 s after the last fix the limit goes. Only a position that
  differs from the last counts as a fix, because the head unit's events repeat the last
  position with every change of speed, in a tunnel too.
- **Stopped, as at a red light**, the limit stays for as long as the car's own speed
  (`car_speed`) says it stands (James, 26 December 2026), even if the head unit sends nothing
  meanwhile. The 10 s count only time the car was not known to stand, so standing pauses them
  and does not start them again: a queue through a tunnel loses the limit after 10 s of
  moving. The phone's speed and the head unit's GPS speed do not pause them. Those come with a
  position, and once that is lost their last one would stay at 0 as the car drives on. A
  speed that stays at 0 while the fixes go 30 m away is not believed.
- **Threads and memory.** One thread of its own (`aap-speed-limit`), with its own OsmAnd
  readers on the open maps, never the router's. At most one fix waits, and a newer one
  replaces it. It keeps the nine zoom 16 tiles round the vehicle, about 1.6 km across in
  Texas. It runs while a dashboard projects with *Show speed limit* on.
- **A map that will not read** costs the limit for that fix and nothing else.

The projection's part of the report has `limit_lookup_*`: fixes and the mean time between
them, those not looked up because the vehicle stood, lookups, how many showed a limit, were
unsure, found no road or failed, tiles read, and times with and without reading tiles. Never a place, a road or a limit.

**Measured** with `tools/jni-host-test/SpeedLimitReplay.java` (its header says how to run it),
which drives routes between random places and scores the lookup by the route's own limits. 40
routes each on the Austin and Dallas maps, 2,110 km, with 3 m of wandering GPS noise and a 30 s
stop before every other turn, on a desktop. The truck sends a position every 200 ms (208 in
40.8 s, `tools/lab-receiver/receiver.cpp`); a phone about once a second:

| | Austin, 200 ms | Dallas, 200 ms | Austin, 1 s | Dallas, 1 s |
| --- | --- | --- | --- | --- |
| Fixes | 287,781 | 288,701 | 57,045 | 57,299 |
| Looked up, the rest standing | 267,261 | 267,117 | 53,077 | 53,114 |
| Driving on a road with a limit in the map | 66.4% | 76.3% | 66.4% | 76.4% |
| Of those, the right limit shown | 75.6% | 78.0% | 75.3% | 78.6% |
| A wrong limit shown, more than 3 s after a change | 0.00% | 0.01% | 0.00% | 0.00% |
| A limit shown where the road has none | 0.03% | 0.04% | 0.02% | 0.04% |
| A new limit shown within 2 s of the road changing | 57.2% | 63.6% | 64.7% | 66.7% |
| Stopped: a wrong limit shown | 0.00% | 0.00% | 0.00% | 0.00% |
| Stopped: a limit shown where the road has none | 0.00% | 1.28% | 0.68% | 1.31% |
| Unsure which road, of those looked up | 15.9% | 14.8% | 16.2% | 14.6% |
| Tiles read | 7,629 | 8,488 | 7,538 | 8,398 |
| Mean time reading no tile | 0.14 ms | 0.11 ms | 0.15 ms | 0.11 ms |
| Mean time reading tiles | 5.8 ms | 5.6 ms | 6.4 ms | 5.0 ms |

The slowest lookup took 1.7 s, reading tiles with eight replays and other tests running at once. With 5 m of
noise the right limit is shown on 73% to 74%, and a wrong one on 0.06% to 0.15%, never while
stopped.

The 10 m was chosen on 20 routes in each city at one fix a second, without stops, where it
showed the right limit on 81% and 80%. Requiring only 6 m (3 m once sure) showed it on 89% and
87%, but a wrong one on 0.09% in Austin, so 10 m stands: a missing limit is safer than a wrong
one. A 15 m margin gave 74% and 67%. The changes that take longer than 2 s are mostly where the
old road or another runs on beside the new one.

**What it does not cover.**

- Roads with no `maxspeed` tag, or `none`: no limit is shown, and none is guessed from the
  road's class.
- Conditional limits (school hours, wet roads), variable limits and truck limits.
- With no speed from the head unit or the phone, a standing vehicle is told only by its fixes
  covering the 8 m slower than 3 m/s. With 5 m of noise that can fail, and the crossing road's
  limit show. Nor is a turn made at a crawl noticed.
- A stop within about 8 m after a turn, as between the carriageways of a divided road, comes
  before the turn is noticed: the old road's limit can stay until the vehicle drives on.
- Some turns at 8 mph or more take longer than 2 s to show the new limit. James chose to
  wait until it is sure (26 December 2026): sooner would mean more blinking and wrong limits. With
  exact positions, the longest of the test turns of each kind, up to 13 m/s (29 mph):

  | Turn | One fix a second | Five a second |
  | --- | --- | --- |
  | 75° to 130°, steady or speeding up | 2 s | 2.8 s |
  | 60° to 70° | 3 s | 3 s |
  | 45° to 55°, where the roads part slowly | 5 s | 5 s |
  | 90°, braking by more than 1 m/s² past the corner | 3 s | 2.6 s |
  | 90°, within about 12 m of standing | 3 s | 2.6 s |

- Turns sharper than 130° made on the spot at 8 mph or more can take longer still, since the two
  roads lie close together at first: 5 s at 135°, 6 s at 140° and 7 s at 150°, at one fix a second.
  No car turns that sharply at that speed without rounding the corner.
- GPS noise just above 8 mph. Driving straight over a junction at 3.6 m/s, the vehicle's own
  limit showed on 99.8% of fixes or more with 3 m of noise, and on 93% to 95% with 5 m, where
  the crossing road's showed on up to 0.12%. From 5 m/s it is 99% or more, and never.
- GPS noise at a crawl. Of 960 test turns for each, the old road's limit came back after it had
  gone in none with 1 m of noise, 6 with 3 m and 17 with 5 m, and was last seen 10, 16 and
  21 m past the turn. Crawling straight over a junction in a queue, the crossing road's limit
  showed in none of 800 with 3 m and 4 of 800 with 5 m. A queue also loses its own limit at
  times, until 24 m agree again.
- Driving straight over a junction some 10 m or more off the mapped line, as on a wide road
  drawn as one, the badge can blink: there the crossing road is the nearer one. With 3 m of
  GPS noise it can from about 5 m off.
- Below 0.5 m/s a vehicle counts as standing, so a turn made slower than that is not noticed.
- Off a route, a road beside others with different limits, or beside one with no tag, such as
  a motorway's slip road: often no limit there, by choice.
- A sign changed since the map was made: the limit is the map's, as of its date.

**Verified:** host tests (`SpeedLimitTest`, `SpeedLimitLookupTest`, `OsmAndRoutingTest` over
synthetic files) and the replay above. Not on the Pixel, in the lab or in the car.

## Exit signs

**What.** At a highway exit the turn card, the cluster and the voice give the exit number
and where the ramp goes: "Exit 23A: I 35 South / Waco" on the card and as the cluster's
road name, "Take exit 23A toward I 35 South / Waco" as the cluster's instruction, and
"Take exit 23A toward Interstate 35 South, Waco" spoken (just "Take exit 23A" with street
names off in the voice settings).

**Where it comes from.** `OsmAndRouter` reads the sign straight from the route's own roads
in OsmAnd's routing data, which keeps `motorway_junction` points and `destination` tags on
the ways it drives. When OsmAnd computes a route, a maneuver gets a sign only when the
route takes a ramp there: the segment it starts must be a `*_link` road. A "keep left" or
"keep right" that stays on the motorway past a junction gets no sign, since its number
would be for a road not driven.

- **The number** is the link's `junction:ref` where the map has one, else the `ref` of the
  `motorway_junction` node where the route leaves the motorway, read from either road at
  that point (OsmAnd's maps keep the node on the motorway, only some on the link too). An
  on-ramp from a surface street has no junction, so it gets words and no number.
- **The words** are the link's `destination:ref` then OsmAnd's own destination for the
  maneuver, OSM's `;` read as " / ", duplicates dropped. With neither, the link's
  `junction:name`, else the `name` of the `motorway_junction` node (read from either road
  as for the number), as an exit signed only "Main Street". OSM's `exit_to` would come
  between, but OsmAnd's maps do not keep it (no `routing_type` for it in OsmAnd's
  `rendering_types.xml`).

`Route.exitSigns` holds one `ExitSign` (or null) per maneuver, kept through scaling,
`remainder` and the saved route file. `RouteFollower` puts the sign's label in
`NextStep.onto` and its instruction in `NextStep.instruction`, so the card and cluster need
no change of their own. The phone preview's routes carry signs too. Signs are not
recomputed when a saved route is restored (`NavigationStore`), so a trip saved by an
earlier build keeps its old signs, possibly including one on a motorway keep, until the
next re-route or new destination.

**History.** Neither BRouter's `lookups.dat` nor the Mapsforge writer kept the exit's
`ref` or `destination`, so until 0.12 BRouter routes were signed afterwards by
`ExitSigns`, which matched the route against ramps read by the app's own `ObfRouteReader`
from the OsmAnd files' routing sections. Both went with BRouter. Before 0.12
`OsmAndRouter` could sign a keep that stayed on the motorway with the junction's number;
it now requires the `*_link` ramp.

**Verified:** host tests on a synthetic file built from the proto (`OsmAndRoutingTest`).
Not yet checked against a real OsmAnd file or on the truck.

## Lane guidance

**What.** Near a maneuver the turn card shows the lanes of the road being driven and which of
them the route uses ([dashboard.md](dashboard.md#map-pane)). The same lanes can go to the
cluster, off by default. Nothing is spoken, and the trip panel's later steps and the phone's
preview show none.

**Where it comes from.** `OsmAndLanes` takes the lanes OsmAnd put on the turn while
`OsmAndRouter` builds the route. Any maneuver can have them, not only exits. OsmAnd also makes
lanes up: from the number of lanes and the roads that split off where the road has no
`turn:lanes`, and by carrying on the used lanes of a turn less than 60 m before. So its lanes
are taken only where their number and directions match the `turn:lanes` tag
(`turn:lanes:forward` or `:backward` on a two-way road) of the road the vehicle arrives on.
A lane tagged `none` or left empty has nothing to compare; OsmAnd gives it the directions the
junction allows. With no tag, no match, or no lane the route uses, the maneuver has no lanes.

- **The model.** `Route.lanes` (`RouteLanes`) holds for each maneuver the lanes from the left
  to the right, or nothing. A `Lane` has one to three `LaneDirection`s and the one the route
  takes from it, if it uses the lane. At most 16 lanes. It also holds which stretches are fast
  roads, for the distance below. Both are kept through scaling, `remainder` and the saved route
  file, as exit signs are. A route saved by an earlier build has none until the next re-route or
  new destination.
- **When they show.** Within 1609 m (a mile) of the maneuver while the road being driven is a
  motorway, a trunk road or a link of either, and within 402 m (a quarter mile) on any other
  road (`RouteLanes.SHOWN_FAST_M`, `SHOWN_M`). `RouteFollower` decides, and only on the route:
  not off it, re-routing, joining it, after arriving, with no map, or where only tracks lead.
- **The report** says `routing_lane_maneuvers=<with lanes>/<maneuvers>`, never the lanes.

**On the cluster.** *Send lanes to the cluster* (`navigation_lanes`) is an experiment and off by
default. On, each `NavigationStep` whose maneuver has lanes carries one `NavigationLane` per lane
and one `NavigationLaneDirection` per direction, with `is_recommended` only on the direction the
route takes from a lane it uses. `LaneShape` has no keep, so a keep goes out as the slight turn
to that side. They go with the step whenever the maneuver has them, near or not, because the
cluster decides what it draws when; nothing is sent more often. Off, the messages are byte for
byte what they were. The report says `navigation_lanes_on=`. The demonstration sequence has no
lanes. **What Ford does with them is unverified:** it may draw them, ignore them or misbehave.

**What it does not cover.** Roads with no `turn:lanes`; how much of real driving has it has not
been measured. Lanes closed or changed since the map was made.

**Verified:** host tests: `OsmAndRoutingTest` over a synthetic file (a motorway exit, a
junction on a street, and roads with no tag, where OsmAnd made lanes up and none were taken),
and `LaneGuidanceTest`. The lab receiver, which decodes with another project's reader, read the
lanes of one fixed maneuver back as sent (`LAB_NAVIGATION_LANES=1`). Not yet checked against a
real OsmAnd file, in the emulator, or on the truck.

## Routing on OsmAnd maps

**What.** Every route, re-route, traffic re-route, alternative and phone preview is
computed by OsmAnd's own router over the `.obf` files in the OsmAnd maps folder
([OsmAnd maps](#osmand-maps-search-and-places)). It is the only router; with no maps
folder chosen nothing routes, and the Route button is disabled.

**History.** OsmAnd routing was first built behind a test switch (`route_osmand`) during
0.8 development, but no released 0.8 had it; 0.9 shipped it as the default
(`route_engine`, `osmand` or `brouter`) with BRouter as the fallback when no maps folder
was chosen, and 0.12 removed BRouter, the switch and the fallback. On startup 0.12
forgets the `route_engine`, `route_osmand`, `map_source` and `map_osmand` settings
(`AppSettings.forgetLegacy`).

**Wrong-sign destinations** and destinations outside every map are refused before the
search: see [Coverage refusal](#coverage-refusal).

**The engine.** `vendor/osmand` is OsmAnd-java's router and file reader as source, pinned
and described in its README. `OsmAndRouter` implements `RouteEngine`, which `RoutePlanner`,
`AheadSearcher`, `LiveAlternatives` and the preview call.
OsmAnd's reader takes a `RandomAccessFile`; each reader gets a `PositionalFile` reading its own
duplicate of the folder's document descriptor with `pread` (a `FileChannel` would be closed
for good by VTM's loader interrupts), kept open and keyed by name, size and
modification time, so a replaced file is reopened. Up to 0.10.1 the readers reopened the
descriptor's `/proc/self/fd` link instead. On the Pixel that open was refused (the link
reopens the file by its place in shared storage, which the app may not read), so with all
11 files listed and open (`obf_files_open=11`) every route failed "no OsmAnd maps open",
the map said "no OsmAnd map with map data" and drew from Mapsforge (`obf_tiles=0`). The
lab's files are app-private paths, which reopen fine, so the lab never showed it. The
report's `obf_reader_failures` and `obf_reader_failure_last` (exception class only) count
readers that could not open a listed file.
A route search holds the folder's files itself while it runs. In 0.10.0 a destination
shared from OsmAnd with nothing projecting and the HeadLink screen closed raced the
listing the share starts: on the Pixel (11 files through the document provider) the
search ran first, found nothing open and failed "no OsmAnd maps open" (report:
`obf_files_open=0`, `obf_closes=2`). The lab's one local file opens too fast to lose
that race, so the lab step shows the fixed build routing, not the old one failing.
The car profile is OsmAnd's `routing.xml`, unmodified; the top speed is its `max_speed`
and Avoid motorways, Avoid toll roads and Avoid unpaved roads are its own parameters.
Go around towns and Allow tracks have no counterpart in the profile; `RequestRouter`
applies them ([Route preferences](#route-preferences)). The starting bearing goes in as
OsmAnd's initial direction.

**Search mode and memory.** Every search runs in OsmAnd's COMPLEX mode: past 18 km it
first routes over the maps' base roads, then searches the detail only within 3 km of that
line. The plain NORMAL search explores every road out to the destination, and under the
phone's 256 MB heap (OsmAnd's budget is a third of it, 85 MB) it ran out of memory on
anything much past 50 km, Taylor to downtown Austin included: a traffic-priced route to
work came back as no route while BRouter found one (2026-11-13). OsmAnd's memory error
names the start and destination by coordinates; it becomes "out of routing memory", and
OsmAnd's other errors lose their coordinates, because route errors reach the report.

**Large heap.** The plain search still runs for every request the hierarchy cannot price
(live traffic, going round towns), and in a dense city it needs more than
85 MB: the Lexington lab position to Boston Common, 21 km, ran out of the budget at a
256 MB heap and routed in 4.9 s with 170 MB (2026-11-24). The app therefore asks for
`android:largeHeap="true"`, and the budget stays a third of whatever heap the phone grants
(`OsmAndRouter.memoryLimits`, at least 30 MB and at most 256 MB).

**Mixed map builds.** Each OsmAnd build of the maps (one HH edition) carries its own
highway hierarchy, and maps downloaded at different times are different builds: the Pixel
had three (Austin from September, Amarillo, Lubbock and San Angelo from October, the other
seven from July). The hierarchy is used only when one build has road data at the start,
every via and the destination (`OsmAndRouter.hierarchyCovers`). Otherwise OsmAnd picks the
newest build near the route, fails to join it to the far end, retries every nearby start
and only then falls back: Austin to San Antonio took 30 to 50 s on a desktop that way,
against 1.5 s straight to the plain search. Updating every map in OsmAnd at once puts
them back in one build.

**Traffic and future knobs.** With nothing to steer round, OsmAnd's precomputed highway
hierarchy answers in milliseconds. A request with traffic points
uses the plain search with `RequestRouter`, a `GeneralRouter` whose per-step obstacle
time is where every penalty goes: a closure makes a step impassable, and a jam adds the
metres inside its circle times its weight, in seconds per metre (`TrafficCost`, below).
Closures with no way round are opened rather than failing,
and a route whose end lands more than 250 m from the destination is treated the same way.
The plain search needs the app's large heap on dense city trips (**Large heap**, above).
A learned preferred route and other knobs are meant to be added here, as more per-step
costs, each behind its own switch. Use toll roads when is not one: it compares whole
routes ([Route preferences](#route-preferences)).

**What the route carries.** Geometry, per-point times (scaled by the time adjustment),
maneuvers from OsmAnd's turn types, road names or refs ([Street names](#street-names)),
and exit signs and lanes read straight from the route's own roads ([Exit signs](#exit-signs),
[Lane guidance](#lane-guidance)).

**Logging.** OsmAnd prints route details, including road names and coordinates, to the
console. Those switches are off, and its INFO lines are logged at FINE, which Android
drops.

**Verified:** host tests on a synthetic file built from the proto (`OsmAndRoutingTest`): the
exit with its number and signs (and an unsigned exit named by its junction), times,
closures, jams (an absurd one still weighed), opened closures, a point moved onto a major road, a
stopped search, a track check out of time leaving the found route, a stop or place only a
track reaches refused, and no maps. With `OBF_DIR`, the same test under a 256 MB
heap routes Taylor to downtown Austin with a jam, and Austin to San Antonio over two
builds. Routes across Texas over the Pixel's own maps (2026-11-13) on the host: all
found, COMPLEX matching the hierarchy's distance and time where both ran. Emulator lab
(`osmand` script, 2026-11-13): with 23 traffic points held, downtown Austin to Taylor came
back in 8 to 9 s on the debug build, 56.9 km and traffic-priced; the build from before the
fix gave up after its 300 s limit with no route. Not yet on the Pixel or in the car.

### Re-route guard

**What.** A re-route because the vehicle left the route, while it is moving (it has a
heading) and with no chosen via point to keep to, also tries the road the vehicle is
already on: after OsmAnd's own route, `RoadAhead` asks `OsmAndRouter.roadAhead` for the
point 5 km ahead along the motorway, trunk or primary road under the vehicle, and when
the route does not already pass within 20 m of it, searches again through that point.
The better of the two is followed, as a plain route: the point is not kept as a via
point, so the next re-route asks afresh. Re-routes round a closure are not guarded (the
road ahead is the closed one), nor are first routes, retries, or a destination under
10 km away.

**Which is better.** The one OsmAnd's search weighed less (`Route.searchCost`: the sum of
its segments' routing time, or for a hierarchy route the hierarchy's own whole cost, which
keeps the cost of a one-step segment OsmAnd drops where two of its chunks meet), never
the one with less free-flow time (`Route.seconds`).
Live traffic's jams, towns to go round, avoided toll roads or motorways and a toll road
that must save time are prices on the search, not time: a route made to keep to SH 130
through a 15-minute jam, or onto a toll road with tolls avoided, would win on seconds
against the very route those prices chose. A route through the point that could only be
found by opening a closure (`closuresOpened`) never replaces one that keeps out of every
closure, whatever it weighs: a route that opened closures is not re-routed round them
again (`TrafficFeed`).
Both searches carry the same settings and traffic points, and the same towns to go round:
the point ahead is no stop (`RouteRequest.viaStop` false), so a town round it is priced as
in the engine's own route, where the town round a chosen stop is not. OsmAnd searches the
two legs either side of the point separately, and when it cannot reach the point (a
closure over it) moves a leg's end to a road beside it; a route whose legs do not meet
there within 5 m is no route (`OsmAndRouter.LEGS_APART`), and the first route is kept.

**Why.** On the 13 December 2026 drive to Schertz, three re-routes along SH 130 came back
longer each time (83, 89, then 91 min), while live alternatives through a via point
offered up to 20 min less, and the one chosen saved 20 min. OsmAnd's searches are not
guaranteed to find the fastest route: COMPLEX plans over the base roads first and looks
for the detail only near that plan, the plain search's estimate of the time still to go
can overshoot, and a start just before an exit can be placed on the exit.

**How `roadAhead` walks.** From the major-road stretch within 30 m that can be driven
within 45° of the heading, it follows the stretch's own points, then at its end the
major road sharing that point that carries on within 45°, preferring the same route
number, then the same name, then the same class, then the straighter. Which way a road
may be driven is the car profile's own rule (`oneway:motorcar`, `oneway:motor_vehicle`
and the rest before `oneway`), not the map's generic one-way flag. Slip roads are not
major roads, so a motorway is followed past its exits. It stops where the road has come
round more than 90° from the vehicle's heading: the route through the point is searched
in two legs, and OsmAnd charges a leg that starts against the vehicle's heading as setting
off backwards (300 s), which would weigh the road ahead down for nothing. It gives up (no
second search) when the road ends, or comes round, before 2.5 km.

**Cost.** One extra search, only when the route leaves the road within 5 km. Its time is
held to twice the first search's, at least 30 s. Any failure after the first route (the
road's lookup or the second search failing, stopped, out of memory or throwing anything,
such as a map tile that will not read) keeps the first route.

**Report.** `routing_road_ahead_searched` and `routing_road_ahead_taken` in `[routing]`,
and each route's event note ends with what the guard did ("route already keeps to the
road ahead", "road ahead weighed 77 s less; taken instead", "road ahead only through a
closure; route kept", and so on). Counts and seconds only, no places.

**Measured** on the host over the Austin, San Antonio, Waco and Victoria maps, at
129 km/h, re-routing to Schertz from every 5 km along SH 130 (Pflugerville to
Lockhart), I-35 (Austin to New Braunfels) and MoPac, each heading as the road runs: 42
starts, with no traffic and with 300 synthetic traffic points (jams on I-35 through
Austin and US 290, 170 closures scattered near the three roads). Real traffic was not
available, so these show the searches' own behaviour, not the drive's 20 minutes. These
were measured when the guard still compared free-flow seconds; they have not been taken
again since it compares `searchCost`.

| | No traffic (hierarchy) | Traffic (COMPLEX) |
| --- | --- | --- |
| Plain NORMAL search faster than the app's | 0 of 42 | 3 of 42, by 16 to 17 s |
| NORMAL search failed (out of routing memory at a 1 GB heap) | 0 | 2, after 107 s and 161 s |
| Guard searched a second time | 4 | 4 |
| Guard took the road ahead | 1, 77 s faster | 1, 41 s faster |

The plain NORMAL search, without COMPLEX's base-road stage, was never better by more
than 17 s, took up to 40 times as long with traffic where it finished, and twice ran out of memory, so
COMPLEX stays. The guard's two wins were both routes the NORMAL search missed as well.

**OsmAnd's deviation bug.** `PrecalculatedRouteDirection.getDeviationDistance`, which
COMPLEX's second stage uses for its distance from the base-road plan, passes
`pointsX[nind]` where `pointsY[nind]` belongs. Patched, the same 84 searches gave the
same routes to the second, so the vendored source is left as OsmAnd ships it.

**Verified:** `RoadAheadTest` over a stand-in engine (taken, tie, slower, faster only in
free flow, through an opened closure, already on the road, no road, no heading, via
point, near, failed second search, lookup or search throwing, unguarded request), and
with `OBF_DIR` the point ahead on SH 130 and I-35 driven to in 4.5 to 5.6 km, nothing
from a slip road, the guarded SH 130 re-route to Schertz no slower than the plain one
(with the San Antonio map), and a re-route on SH 130 to Mustang Ridge with a jam (its
cost in the route's `searchCost`, not its time), a closure, tolls avoided and towns gone
round: the guarded route never weighed dearer than the engine's own nor through a
closure it keeps out of. With tolls avoided the route through SH 130 ahead was faster
in free flow than the engine's own (which leaves SH 130) yet weighed 487 s more, and was
not taken: the case comparing seconds got wrong. A closure over the point ahead itself
opens the closure or finds no route, never two legs either side of it; and going round
towns, a route through a point on I-35 in Round Rock weighs Round Rock in as the guard's
point, and not as a stop. `OsmAndRoutingTest` walks SyntheticObf roads whose
`oneway:motorcar` says the opposite of `oneway`. Not yet on the Pixel or in the car.

### Route capture

**What.** Diagnostics → Route → **Capture routes for replay**, off by default and saved
(`SavedSettings.routeCapture`, key `route_capture`). While on, every answered request
for the held destination appends one entry to `files/route-capture/capture.txt`
(`RouteCapture`): first route, re-routes and Navigation's automatic retries alike, and
failures as well as routes found, since a failed search is what a replay is most often
for. So even a drive on which no route is ever found leaves a trail of positions, one as
often as every ten seconds while moving; the switch's description and
[PRIVACY.md](../PRIVACY.md) say so. An
entry holds the time, who asked (`reroute`, `closure`, `retry` or the destination's
source), where the start came from (`vehicle` or `phone`), the start, heading,
destination and via point exactly as the request held them (a heading rounded across
the re-route guard's 45° would replay differently), the routing settings that shape a
route, the number of traffic points and closures, and the answer (length and time or the
failure, search time, the re-route guard's and the toll check's outcomes, the roads
driven). Past 1 MB the file
becomes `capture.old.txt` and a new one starts, so at most about 2 MB is kept.
**Export route capture** saves both, oldest first, through Android's file picker, and
says "Route capture exported" (or that it failed), never the report's words;
**Delete route capture** removes them and says so only once they are gone, or that they
could not be deleted. Saves, the export's read and the delete run in turn on one thread,
so an export holds every entry saved before it was asked for and none deleted before it.

**Cut writes.** An entry cut short by the phone stopping mid-write is dropped on reading,
never joined to the next: a file not ending in a line break is ended before anything else
is appended or it becomes `capture.old.txt`, an export ends each file it joins, and a
block is read only whole, every line known and none twice, with a route or a failure but
not both.

**Places.** The capture holds where the vehicle was, so it is its own file and is never
read into a report, the session's events or a saved report. It leaves the phone only
through Export. That is also why the switch, unlike the per-attempt options, may be
saved ([phone-app.md](phone-app.md)): it never puts a position into a report.

**No traffic.** Traffic points are made from HERE's and TomTom's data, which is held in
memory only ([Live traffic](#live-traffic-here-tomtom)), so an entry counts them and no
more. A replay is therefore without traffic: it shows what the search does from exactly
that place and heading, and the counts show whether traffic was in play.

**Replay.** `tools/jni-host-test/RouteReplay.java`, compiled with the host tests:
`java -Xmx1g -cp <test classpath> RouteReplay capture.txt <OBF_DIR>` prints, per entry,
the phone's answer, the plain search's and the guarded one's. It opens the maps in
`OBF_DIR` the phone would open from the same folder (`ObfRules.readable`, regular files
only, and `ObfRules.check`: no newer format, none cut short).

**Verified:** `RouteCaptureTest` (an entry read back as the same request, settings and
answer, headings either side of 45° and coordinates exactly; traffic points absent from
the text and counted; a cut or malformed block skipped, and an entry cut mid-line then
appended to reading back as only the later one; the file begun again past its size;
export and delete queued behind saves, a delete that leaves a file reported as failed;
every failed retry recorded while on and none while off; the replay's map selection) and
`AppSettingsTest` (off by default, stored, read back). Not yet on the Pixel.

## Drawing the map from OsmAnd maps

**What.** The map pane and the phone's route preview draw from the `.obf` files in the
OsmAnd maps folder ([OsmAnd maps](#osmand-maps-search-and-places)). With no maps folder
chosen, or no OsmAnd map with a map section, there is no source: the pane shows its "no
map data" background and the preview a note saying so (`preview_no_map`).

**History.** OsmAnd map drawing was first built behind a test switch (`map_osmand`)
during 0.8 development, unreleased; 0.9 shipped it as the default (Settings → Map →
**Draw map from OsmAnd files**, stored as `map_source`) with the Mapsforge `.map` file as
the fallback, and 0.12 removed the switch, the fallback and
Mapsforge.

**The preview.** The route preview runs in a process of its own: it holds OsmAnd's maps
open for its map while it is shown, opens the source on its worker thread, and puts the
routes back under the labels once the map is there.

**The source.** `ObfMapSource` is a VTM `TileSource` over the vendored `.obf` reader, so
the pane, its layers, labels, buildings and the day and night themes are unchanged. Each
of VTM's loader threads opens its own reader per file, because OsmAnd's reader keeps a
stream position and fills its index lazily. A loader opens its readers on its first tile,
from the files as they are then: in 0.10.3 it used the list the source saw at open, whose
descriptors the library had since closed, so every reader failed (`obf_reader_failures=22`,
`IOException`) and the map stayed blank for the session. With no reader open a tile fails,
so VTM asks for it again, and the loader asks for the files again at most every 5 s. A tile asks every file for the objects in the
tile's box at the tile's zoom; a way in two neighbouring regions' files is drawn once.
Above zoom 17 tiles are cut from zoom 17's, as VTM does for its own sources. Below a file's
lowest map level a tile reads that level (`ObfMapSource.searchZoom`): OsmAnd's regional
files hold levels 9-10, 11-12, 13-14 and 15-22 and nothing further out, so the phone's
preview, fitted to a whole route of 100 km or more, drew the routes on a bare ground. A
zoom 6 tile over the Austin region reads about 13,000
objects at level 9 in 65 ms on the host. The themes draw motorways and trunk roads from
zoom 5, primary roads from 7 and city names from 5.

**Tags** (`ObfMapTiles`). OsmAnd's map types are OSM tag and value pairs, the keys the
themes already match, so they pass through; additional types (`oneway`, `toll`) and names
(`name`, `ref`) become tags too. Points are OsmAnd's 31-bit Mercator numbers, the
projection VTM draws in, so a tile's pixels are a shift and a scale. Areas keep their
holes; ways are clipped to the tile with VTM's margin; buildings at zoom 17 and above are
kept whole in one tile, as VTM's own reader does, so extruded walls are not cut.

**Sea.** OsmAnd keeps the coast as lines. Each tile's coastline pieces are clipped,
joined and closed along the tile's edges into water and land rings, adapted from OsmAnd's
own `MapRenderRepositories.processCoastlines`; a tile with no coastline that OsmAnd's
index marks as ocean is water whole. They are tagged `natural=sea` and `natural=land`,
which both themes fill first, under everything else.

**Report.** The session report names the data `obf:N` (a count; file names say which
region the phone is in) and counts `obf_tiles` and `obf_tile_failures`.

**Not done.** The world basemap is not read; below zoom 9 the regional files' zoom 9 level
stands in for it, so a tile reads every object of that level in its box. Theme rules have
not been tuned against OsmAnd's data, which
generalises roads by zoom differently from the Mapsforge data they were first written for. Not yet timed on the phone.

**Verified:** host tests over objects built in memory (`ObfMapTilesTest`): the tile box,
a road's tags, names and pixels, an area's hole, a building kept whole, points in and out
of the tile, a coast across the tile with the sea on its right, an island, open sea, and
no source when no file has map data. Not yet drawn from a real OsmAnd file, on the phone or in
the car.

## Route preview and alternatives

**Phone preview.** Home → **Preview route and alternatives** opens `PreviewActivity`: the
route fitted to the screen with pinch, drag, + / − and "Whole route", the current route
and up to four alternatives listed with time, extra time, distance and the road each
drives furthest on ("via I 35"). **Use this route** follows the chosen one. It needs no
projection: set the route on the couch, then drive.

**Why its own process (`:preview`).** VTM keeps its settings in statics (dpi, tile size,
its "main thread", cached GL state) that `MapEngine` sets for the head unit. A phone map in
the same process would reset them under a running projection. `SourceApplication` does no
startup work in `:preview`. The processes share files only: the main process writes
`files/preview/request.bin` (route, ends, options and `Routing.token`); the preview writes
`files/preview/choice.bin`; `Routing.adopt` takes the choice only if the token still names
the route on show, so a choice made stale by a re-route is refused. Both files are
versioned, written to `.part` and renamed, and bounds-checked on read: a preview request
must be version 9 (seven option flags, then the top speed, time adjustment and toll
saving), and a choice reads versions 2 to 9.

**Corridor alternatives** (`AlternativeFinder` in `RoutePreview.kt`). The alternatives are
meant to be different ways, not variations on the best route's highway. The finder lays a
fan of points across the straight line from start to destination (35%, 50% and 65% of the
way along, 5%, 12% and 25% of its length to either side), moves each onto the nearest
motorway, trunk or primary road within about 5 km, or 9 km when there is none
(`OsmAndRouter.majorRoadNear`), and routes the ordinary best route **through** it. A
point already on a route found is skipped. A route that turns back at its point is tried
once more through its own point on the best class of road it drives off the best route,
nearest the fan point, which drops the spur and keeps the corridor. Of the routes found,
fastest first, each is offered when at least 5 km or 8% of the trip (whichever is more) is
road that neither the best route nor any route offered before it drives, it is no more
than 20 minutes or 35% slower, and its main road (the "via" the preview names it by) is
not an offered route's too; up to four. Roads shared with other routes do not count
against a route: every way out of Rockdale starts on the same road, and a 12 km corridor
of its own on a 100 km trip is offered though 88% of its points are the best route's.
That choice is the only rule: the preview lists every route the finder offers, and the car
screen's bubbles are chosen the same way with live traffic's way round (below) counted as
offered already, so a corridor must differ from it too and it counts towards the four. The
way round itself is kept whenever it leaves the route, however much of the route it
shares. "Near a route" (a fan point on one found, a point off the best route) is looked up
in a grid of each route's points, not by scanning them, and a cancelled search stops part
way through a long route, so a re-route on the same thread is not kept waiting behind it.
A road lookup or search that fails, a map tile that will not read included, costs its own
fan point and not the routes found before it. Closing the preview stops the running search,
starts none after the lookup in progress, and stops one whose engine arrives after it.

Rockdale to Schertz (maps of 2026-12-01, 80 mph, no traffic, `RoutePreviewTest`): best
135 min over SH 130, US 290 and I 35; offered MoPac (+8), SH 130 to US 183 South (+9),
SH 130 to SH 142 (+11) and US 77 to SH 304 (+19), found in 9.4 s on the host. Before
this, the finder took via points off the engine's own alternatives, each search pricing
again every road the earlier routes used: those kept off I 35 and SH 130 altogether
(US 77 and SH 21, then SH 21 and FM 908), so both offers were east of Austin and MoPac
never came up.

**Live alternatives on the car screen** (`LiveAlternatives`). While a route is followed on
the head unit (not re-routing, more than 3 km left, "Show other routes on the map" on), it
searches from a point about 45 s ahead of the vehicle (at least 400 m), first 30 s after a
route starts, then every 5 minutes. Each is a grey line with a "+N min" bubble 300 m into
the part it shares with neither the route nor another bubble's alternative, so two that
leave at one exit and part later have their bubbles apart; tapping the bubble routes
through its via point. Not shown:
more than 10 minutes longer, or a quarter of the time left when that is more. An
alternative disappears once the vehicle passes the last point it shares. Two lab lessons
behind the numbers: searched from the vehicle, alternatives split at the next junction,
which was passed before the search ended; and the router's snapped ends were never shared
nodes (BRouter), so sharing allows 50 m at the ends.

**Asked for: the trip panel's Routes** (`LiveAlternatives.ask`, layout and framing in
[dashboard.md](dashboard.md)). The driver's press shows the bubbles whatever "Show other
routes on the map" says, until Routes closes (`unask`), the route changes or the projection
ends. Bubbles already on show are the answer at once; with none, a look runs now, by the
same rules (from 45 s ahead, more than 3 km left, the same "Not shown" limits), and the
dashboard says "Finding routes…" until it is done. A look already running answers it if it
shows bubbles; one without them (a traffic look with the setting off) is followed by one
that does. The report counts `live_alternatives_asks`; the event log notes "dashboard
routes opened" and "closed", never a place.

**Verified:** preview and saved route in the emulator; live alternatives in the lab. A
bubble tap has not been seen on the truck; the preview has not run on the Pixel.

## Live traffic (HERE, TomTom)

Older code comments call this P9.

**What.** Opt-in (off by default), with the operator's own HERE or TomTom API key, or both.
While a route is followed, the app fetches flow and incidents for the route ahead (HERE
Traffic API v7, or TomTom's Orbis v2 vector flow tiles and incident details), colours the
route line ahead by congestion, adds the delay to the arrival time, re-routes round a
closure ahead, and offers a faster way round a jam. Setup is on the Maps tab → **Live
traffic** card; getting a key is in [data.md](data.md). `INTERNET` exists for this alone
(spec.md §5.2, APP10 as amended).

**Providers** (`TrafficSources`). The card's Provider is HERE, TomTom, "HERE, then TomTom"
or "TomTom, then HERE"; the first named is preferred. With two, **Combined** asks both every
refresh: flow from the first that answered (the preferred one unless it failed), incidents
and closures from both. Flow is never taken from both, because `TrafficNogos` would double
a jam's weight. **Failover** asks the second only when the first has no key, is at its
limit or fails. Each client gates itself, so a provider with no key costs no request. When
nothing answers, a failure wins over a limit, and a limit over off or no key, so the feed
retries, waits or stops accordingly.

**Why HERE.** TomTom's developer terms (clause 7) forbid "Automotive Usage", defined to
include screen replication and naming Ford Sync, and its free tier is evaluation-only.
HERE's Platform Terms 6.3a carve out a phone projecting onto a car display, and 6.4a
allows combining HERE data with other data into a route with attribution. RoadEagle/TraFF
has no US feeds, Houston TranStar covers Houston freeways only, Waze for Cities is for
governments. Before planning any other commercial traffic API, check its terms for
automotive and screen-replication clauses. TomTom is offered beside HERE because the
operator asked for it; whether their TomTom agreement allows use in the car is the
operator's call under that agreement.

**HERE's conditions, and how the design meets them:** the map credit names whose data is
shown ("Traffic © HERE", "Traffic © TomTom" or "Traffic © HERE, TomTom") whenever
traffic is drawn or shaped the route or time (6.4a); HERE data is held in memory only and
replaced by the next response, never written anywhere or committed as a fixture (6.4b,
6.4j; HERE sends no cache headers); no learning from HERE data, so Learn my pace uses the
drive's fixes only (6.4f); nothing shared with other apps (6.4h); End User Terms and
Privacy Policy linked on the card (6.2), and TomTom's legal terms and privacy policy beside
them when TomTom is chosen. Pricing: HERE gives 5,000 free transactions a month, then
$2.50 per 1,000; TomTom's free tier is 2,500 incident requests and 200,000 flow tiles a
month.

**The gate** (`TrafficClient`, `TomTomClient`, `TrafficSettings`). No socket opens unless
traffic is on **and** a key for a chosen provider is saved; `TrafficSettings.repaired()`
turns traffic off whenever no chosen provider has a key, and each provider's gate is
checked again before every request. Host tests pin that the HTTP layer is never called
otherwise. The keys live in their own preferences file (`traffic`), excluded from backup,
never shown after saving, and scrubbed from every error message; TomTom's key goes only in
the `TomTom-Api-Key` header, never in a URL. Each provider has its own monthly meters, by
UTC calendar month, and each request is counted and stored before it is sent: HERE's cap
(default 4,500), TomTom's incident-request cap (default 2,250, under its free 2,500) and
a fixed TomTom flow-tile cap of 180,000 (under its free 200,000; not on the card). Release
builds always use `https://data.traffic.hereapi.com` and `https://api.tomtom.com`; a debug
build honours a base-URL override only for `10.0.2.2`, `127.0.0.1` and `localhost` (the
lab's stand-in server, which serves both).

**What is sent.** Only while a route is followed (on it or joining, with a fix in the last
2 minutes, or any fix while projecting, because a vehicle stopped in a queue sends no new
fixes): the box around the next 30 km of the route (Look ahead: 15, 30 or 50 km), padded
2 km, cut into cells under HERE's 1° limit (`TrafficArea`), plus the key. Each provider
sees roughly where the truck is, its IP and when; not the destination or the route. Each
HERE box is two GETs, flow first, `locationReferencing=shape`, and flow with
`functionalClasses=1,2,3` (without it a response is 50 times larger, mostly side streets).
TomTom is sent the zoom-12 flow tiles covering the box (`TomTomTiles.covering`, about 15 to
40), then the box itself for incidents, split into equal cells of at most 9,000 km² each
(TomTom allows 10,000). Tiles are clipped to their own square so neighbours never repeat a
road. Gzip is asked for.

**Cadence** (`TrafficFeed`, main-thread state; fetch and match run on their own threads at
nice 4). First fetch at the first fix on a new route, then every Refresh interval (default
10 min). After a re-route the held response is laid on the new route at once; a new fetch
only if the old boxes no longer cover half the look-ahead, and no sooner than 60 s after
the last. A failure retries in 2 min (HERE 4xx: at the next refresh). The last good
response is dropped at twice the refresh interval: old traffic is worse than none.
Everything is dropped at once when the route ends or traffic is turned off.

**Parsing** (`TrafficJson`): a hand-written streaming JSON reader, not `org.json`, because
flow bodies run to megabytes and neither `org.json` nor `android.util.JsonReader` is on the
host-test classpath. Speeds are m/s. Sub-segments split one stretch into spans; a span that
omits free flow, jam factor or traversability inherits its stretch's, but never its speed
(HERE omits speed only on closed spans). Non-finite numbers are dropped. Both of HERE's
error shapes are read. TomTom's tiles are read by `TomTomTiles` (a hand-written vector-tile
decoder; each line is one direction of travel, its relative speed becoming the jam factor)
and its incidents and errors by `TomTomJson`.

**Matching** (`TrafficMatch`). The route is cut into 10 m pieces; each takes the closest
traffic stretch within 15 m **whose heading agrees within 30°**, which keeps a northbound jam
off the southbound carriageway and the frontage road. A piece with no match has no data
and is drawn in the normal route colour, never as free-flowing. Levels: slow for jam factor
4–8 (amber), queuing above 8 (red), closed (dark red stipple). Only slow and queuing count
as delay (length at the provider's speed minus the route's time; free flow adds nothing, or empty
roads showed "+1 min"). A closure ahead needs a closed run of at least 30 m. Managed or
reversible lanes beside the route are not closures of it. HERE's lines sit within a couple
of metres of OSM's mostly, but up to 20 m on some interstate stretches.

**No-go points** (`TrafficNogos`, `TrafficCost`, `OsmAndRouter`'s `RequestRouter`).
Closures become hard circles and jams weighted ones, radius 8 m, at most 150 m apart, none
within 30 m of a stretch's end (junctions), slid clear of traffic roads that cross
(overpasses), capped at 300. Because HERE's geometry can be 20 m off, closures and jams
matched to the route also get points on the route's own line, in place of the provider's own for
a jam. Every request carries them
while a response is held, including re-routes and every alternatives search. A closure
makes a step impassable; a jam adds time in proportion to the metres of the step inside
its circle, and overlapping circles add up. Traffic and town prices together charge no
step more than a day (`StepPenalty.MAX_STEP_SECONDS`), so an absurdly long or slow traffic
stretch cannot add up to a cost OsmAnd's search cannot weigh, and the dearest step is
still avoided wherever it can be. A request that finds no route with its
closures closed is tried once more with each closure passable at 300 s a point, so a
vehicle already in a closure still gets out; such a route never triggers a closure
re-route, or it would loop. A route that starts or ends inside a closure's circle with the
closures shut is another case: OsmAnd joins the trip's two ends to the road without
pricing those pieces, so a vehicle or destination in a closure is reached through it all
the same. Such a route opened nothing; it carries the closures it enters there
(`Route.endClosures`, in memory only), and only those are no reason to re-route: another
closure farther along it still re-routes. Which closures those are is judged by where each
circle lies along the route's line (`TrafficFeed.nearestAlong`), not by the route's point
nearest it, which on a long segment can be past it, inside a closure farther along.
Circles have no direction: on an undivided road a jam one way charges both.

**Weights.** A weight is seconds per metre inside the circle: a jam's points together
charge its delay times its functional class's factor (TomTom's road category mapped to
HERE's classes) to a route through all their middles, so
a point weighs its share of that ÷ 16 m. Matched to the route, a jam of several touching
runs is placed as one, and each point charges the part of the jam nearest it, each run at
its own class's factor (a queue running off a motorway onto its ramp). The same whatever
the top speed. The factor is there because OsmAnd does not choose by seconds alone: its
car profile weighs a road by length ÷ (speed × priority), the priority 1.1 on a motorway,
0.65 on its ramps, 0.9–1.0 on primary to tertiary roads and 0.7 on residential streets,
and adds 7.5–30 s a turn, none of it in a route's time, so a way round off a main road
costs the search more than the driver.

`NogoRoutingTest` bisects, on OsmAnd's Texas maps with the points `TrafficNogos` places
on the route, for the jam multiple (delay ÷ the closure's way round) at which the route
leaves part of the stretch and all of it; both ends of the bisection (0.1× and 10×) are
probed first, and a result they do not bracket fails the test. Charged its bare delay
(both factors 1), a jam was left whole only at 2.25× the way round on I-35, 3.34× on
US-75, 1.22× on US-290 and 1.18× on RM 2222. Hence 2.8 on HERE's class 1
(`MOTORWAY_FACTOR`) and 1.2 on classes 2–5 (`ROAD_FACTOR`): empirical defaults from these
four stretches, not a fit validated across road classes or cities. With them, 24
November 2026:

| Stretch | HERE class | Way round | Leaves all of it | Leaves part first | Delay missed ÷ seconds added |
| --- | --- | --- | --- | --- | --- |
| I-35 north of US-183, Austin | 1 | 104 s | 0.81× | 0.75×: 6 of 10 points for +36 s | 1.29 |
| US-290 Bastrop to Giddings | 2 | 1,030 s | 1.02× | 0.57×: 2 of 10 for +100 s | 1.25 |
| RM 2222 west of MoPac | 3 | 72 s | 0.98× | the same: 7 of 7 for +72 s | 0.98 |
| US-75 north of downtown Dallas | 1 | 113 s | 1.20× | 0.57×: 7 of 10 for +41 s | 1.09 |

The four "leaves all of it" multiples (median 1.00) and the four ratios are within the
0.75–1.35 aim, and the test holds them there. The "leaves part first" multiples (0.57 to
0.98) are not held to it: leaving part of a stretch is right as soon as that part's own
delay outweighs the shorter way round it, so it is priced on that part, the last column
(the delay of the points the route then misses ÷ the seconds it adds). A jam of 0.3× the
way round stays and one of 3× leaves every point, on all four. Until the
test used `TrafficNogos`' own placement it put a point 30 m from each end, one of them where
an on-ramp merges onto US-75, which made that jam look unleavable below 3.1×; the app puts
none there.

Until 0.12 BRouter routed with these points: only the last circle per link counted
(charges did not add up), a jam's weight was in its kinematic cost, delay ×
`secondPrice(topSpeed)` ÷ (points × 16 m) with ×1.6 for HERE classes 1–2 for the circles
it skipped on long links, a weighted circle after a hard one on the same link opened the
closure, and every point was checked for every segment (~3 ms a point a search). The
spacing and cap come from then.

The first route of a trip has no points (nothing is fetched before a route is followed); a
closure found by the first fetch re-routes, a jam is offered.

**Closure ahead.** A closed run ahead on the followed route re-routes at once, once per
closure (`Guide.rerouteForClosure`, `routing_origin=closure`). A failed closure re-route
keeps the old route.

**The offer.** After an update with at least 3 minutes of delay ahead, one alternatives
search runs with the points. Its first search is the engine's own best route with them,
the way round the traffic; it is laid on the traffic and offered the moment it returns,
and the bubbles' alternatives (a dozen or more searches, as slow as the first, every one
a plain search because of the points) follow only when Show other routes on the map is
on, after which the offer is decided again over all of them. With the bubbles on, the way
round alone is provisional: it never swaps or takes down a different offer already up;
that is left to the full decision. A newer update stops a look at once: its running
search is terminated, and so is each search it would start after (one route request can
be more than one search), as its handle arrives. What a stopped look found decides
nothing, even when it was stopped after its searches ended while its answer waited for the
main thread (`LookStop.complete`), and every look carries the points it searched with, so
a result that arrives once newer points are held (a refresh in between) gives its
bubbles' delays but leaves the offer alone. With the bubbles off the way round is the
look's final decision (`Traffic.assess`): it keeps the offer up when it is the same way,
replaces a different one, and withdraws the offer when it no longer saves enough, as does
a look that found no way round at all. An offered way that
is already a bubble leaves the map at once, grey line and all. On the host's Dallas I-35E
queue the offer came 1.8 s into the look rather than at
its end, 57.6 s; in the lab emulator, 18 s after the traffic arrived rather than 140 s.
An alternative is
offered when it saves at least 180 s counting both routes' traffic, traffic is part of why,
it leaves the route more than 30 m ahead, and it has no closure. The turn card divides:
"Faster: −7 min", a reason ("Queue on I-35E", "Traffic on …", "Closed: …", or "Traffic
ahead" when the map has no name there), **Take** and **Keep**, and the map zooms out to
both routes. Keep suppresses the same way round for the trip unless it saves 3 minutes
more. The offer withdraws itself 30 m past the split, on arrival, on a route change, or
when the delay drops. Nothing re-routes by itself for a jam. Layout of the card and the
colours: [dashboard.md](dashboard.md).

![Route coloured by traffic, with the HERE credit and "+8 min traffic" (lab, 800x480)](images/p9/p9-traffic-route-800-day.png)

![A traffic offer on the divided turn card at Ford's 726x480 (lab)](images/p9/p9-offer-726-side-by-side-day.png)

**Report.** A `[traffic]` section with counts, minutes, booleans and a few fixed setting
names (provider selection and tandem, providers held): never a box, a
road, a reason, a provider's error text or a key. `traffic_last_error` is a class
(`network`, `http_401`, `limit`, …). The first line also has `traffic_selection`,
`traffic_tandem`, `traffic_tomtom_key` (whether one is saved), `traffic_tomtom_limit`;
`traffic_providers_held` names whose data is held (`HERE`, `TomTom`, `HERE+TomTom` or `-`),
and `traffic_requests_session` counts every provider's requests together.

**Verified:** HERE: the card's Test button with a real key on the Pixel. Everything else
in the emulator lab against a stand-in server (`tools/here-standin/`), all five checks
passing, and host tests on real Dallas and Austin routes. TomTom and both together: host
tests (`TomTomTrafficTest`) and the lab against the stand-in (offer on TomTom alone, closure
on Combined, offer on Failover, off on both), 25 Nov 2026; not with a real key. Not yet: a
drive into real congestion,
release-build timings of alternatives with points, frame cost at 1080p. The side-by-side
vs stacked card choice and the night queue red being close to motorway red are open.

## OsmAnd maps: search and places

Older code comments call this P11.

**What.** HeadLink reads OsmAnd's own `.obf` map files in place, read-only, for typed
address search on the phone, Gas/Food/Shop markers on the car's map, "search ahead"
along the route, and exit numbers and signs ([Exit signs](#exit-signs)), as well as the
map and routing above. It never writes anything. Maps tab → **OsmAnd maps**; folder setup
in [data.md](data.md).

**The folder** (`ObfLibrary`). OsmAnd's maps must be in ordinary shared storage, set in
OsmAnd as *Data storage folder → Manually specified* (`Documents/osmand`): Android keeps
other apps out of `Android/data` and `Android/obb`. The app takes a persisted **read-only**
tree grant. (Until 0.12 a separate read+write grant was the drop folder; 0.12 releases any
such grant on every start, keeping the read-only one.) Only
`*.obf` files directly in the folder are read (not `.srtm`, `.wiki`, `World_basemap`, or
`.obf.download` partials). Files are opened through `ParcelFileDescriptor` and read with
positional `FileChannel` reads, never memory-mapped (a mapping caps at 2 GB). They stay
open while a projection, the phone screen or a route search holds them, keyed by name,
size and modified time.

**The reader** (`ObfWire`, `ObfFile`, `ObfAddressReader`, `ObfPoiReader`; pure JVM). Our
own walker against OsmAnd's `OBF.proto`, vendored unmodified in
`protocol/upstream/osmand/` with no code generated: OsmAnd frames large sections with its
own wire type 6, a 4-byte **big-endian** length (8 bytes if the top bit is set), which no
generator understands, and its offsets are big-endian too. Only the address (7) and POI
(8) sections are opened; the map and routing sections are read by OsmAnd-java's own
reader (until 0.12 the routing section was also read here, for BRouter's exit signs).
Lessons from real files:

- **POI names are text tags, not fields 6/7.** The first run decoded every name empty. The
  same holds for `name:en`, `brand` and `opening_hours`. Schema names are not evidence.
- The address name index is never read, so OsmAnd's July 2026 change to its layout does not
  matter; only an OBF version above 2 is reported as "newer format".
- One place can appear as several atoms under one id (an airport three times); results are
  de-duplicated, best kind first.
- US files carry TIGER interpolation ranges; a range's first number often also appears as a
  plain building.
- A postcode's own point is its first address, which can be kilometres off; ZIP
  suggestions go at the median of the postcode's streets.
- Streets split by suburb carry a suffix ("Congress Avenue (Downtown)").

Decoded positions agree with OSM to within a few metres for points and small ways.

**Search** (`AddressSearch`, one engine for the phone's search screen and the voice
assistant, held by `SearchEngine`). Pure JVM; entirely over the open `.obf` files.

| Piece | Code |
| --- | --- |
| The text's plausible readings, and what is asked for besides it | `AddressQuery.kt`, `SearchRequest.kt` |
| Every name in the open files, packed in memory; how alike two names are | `MapNames.kt`, `PlaceNames.kt`, `StreetNames.kt`, `Spelling.kt` |
| What finds towns, streets and house numbers, places, and saved places | `TownFinder.kt`, `StreetFinder.kt`, `HouseNumbers.kt`, `PlaceFinder.kt`, `SavedFinder.kt` |
| Order, and the reason given for a result that isn't exact | `SearchRun.kt`, `CallOut.kt` |
| The phone's screen, its filters and rows | [phone-app.md](phone-app.md#search) |

- **Reading the text.** The parser yields every plausible reading (a trailing ZIP, state,
  city with or without a comma, a state code that may be a street word like "Oak Ct"), and
  folds street types, directions and numbered-road prefixes (FM, RM, SH, US, I, CR) both
  ways.
- **Where it looks.** With no town named, streets are looked for in every loaded town,
  nearest first. A town named limits streets to it. Places are looked for in widening rings
  round the search point until there are enough, then without limit. "gas", "food" and
  "shop", and words like them, also list places of that kind.
- **Limits count what is in reach.** Only so many towns, streets and ZIP codes are shown or
  looked in, and one that turns out to lie outside the area or distance asked for doesn't
  count (`SearchRun.firstGiving`), so it can't crowd out one inside.
- **Direct and not.** Every result carries a `MatchQuality`: direct, an estimated
  position between known numbers, the nearest number, a street the map has no numbers for,
  or a similar name. Anything but direct comes with one sentence saying why, shown on the
  phone and spoken by the assistant. The nearest number prefers the same side of the street.
- **Bus stops** are named after what is beside them, so one never ends the widening and
  comes after every other direct match. The assistant leaves it out when there is another.
- **Similar names** are those within one edit from four letters and two from eight
  (`Spelling`): a letter changed, added, dropped, or two swapped. Under four letters nothing
  is similar. A place typed with a misspelled town is looked for in the town like it.
- **Order.** Direct before not; among equals a favorite or a recent first, then by how well
  the name matches, then by distance.
- **Memory and time.** The names are read once per file version, packed as bytes and
  bounded at 40 MB in all (`MapNames`, the least recently used file let go first), kept
  while the files close between screens, and dropped when the phone is short of memory.
  Reading them takes seconds; meanwhile a search gives what it has and says more may
  follow.
- **Privacy.** Typed text, results and picks are never kept or reported. `[routing]` in the
  report holds counts and times: results by kind, how many were not direct, which filters
  were used, and the median, 95th percentile and slowest search.

**Verified:** host tests (`AddressSearchTest`, `SearchMatchTest`, `SearchLoadingTest`, `SearchFiltersTest`,
`VoicePlacesTest`) on a made-up map and on the real Austin and Dallas files, where on a
desktop a search with the names in memory took 66 ms at the median and 162 ms at the 95th
percentile. Not timed on a phone.

**Markers** (`PoiMarkers`, `PoiMarkerArt`, `MapEngine.setPois`). Gas, Food and Shop
buttons along the top of the map pane, off at every projection start. Gas is `fuel` only
(EV charging excluded); Food is restaurant, fast food, cafe, food court and barbecue; Shop
is every `shop` subcategory, resolved from each file's own category table. Markers cover
the visible pane grown by half its size on each side (so a drive does not empty it),
re-queried 500 ms after the map settles and at most every 10 s while following, at most 25
per kind by default (a setting), nearest the centre first, on a VTM `ItemizedLayer` just
under the labels. Two places of one kind and name within 75 m are one place mapped twice.
A tap opens a card in the flex tile with the name, kind, distance, an open-now line parsed
from `opening_hours`, and **Go** (source `map-poi`).

**Search ahead** (`SearchAhead`, `AheadSearcher`). While a route is followed, lighting a
button also searches a corridor of the route ahead (default 0.5 mi each side, 50 mi or to
the destination), projects each place onto the route (dropping places under 300 m ahead or outside the
corridor), and for the nearest 5 routes the
detour A → place → B, with A and B 2 km either side on the route: two short routes per
candidate instead of whole-trip ones. The detours run through `Routing.explore` with
traffic's points. The smallest detour wins, unless a stop at least 1 km nearer is within
2 minutes of it. The result is spoken (see [audio-and-speech.md](audio-and-speech.md)) and
listed on the card with **Add stop**, which makes the place the route's via point
(replacing any) and re-routes (`Navigation.addStop`). The via point is let go within 50 m
of it as well as once past it, because a vehicle leaving a station by another exit never
passes it on the route.

![Search ahead: "gas ahead" with three stops and Add stop, at 726x480 (lab)](images/p11/p11-5a-ahead-card-night-726x480.png)

**Verified:** host tests against real Austin, Amarillo and Lubbock files; markers and
search ahead in the emulator lab in Austin. Nothing has run on the Pixel or the truck: the
folder grant on the real phone, search speed on a release build (target 300 ms median, 1 s
for 95 in 100), and Add
stop on a drive are open. OsmAnd's on-device search API was considered as a second source
and not built.
