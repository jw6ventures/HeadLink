#!/bin/sh
# Host JVM tests of compiled app classes on the pinned JDK (HotSpot). Runs inside the
# Android image after Gradle has compiled the app:
# * JniContractTest (-Xcheck:jni): release Kotlin NativeBridge/SessionCallback with a
#   host x86_64 build of libaap_jni.
# * ReportStoreTest, TrustStoreTest, and DemoSceneTest: the pure-JVM saved-report and
#   head-unit pin stores and the projected scene's layout and tap rules.
# * DashboardTest: the P5.5 dashboard's layout, media hit testing, sensor scale
#   inference, the map pane's pan/pinch/twist arithmetic and its floating controls, the
#   touch event's pointer format, and what its report may contain; since P7.2, P7.3 and
#   P7.6 also the zoom bubbles, the header's icons, signal and battery at 1080p and
#   800x480, day/night resolution before and after the head unit's first NIGHT_DATA,
#   and both chrome palettes' contrast.
# * SourceIdentityTest: whether the source identity may be used, as the clock passes its
#   expiry with the app running, under the saved setting and under a lab run's own.
# * FavoritesTest: the saved places' stored form and bounds, which destination
#   is already one of them, and the recent one listed above them; the dashboard tile that lists them is under DashboardTest.
# * RecentsTest: the recent destinations - five, newest first, one per place within 50 m, never
#   a saved one, an earlier build's single place read as the first, and notes with no place in
#   them. The Home card and the preferences file need a phone.
# * DashboardTripTest: P7.4 and P7.5 — the turn card and its maneuver icons, the trip
#   panel in the favourites tile with End route, the marker moved down under the card, the
#   idle media pane's player rows with Resume, and the empty favourites text, at 1080p,
#   Ford's 726x480 and 800x480; since P8.2 the voice toggle beside End route at all three
#   with the map on either side, its press and release, its saved start and warning mark;
#   and Routes between them: End route still the widest, the map framed on the route and
#   its alternatives, what the panel says, and what closes it; two alternatives off one
#   exit with their bubbles apart, a tap on each taking it.
# * DashboardFlexTest: P7.8 and P7.9 — the flex tile's priority and label, its notification
#   rows on the favourites' shared scroll rules, a tapped one's card (its buttons, what closes
#   it, when Reply is drawn and what it and Dismiss hand on), the call card on both call routes, the pop-up keypad and its tones, the answer and decline colours in
#   both palettes, and that no report, note or printed snapshot carries a caller, a
#   notification or a keypad digit.
# * PaneLayoutTest: every arrangement of the panes at 726x480, 800x480 and 1920x1080 on both
#   sides, at every minimum text size — nothing overlaps or is cut off, no part of the screen is
#   empty and no target is smaller than at half share.
# * DashboardPanesTest: what the tiles hold, the cards over them, the panes that move by
#   themselves, the call pop-up, the expanded panes, and that nothing moves under a finger or
#   takes a press meant for what was there before.
# * LiveDisplayTest: each display setting changed on the phone mid-session, on the next frame:
#   only what changed is taken, the map's side and the lane row never under a finger and kept
#   through a relayout, a zoom the driver holds left alone, and day/night as by its button.
# * TextFloorTest: the minimum text size - its steps and what the settings screen says of each,
#   the screen last projected to, a text raised to it and shrunk no further, lines moved apart
#   when raised ones collide, and what the weather view leaves out when they do not fit.
# * DashboardTextTest: what the dashboard's own drawing writes, on stand-ins for android.graphics
#   (tools/jni-host-test/graphics) that measure in Roboto's widths: at every step, arrangement
#   and size PaneLayoutTest covers and on both sides, no text under the minimum but the credits
#   and the speed limit sign's words, none over another or outside its tile, and no box moved by
#   the step; two of three places on the POI card at 480 lines; and no text size in the app's
#   sources that did not come from the model.
# * WeatherTextTest: the weather view on the same stand-ins, dry, with rain, under an alert and with
#   no hours known: its temperature at the size it had before there was a minimum, its hours
#   kept, the feels-like line what gives way for them, and the header's "100%" drawn whole.
# * DriveDetailsTest: the drive details tile's figures and where each is a dash.
# * DashboardWordsTest: the dashboard's words - every key in res/values and nothing there
#   unused, a table refused when it is built with an entry or a placeholder missing, and what
#   the dashboard does staying the same when every word in the table is changed. Wording.java
#   reads the table from the XML for every test that draws or names something.
# * RoutePlannerTest: the routing thread over a stand-in RouteEngine - a typed request read
#   as two points or nothing, a newer request superseding one in progress and stopping its
#   search through the handle, an engine's refusal, a crash or running out of memory failing
#   the route and not the thread, and the engine only ever built on the routing thread.
#   OBF_DIR with Us_massachusetts_northamerica.obf adds OsmAnd routes through the planner
#   (across town to Boston Common, the same answer twice, a long search stopped through its
#   handle by a second destination, ending stopped, superseded and with no route) under
#   -Xmx256m, and with the Austin and Waco maps Austin to Waco over two
#   files; without them the summary line says what was skipped.
# * RoadAheadTest: the re-route guard over a stand-in engine - the route through the
#   point ahead taken as a plain route when the engine weighs it less (Route.searchCost),
#   a tie or a dearer one not, nor one faster only in free flow, nor one that had to open
#   a closure the first keeps out of; no second search when the route already keeps to
#   the road or there is no major road, none without a heading, with a chosen via point
#   or near the destination; a failed second search, or the lookup or search throwing
#   anything, keeping the first route; the second request's point no stop (viaStop); and a
#   plain request not guarded. OBF_DIR with
#   Us_texas_austin_northamerica.obf adds OsmAndRouter.roadAhead on SH 130 and I-35 (the
#   point 5 km on, as driven), nothing from a slip road, and a re-route on SH 130 to
#   Mustang Ridge with a jam (weighed in searchCost, not in seconds) and then a closure on
#   SH 130 ahead, with tolls avoided (SH 130 faster in free flow and still not taken) and
#   with towns gone round: never a route weighed dearer than the engine's own nor one
#   through a closure it keeps out of; a closure over the point ahead itself opened or no
#   route, never two legs either side of it; going round towns, Round Rock priced on the
#   way through the guard's point there and not through a stop; with the San Antonio map
#   too, the guard over the SH 130 re-route to Schertz where the plain search lost; under
#   -Xmx256m.
# * RouteCaptureTest: Diagnostics -> Route capture - an entry read back as the same
#   request, settings (the toll saving too, none in an older entry) and answer (the guard's
#   and toll check's outcomes; headings either side of 45 degrees and coordinates
#   exactly), traffic points counted and never written, a cut or malformed block (a
#   setting twice too) skipped
#   and a write cut mid-line never joined to the next entry, the file begun again past its
#   size with the older half kept, export and delete queued behind saves and a failed
#   delete reported, every failed retry recorded only while on, and RouteReplay's choice
#   of maps (ObfRules.readable, regular files, ObfRules.check refusing a newer format) from
#   a temporary folder.
# * AdaptiveZoomTest: the follow view's zoom by speed band, the waits before zooming out
#   and in, the margin at a band's edge, the glide, that a pinch or +/- holds the zoom
#   until recentre, that a panned map is left alone, the settings changed mid-session, and
#   the settings' repair.
# * RouteOptionsTest: Maps & routing -> Route preferences: repair, labels, the time
#   adjustment, the toll saving's factor and its note, the stored keys, Learn my pace and its pace
#   learned across drives (kinds of road, buckets, fading, saved text), over synthetic
#   drives. OBF_DIR with Us_texas_austin_northamerica.obf (and the San Antonio map if
#   present) adds OsmAndRouter routes from Pflugerville to Mustang Ridge: SH 130 by
#   default, Avoid toll roads staying west of it and slower, 56 mph timing it over 10%
#   longer, +20% as 20%, a toll saving asked for below SH 130's keeping it (weighed at the
#   factor) and above it leaving it as Avoid toll roads does, each marked with what the
#   check did and the saving, and avoid-tolls right after
#   avoid-highways still avoiding tolls. The profile's parameters are OsmAndRoutingTest's.
# * RoutePreviewTest: the route preview's request and choice files (round trip, request
#   format 7 with 7 flags and the toll saving, a version 6 request refused), each option's
#   main road, when two routes are the same way, the box the map fits, a trip's own
#   requests, the finder's fan
#   reaching both sides and across the antimeridian both ways, which of its candidates are
#   offered (another corridor, not a repeat or a bend), a corridor 12% its own and 88%
#   shared reaching the preview and the car screen's search (beside traffic's way round, not
#   repeating it), the route grid answering as a scan does, anchoring on 20,000-point routes
#   quickly and stopping when cancelled, a road lookup that throws costing its own fan
#   point only, a close during a lookup starting no search and one handed out after it
#   stopped, the via point, the saved route, its remainder and
#   the live alternatives' labels. OBF_DIR
#   with the Austin map adds the finder's alternatives to Round Rock; with
#   Us_texas_waco_northamerica.obf too, to Temple (each another way, none far slower); with
#   the San Antonio and Victoria maps as well, Rockdale to Schertz offering MoPac.
# * GuidanceTest: turn commands as cluster maneuvers (the pinned numbering), and
#   RouteFollower joining, leaving and arriving; off a route no re-route can replace, the
#   card's no-map or track-only text in place of the old next turn. OBF_DIR with
#   Us_massachusetts_northamerica.obf adds OsmAndRouter's Lexington to Boston route followed
#   end to end (one destination, times never going back) and a re-route, given a heading,
#   from where lab-receiver/drives/lexington.csv leaves it.
# * RoadNamesTest: the road each stretch of a route lies on, OsmAndRouter's label for it over
#   SyntheticObf's roads (name over ref, ref alone, nothing for a blank name), the cluster
#   instruction that names the road turned onto, the road being driven, and the turn card's
#   lines and units. OBF_DIR with Us_massachusetts_northamerica.obf adds OsmAnd's names on a
#   real cross-town route in Lexington to Boston.
# * ObfMapTilesTest: the map drawn from OsmAnd's map data - a tile's 31-bit box, a road's
#   tags, names and pixels, an area's hole, a building kept whole, points in and out of the
#   tile, the sea from coastlines (a coast across the tile, an island, open sea), and that
#   with no OsmAnd map data, or only routing data, no source opens and the pane shows its
#   no-data ground. Objects built in memory; no real file, no drawing.
# * OsmAndRoutingTest: OsmAnd's router (vendor/osmand) behind HeadLink's RouteEngine over
#   SyntheticObf's .obf (rules, the box tree with a pruned child, points, point tags, the
#   string table) - the exit maneuver with its number and signs, no sign on the maneuver at
#   the junction when the route stays on the motorway, an on-ramp driven against its stored
#   order signed by destination:backward, the sign through the follower to the card, cluster and voice and
#   through the route file, the times, a closure and a costly jam moving the route and a
#   cheap one not, an absurd jam still weighed, a destination, via point or dropped minus
#   sign outside the maps refused, a stop only a track reaches and a start, stop or
#   destination with no road but a track near refused, an unsigned exit named by its
#   junction, closures with no way round opened, a point moved onto a major road, a stopped search, a
#   track check out of time leaving the route found, no maps, the profile's parameters, and
#   OsmAnd's errors stripped of coordinates; over SyntheticObf's other files, a 50 m toll
#   road saving a few percent left for the free detour at 20% asked (where avoid_toll keeps
#   it) and kept at 1%, no toll-free route from on the toll road, the toll-free search out
#   of memory or throwing keeping the toll road, and the road ahead walked only where the
#   car profile's oneway:motorcar lets a car go, and a road in pieces
#   giving each piece's own speed limit both ways. OBF_DIR with
#   Us_texas_austin_northamerica.obf adds a 58 km route with a jam under the phone's 256 MB
#   heap (the plain search's memory failure), a hierarchy route weighed at the hierarchy's
#   whole cost, and with the San Antonio map from another OsmAnd build, that the hierarchy
#   is skipped. No phone.
# * DestinationTest: P6.4's reading of what OsmAnd and other apps share — geo: URIs,
#   OsmAnd's message text and links, bare pairs — its refusals, and the swapped-sign hint.
#   Written against OsmAnd's source; only a real share on the phone confirms the strings.
# * ObfLibraryTest: P11.1's maps folder - which files are opened (no .obf.download, contour,
#   Wikipedia or basemap), a replaced file's new key, regions from OsmAnd's names, which
#   persisted grant is the maps folder and which the speech model, the card's status lines,
#   and Settings -> OsmAnd maps' defaults, repair and stored keys. The grants and the
#   document API need a device.
# * MapThemeTest: P7.6's day map theme has the night theme's rules in the same order,
#   every style it uses, toll rules on the toll=yes/true values OsmAnd's maps carry and no
#   other, no route cyan, and legible labels.
# * AppSettingsTest: P7.1's saved settings — that a first launch builds the attempt the
#   screen built before, the stage conditions, the stored form and its repair — the marker
#   colours and day/night cycle, and every branch of the plug-in auto-start rule; since
#   P8.2 the voice guidance keys P8.3's screens build on.
# * SpeedLimitTest: the speed limit - a road's tags read as signed (the car's own, the
#   direction driven, none, values that are no limit), the number in the driver's unit, every
#   margin at its boundary, the limits kept by every route made from another and by the route
#   file, given by the follower only on the route, and the dashboard's badge and tint; the
#   badge clear of the cards, buttons, bubbles and credits, with its words and number inside
#   it, at 1080p, 726x480 and 800x480 both sides; and no badge while an offer is up, the tint
#   going on and nothing kept clear of where the badge was. Its drawing and its legibility need a screen.
# * SpeedLimitLookupTest: the limit of the road under the vehicle with no route, on made drives
#   over synthetic maps - beside a frontage road, on a divided road, streets and service roads,
#   by direction, through a turn, crawling too, and past a junction, a road in pieces, a
#   parked vehicle, lost and repeated fixes, maps that are missing, fail or are replaced, nine
#   tiles kept at most over 110 km, and its thread beside a search that holds the router's.
#   SpeedLimitReplay scores it over a real map and is run by hand (docs/navigation.md,
#   "Speed limits").
# * LaneGuidanceTest: lane guidance - the lanes kept by every route made from another and by
#   the route file, one saved without them and one with impossible ones; what the cluster is
#   sent; how near a maneuver has to be on each kind of road, and every state that shows none;
#   and the turn card's lane row, with offers, too many lanes and the setting off. The lanes
#   read off a map are OsmAndRoutingTest's. Its drawing needs a screen.
# * SimSignalTest, PlayersTest, NotificationFeedTest and CallStateTest: P7's phone-side
#   backends — the multi-SIM signal rows and network label, the idle media pane's player
#   order, the flex tile's notification filter and feed with what a dismissed one comes back
#   for, and the call state mapping. The
#   Android halves (TelephonyCallback, MediaBrowser, the listener, Telecom) need a phone.
# * EverydayTextTest: reasons and errors shared with the event log, in the words the
#   everyday screens show them in.
# * StatusTextTest: P7.7's status in words (every row of the status table in docs/phone-app.md and the
#   general failure sentence), which offer the raw category, the wireless line's ending, the
#   route summary on Home, and the Setup checklist.
# * VoicePromptsTest: P8.2's turn prompts — when each stage fires over synthetic approaches
#   (city, highway, close turns, joining late, straights, re-routes, arrival, stage and
#   timing settings) and what is said: distances in words and road names, one per row.
# * SpeechQueueTest: P8.1's speech decisions — the engine and Bluetooth gate, a tapped
#   notification against a turn prompt, the second tap, the lead-in, one focus grant for
#   utterances close together and always given back, no prompt in a call — its report's
#   counts, and what a tapped notification is read as. TextToSpeech needs a phone.
# * MicCaptureTest: voice input's microphone rules - the head unit's PCM formats turned
#   into the 16 kHz mono clip and its 30 s cap, dBFS levels, the end of an utterance after
#   speech and quiet, the no-speech timeout, road noise that never reads as speech, a
#   report of counts only, and when the assistant's microphone opens after the start tone
#   (MicOpening: after a turn prompt begun during it, once, never after a stop), no tone
#   while the listen's focus is lost and one once it is regained (ListenFocus), the
#   microphone reserved before the listen's focus and start tone and held through its stop
#   tone, against the Settings test in either order (MicSlot, ListenOrder), and "One
#   moment…" before the stop tone has played. The wire side is core/aap-session's
#   projection tests; a real head unit's microphone and the tones' playback need a car
#   (CarMic, ListenTones).
# * VoiceCommandsTest: the voice assistant's words - commands (navigate with a town and a
#   road, text, call with a number kind, reply, media, play by name, cancel, unknown),
#   answers (yes, change, cancel, picks), contacts matched by name with one fuzzy letter,
#   the number chosen, and the recognizer's prompt. No phone, no contacts provider.
# * VoiceDialogTest: the voice assistant's conversation over a fake world - texting with a
#   read-back, which contact, which number, change and cancel, one retry then giving up with
#   nothing sent, places with numbered pins picked by voice or tap, calls, replies, a part
#   turned off, and a report of counts and outcome kinds with no words in it.
# * DashboardVoiceTest: the dashboard's mic bubble clear of every other control at 1080p,
#   726x480 and 800x480 both sides, its press handed out once, the conversation panel's rows
#   and buttons over the media pane, and the numbered map pins tapped without a pan.
# * TrafficClientTest: P9.1's live traffic client and P9.2's response parsing - no request
#   at all while the integration is off or keyless (the injected HTTP layer is never
#   called), exactly the two GETs with gzip, every request counted before it is sent,
#   the monthly cap and its reset on the 1st (UTC), both HERE error shapes with the key never
#   in a message, flow sub-segments and closed stretches without speed, gzip with or without
#   the header, the base-URL override honoured only when debuggable, and that a snapshot is
#   only its own box. Fixtures are hand-written in HERE's shape; HttpURLConnection and the
#   preferences file need a phone.
# * TomTomTrafficTest: TomTom live traffic beside HERE - the provider settings (selection,
#   tandem, TomTom key and limit) and their repair, the z12 tiles covering a box, vector flow
#   tiles from the test's own encoder (the flow layer's linestrings only, every numeric value
#   kind, clipped to the tile so TomTom's margin is dropped, closures), TomTom's incidents and
#   error shapes, a fetch as its tiles then its incident boxes with the key only in a header
#   and each request counted in its own meter first, both monthly caps, incident boxes split
#   under TomTom's area limit, Combined and Failover over fake providers, and the map credit.
#   Fixtures follow TomTom's documentation; HttpURLConnection against TomTom needs a phone.
# * TrafficMatchTest: P9.2 - the boxes asked of HERE around the route ahead (padding, the
#   look-ahead cut at the destination, cells under HERE's 1 degree limit), hand-written HERE
#   stretches laid on a route (same carriageway, the other one 30 m off and reversed, a
#   frontage road, an overpass, subSegments, a no-data gap, closures), the delay, and the
#   nogos' placement (8 m, 30 m end margin, 150 m spacing, hard vs weighted, short closures,
#   crossings, the cap, a jam of touching class-1 and class-2 runs priced each at its own
#   factor). OBF_DIR with Us_texas_dallas_northamerica.obf adds the same on
#   OsmAndRouter's route up I-35E (Stemmons Freeway) in Dallas; without it the summary line
#   says so.
# * NogoRoutingTest: P9.5's traffic no-go points - RouteRequest's validation, TrafficCost's
#   seconds-per-metre weights and class factors, and the route's traffic marks. OBF_DIR with
#   the Austin map adds I-35 through OsmAndRouter, every point placed by TrafficNogos.forRoute:
#   a heavy jam moves the route and a light one leaves it, a closure is driven round, jams at
#   0.3x and 3x the way round stay or leave all of it, the multiples at which the route leaves
#   part and all of each stretch (bracketed, and held to 0.75-1.35 with the delay missed per
#   second added: the table in docs/navigation.md), a vehicle or destination on a closed
#   stretch is still routed and marked, a jam beside a closure does not open it, the overpass
#   and frontage road are not charged, timings with 0/50/200/400 points, and nothing carried
#   to the next request; with the Victoria map, US 290 east of Bastrop, and with the Dallas
#   map, US 75.
# * DashboardTrafficTest: P9.3, P9.4 and P9.6 on the dashboard - which traffic runs colour
#   the route line ahead (slow amber, queuing red, closed dashed dark red; none and free
#   left to the route's own colour), merged and capped, cut at the vehicle in 50 m steps and
#   never drawn on a route they were not matched to; the colours against both map grounds;
#   "Traffic (c) HERE" by the attribution rule and its box clear of both bubble stacks and
#   both cards; the trip panel's "+N min traffic" rounding and fit; the divided turn card in
#   both layouts with Take and Keep at 1080p, Ford's 726x480 and 800x480 both sides; the
#   map's fit to both routes; and the return to following on Take, Keep and withdrawal, but
#   not over the driver's own pan. The VTM layers and the closure's stipple need the lab.
# * TrafficFeedTest: P9.4-P9.6 at run time - the traffic loop run whole with an injected
#   clock, queued threads and the real TrafficClient over a fake HTTP layer: no request
#   without a followed route, with traffic off or keyless (the HTTP layer never called);
#   the first fetch, the refresh cadence, retries, the monthly cap; one fetch after a
#   re-route only when the last box no longer covers it, debounced; a response replaced
#   whole, dropped when stale, off, keyless or at the route's end; the time as the route's
#   paced time plus the delay ahead, free flow adding nothing and the pace never counting the
#   delay; no-go points on every request, alternatives search and via route, with closures
#   and jams laid on the route's own line, the same at the slowest and fastest top speed; a
#   closure ahead re-routing once and never on a route that opened closures, an end closure
#   placed along the line; the offer at 3 minutes, with the bubbles on a look's way round
#   offered alone without ever swapping or taking down the offer up, with them off its
#   final decision (a different way replacing the offer, a closed or missing way round
#   withdrawing it, never a superseded look), a look stopped after its searches ended
#   deciding nothing, Keep's suppression until 3 more, withdrawal past the split or when the
#   saving goes, Take; Home's "+N min traffic"; and no place, road, reason or key in the report or event
#   log. OBF_DIR with Us_texas_dallas_northamerica.obf adds OsmAndRouter's I-35E route in
#   Dallas: a closure laid on it is re-routed round once without opening it, and a queue
#   brings an offer on the engine's way round as soon as that one search returns (its time
#   and the whole look's printed), kept once the bubbles' searches end, whose way round misses it.
# * WeatherTest: P10's weather from Breezy - the provider's gzipped JSON read (every field,
#   every optional one missing, unknown fields, not gzip, the wrong shape), the location
#   chosen, the stale and far labels at their limits, alerts filtered and ordered, the
#   provider-owner check, the read loop (no read at all with weather off, one at a time, each
#   refusal, major 1, each alert asked to be spoken once), the flex tile's order with every
#   source, the header item at 1080p, 726x480 and 800x480, the view's taps, timeout and call,
#   the alert's dismissal, the alert speech rules, and no place, temperature or headline in
#   a report. It also parses the lab stand-in's own scenarios (tools/breezy-standin/), whose
#   pure Scenarios.java is compiled here too. Fixtures are in Breezy's shape from its source;
#   no real blob from a phone has been read yet (docs/verification.md, "Feature status").
# * HomeAssistantTest: the Home Assistant button - the settings' cleaning, repair and stored
#   form, nothing sent while it is off or not set up, a press as exactly one POST with the
#   token only in its header, Check as GETs only, the words for each answer, the button in the
#   header or, where it does not fit, over the map, clear of every other control at 1080p,
#   726x480 and 800x480, and a press handed out once.
# * DawarichTest: the drive's position to Dawarich - the settings' cleaning, repair and stored
#   form, the request's format, the queue's order, caps and file across restarts and a damaged
#   or failed write, read or deletion, each answer's effect (sent, tried again after a growing
#   pause, key refused, batch dropped), nothing sent while off, Check as one GET, the interval,
#   the car's fix before the phone's, a drive's threads against a silent server, and
#   counts-only report.
# * ObfTest: P11.2-P11.3's OBF reader - the wire walker (varints, zigzag, OsmAnd's wire type 6
#   with 4- and 8-byte big-endian lengths, unknown fields of every wire type), tile arithmetic,
#   the Gas/Food/Shop rules, and a synthetic .obf built from the vendored OBF.proto: contents,
#   cities, a postcode, streets, an interpolation range, the POI box tree pruned by area and
#   category, precisionXY and text-tag names. OBF_DIR=<dir of OsmAnd's Texas .obf files> adds
#   the real Austin, Amarillo and Lubbock files, positions checked against OpenStreetMap in
#   metres, and timings; the files are not in the repository, so by default that is skipped
#   and the summary line says so.
# * AddressSearchTest: P11.4's typed search - the parser's readings of US-style input (house
#   numbers with letters and halves, street type and direction words both ways, FM/RM/SH/US/
#   I-35/CR roads, a city being typed, state and ZIP), and the search over a synthetic file:
#   exact, estimated along odd, even, step and lettered ranges, the closest number on the same
#   side and on another stretch of a split street, streets without numbers, cities, ZIPs,
#   places by name, the order, the state filter, cancellation, a failing file, and a report
#   line with no place in it. OBF_DIR with Us_texas_austin_northamerica.obf adds real searches
#   around the Capitol, distances in metres and host timings; without it the line says so.
# * SearchMatchTest: a search whose name isn't in the map as typed, is far away or is a place -
#   similar street, town and place names with the reason each gives, a direct match never
#   marked, a similar name kept to the town typed, streets in every loaded town, places beside
#   addresses and widening outward, gas/food/shop by word, places in a named town, favorites
#   and recents first, each filter of the phone's search screen, along a route, and what is
#   known while names are still being read. OBF_DIR with Texas files adds real searches and
#   host timings with every name in memory.
# * SearchLoadingTest: a search while another thread reads the maps' names - no file is lost,
#   streets come without waiting for the places, and a search overtaken stops waiting.
# * SearchFiltersTest: the phone search screen's rules - how its filters combine into a search,
#   what it says when there is nothing to list, and how a result's row reads.
# * VoicePlacesTest: spoken Navigate requests through the same search - closest numbers and
#   misheard streets, the nearest gas station, far places, "on <road> in <town>" - and that
#   "I couldn't find" is said exactly when nothing found is a direct match.
# * DashboardPoiTest: P11.5's Gas, Food and Shop buttons along the top of the map pane at 1080p,
#   726x480 and 800x480 both sides, clear of the bubbles, credits and cards; their presses; a
#   tapped marker's card with Go and Close, and the three-place list with its own button that
#   P11.5a uses; the card among the flex tile's sources; the query capped per kind nearest the
#   centre over a fake ObfSource; the refresh cadence and stale results; the open-now line;
#   the marker colours; and no name or place in a report. The VTM markers need the lab.
# * SearchAheadTest: P11.5a's search ahead on the route - places projected onto the route ahead
#   (metres ahead, metres off, side of the road; behind, too close and off-corridor dropped; one
#   per place), the corridor's query boxes ending at the destination, A and B 2 km either side
#   and clamped, the detour's two short routes and arithmetic, the best-stop rule, the words in
#   miles and km with and without a name or a stop, the via point's release, and a report of
#   counts only. OBF_DIR with Us_texas_austin_northamerica.obf adds a real search north on
#   I-35 from downtown Austin toward Round Rock: OsmAndRouter's route, gas in the corridor,
#   the detours to the nearest five, timings.
# * WirelessProbeTest: W0's wireless probe - the verdict for each way an SDP query can end,
#   the UUID labels, and a report with no name or address that ends complete. The query,
#   its broadcast and the Nearby devices prompt need a phone.
# * WirelessBootstrapTest: W1's bootstrap read - framing across RFCOMM chunks, the protobuf
#   reader, the redaction rule, and the session against scripted head units (start first,
#   version first, endpoint only in the version request, pings, silence, a dropped socket),
#   with no key, SSID, BSSID or VIN in the report. The socket and the truck need a phone.
# * WirelessAutoStartTest: W3's start rule - every reason the linked truck connecting over
#   Bluetooth does or does not start wireless projection, in order, across every combination.
#   Android's companion-device wake-up and the link need a phone and the truck.
# * WirelessKeepAwakeTest: the wireless keep-awake's bookkeeping - echo replies split by screen
#   state, bucketed percentiles, and the Wi-Fi link readings with Android's unknowns skipped.
#   The ICMP socket, the screen and the truck need a phone.
# * WirelessStandbyTest: wireless standby's rules - the start reasons, which start requests
#   start projection, the automatic-start loop guard and the reconnect pacing. The held
#   RFCOMM link, the truck's button and the wake lock need a phone and the truck.
# * RecognizerTest (-Xcheck:jni): voice input's recognizer, the release Kotlin WhisperEngine
#   over a host x86_64 build of libwhisper_jni (tools/whisper-build.sh) - a small model in
#   whisper.cpp's real format, written by the test, that says one word; refusals of files that
#   are not models, cut short, all-F32 or hollow; audio too short or long; prompt, cancel,
#   close and reload; text cleaning, the CPU feature check and the report's counts.
#   WHISPER_MODEL=<a ggml model file> adds its load time and 5 s of silence; without it the
#   summary line says so. The model file grant and the arm64 build need a phone.
# * VoiceAudioTest (-Xcheck:jni): the voice assistant over real speech audio - with
#   WHISPER_MODEL (judged with ggml-tiny.en.bin) and VOICE_CLIPS (tools/voice-clips.sh's
#   eSpeak NG clips), each clip through the UtteranceDetector (ending after the speech, never
#   cutting it short), the same library and WhisperEngine with the prompt VoiceAssistant
#   builds for its question, and VoiceCommands or VoiceAnswers, against phrases.tsv's expect
#   column; every clean clip must be understood, and each clip's transcript and timings are
#   shown. The clips under synthetic brown noise at 15 and 5 dB SNR are counted, not
#   asserted: synthetic noise is not car evidence, nor eSpeak a driver. Without both the
#   summary line says so.
# LabDrive.java and LabTraffic.java are compiled here but not run: they are generators run
# by hand over an OBF_DIR holding Us_massachusetts_northamerica.obf (and, for LabDrive's
# `austin` drives, Us_texas_austin_northamerica.obf), routing with
# OsmAndRouter, the second writing the P9 lab's stand-in HERE scenarios and traffic drive
# (tools/here-standin/, docs/verification.md). LabTraffic needs -Xmx512m: OsmAnd's plain
# search from the lab position to Boston Common runs out of its memory guard (a third of
# the heap) at 256 MB, as the app's would without its large heap. RouteReplay.java is
# compiled but not run as well: it replays an exported route capture over an OBF_DIR
# (docs/navigation.md, "Route capture").
# See each test for scope; neither proves anything about ART or Android storage.
set -eu
classes=app/build/intermediates/built_in_kotlinc/release/compileReleaseKotlin/classes
[ -f "$classes/com/jw6ventures/headlink/NativeBridge.class" ] || { echo "jni-host-test: build the app first" >&2; exit 1; }
stdlib=$(find "$GRADLE_USER_HOME/caches/modules-2" -name kotlin-stdlib-2.2.10.jar | head -n 1)
[ -n "$stdlib" ] || { echo "jni-host-test: kotlin-stdlib 2.2.10 not in the Gradle cache" >&2; exit 1; }
vtm=$(find "$GRADLE_USER_HOME/caches/modules-2" -name vtm-0.25.0.jar | head -n 1)
[ -n "$vtm" ] || { echo "jni-host-test: vtm 0.25.0 not in the Gradle cache" >&2; exit 1; }
osmand=vendor/osmand/build/libs/osmand.jar
[ -f "$osmand" ] || { echo "jni-host-test: $osmand missing; build the app first" >&2; exit 1; }
# vendor/osmand's dependencies, and the two it compiles against that Android supplies.
for jar in trove4j-3.0.3 jts-core-1.14.0 openlocationcode-1.0.4 gson-2.8.9 json-20171018 kxml2-2.1.8; do
    found=$(find "$GRADLE_USER_HOME/caches/modules-2" -name "$jar.jar" | head -n 1)
    [ -n "$found" ] || { echo "jni-host-test: $jar not in the Gradle cache" >&2; exit 1; }
    osmand="$osmand:$found"
done
cargo build -p aap-jni --release --offline --locked
out=target/jni-host-test
rm -rf "$out"
mkdir -p "$out"
javac -encoding UTF-8 -Xlint:all -Werror -d "$out" -cp "$classes:$stdlib:$vtm:$osmand" tools/jni-host-test/*.java \
    tools/breezy-standin/src/org/breezyweather/standin/Scenarios.java
java -cp "$out:$classes:$stdlib" ReportStoreTest
java -cp "$out:$classes:$stdlib" TrustStoreTest
java -cp "$out:$classes:$stdlib" DemoSceneTest
java -cp "$out:$classes:$stdlib" DashboardTest
java -cp "$out:$classes:$stdlib" DashboardWordsTest
java -cp "$out:$classes:$stdlib" DashboardTripTest
java -cp "$out:$classes:$stdlib" DashboardFlexTest
java -cp "$out:$classes:$stdlib" PaneLayoutTest
java -cp "$out:$classes:$stdlib" DashboardPanesTest
java -cp "$out:$classes:$stdlib" LiveDisplayTest
java -cp "$out:$classes:$stdlib" TextFloorTest
# The app's drawing against stand-ins for android.graphics, kept out of the other tests' classpath.
graphics=target/jni-host-test-graphics
rm -rf "$graphics"
mkdir -p "$graphics"
javac -encoding UTF-8 -Xlint:all -Werror -d "$graphics" -cp "$out:$classes:$stdlib" \
    tools/jni-host-test/graphics/*.java tools/jni-host-test/graphics/android/graphics/*.java
java -cp "$graphics:$out:$classes:$stdlib" DashboardTextTest
java -cp "$graphics:$out:$classes:$stdlib" WeatherTextTest
java -cp "$out:$classes:$stdlib" DriveDetailsTest
java -cp "$out:$classes:$stdlib" FavoritesTest
java -cp "$out:$classes:$stdlib" RecentsTest
java -cp "$out:$classes:$stdlib" AppSettingsTest
java -cp "$out:$classes:$stdlib:$vtm:$osmand" SpeedLimitTest
java -Xmx256m -cp "$out:$classes:$stdlib:$osmand" SpeedLimitLookupTest
java -cp "$out:$classes:$stdlib:$vtm:$osmand" LaneGuidanceTest
java -cp "$out:$classes:$stdlib" RouteCaptureTest
java -Xmx256m -cp "$out:$classes:$stdlib:$osmand" RoutePlannerTest "${OBF_DIR:-}"
java -Xmx256m -cp "$out:$classes:$stdlib:$osmand" RoadAheadTest "${OBF_DIR:-}"
java -cp "$out:$classes:$stdlib" AdaptiveZoomTest
java -Xmx256m -cp "$out:$classes:$stdlib:$vtm:$osmand" RouteOptionsTest "${OBF_DIR:-}"
java -Xmx256m -cp "$out:$classes:$stdlib:$vtm:$osmand" RoutePreviewTest "${OBF_DIR:-}"
java -Xmx256m -cp "$out:$classes:$stdlib:$vtm:$osmand" GuidanceTest "${OBF_DIR:-}"
java -Xmx256m -cp "$out:$classes:$stdlib:$osmand" RoadNamesTest "${OBF_DIR:-}"
java -cp "$out:$classes:$stdlib" ObfLibraryTest
java -cp "$out:$classes:$stdlib" DestinationTest
java -cp "$out:$classes:$stdlib" SimSignalTest
java -cp "$out:$classes:$stdlib" PlayersTest
java -cp "$out:$classes:$stdlib" NotificationFeedTest
java -cp "$out:$classes:$stdlib" CallStateTest
java -cp "$out:$classes:$stdlib" StatusTextTest
java -cp "$out:$classes:$stdlib" EverydayTextTest
java -cp "$out:$classes:$stdlib" SourceIdentityTest
java -cp "$out:$classes:$stdlib" SpeechQueueTest
java -cp "$out:$classes:$stdlib" MicCaptureTest
java -cp "$out:$classes:$stdlib" VoiceCommandsTest
java -cp "$out:$classes:$stdlib" VoiceDialogTest
java -cp "$out:$classes:$stdlib" DashboardVoiceTest
java -cp "$out:$classes:$stdlib" VoicePromptsTest
java -cp "$out" MapThemeTest
java -cp "$out:$classes:$stdlib" TrafficClientTest
java -cp "$out:$classes:$stdlib" TomTomTrafficTest
java -Xmx256m -cp "$out:$classes:$stdlib:$vtm:$osmand" TrafficMatchTest "${OBF_DIR:-}"
java -Xmx256m -cp "$out:$classes:$stdlib:$vtm:$osmand" NogoRoutingTest "${OBF_DIR:-}"
java -cp "$out:$classes:$stdlib:$vtm" DashboardTrafficTest
java -cp "$out:$classes:$stdlib" DashboardPoiTest
java -Xmx256m -cp "$out:$classes:$stdlib:$vtm:$osmand" TrafficFeedTest "${OBF_DIR:-}"
java -cp "$out:$classes:$stdlib" WeatherTest tools/breezy-standin/scenarios
java -cp "$out:$classes:$stdlib" HomeAssistantTest
java -cp "$out:$classes:$stdlib" DawarichTest
java -cp "$out:$classes:$stdlib" ObfTest "${OBF_DIR:-}"
java -Xmx256m -cp "$out:$classes:$stdlib:$osmand" OsmAndRoutingTest "${OBF_DIR:-}"
java -cp "$out:$classes:$stdlib:$vtm:$osmand" ObfMapTilesTest
java -cp "$out:$classes:$stdlib" AddressSearchTest "${OBF_DIR:-}"
java -Xmx512m -cp "$out:$classes:$stdlib:$osmand" SearchMatchTest "${OBF_DIR:-}"
java -cp "$out:$classes:$stdlib" SearchLoadingTest
java -cp "$out:$classes:$stdlib" SearchFiltersTest
java -cp "$out:$classes:$stdlib" VoicePlacesTest
java -Xmx256m -cp "$out:$classes:$stdlib:$vtm:$osmand" SearchAheadTest "${OBF_DIR:-}"
java -cp "$out:$classes:$stdlib" WirelessProbeTest
java -cp "$out:$classes:$stdlib" WirelessBootstrapTest
java -cp "$out:$classes:$stdlib" WirelessAutoStartTest
java -cp "$out:$classes:$stdlib" WirelessKeepAwakeTest
java -cp "$out:$classes:$stdlib" WirelessStandbyTest
# The x86_64 libwhisper_jni.so from tools/whisper-build.sh; --add-opens reads a descriptor's
# number as Android's ParcelFileDescriptor.getFd() gives it.
status=0
java -Xcheck:jni --add-opens java.base/java.io=ALL-UNNAMED -Djava.library.path=target/whisper/x86_64-linux-gnu \
    -cp "$out:$classes:$stdlib" RecognizerTest "${WHISPER_MODEL:-}" > "$out/speech.txt" 2>&1 || status=$?
if [ "$status" != 0 ] || grep -E 'WARNING in native method|FATAL ERROR' "$out/speech.txt"; then
    cat "$out/speech.txt"
    echo "jni-host-test: speech recognizer failed (exit $status)" >&2
    exit 1
fi
grep '^jni-host-test:' "$out/speech.txt"
status=0
java -Xcheck:jni --add-opens java.base/java.io=ALL-UNNAMED -Djava.library.path=target/whisper/x86_64-linux-gnu \
    -cp "$out:$classes:$stdlib" VoiceAudioTest "${WHISPER_MODEL:-}" "${VOICE_CLIPS:-}" > "$out/voice-audio.txt" 2>&1 || status=$?
if [ "$status" != 0 ] || grep -E 'WARNING in native method|FATAL ERROR' "$out/voice-audio.txt"; then
    cat "$out/voice-audio.txt"
    echo "jni-host-test: voice audio failed (exit $status)" >&2
    exit 1
fi
# Each clip's line (synthetic phrases, so the transcripts may be shown), then the summary.
grep -E '^(voice-audio|jni-host-test):' "$out/voice-audio.txt"
status=0
java -Xcheck:jni --add-opens java.base/sun.nio.ch=ALL-UNNAMED -Djava.library.path=target/release \
    -cp "$out:$classes:$stdlib" JniContractTest > "$out/output.txt" 2>&1 || status=$?
if [ "$status" != 0 ] || grep -E 'WARNING in native method|FATAL ERROR' "$out/output.txt"; then
    cat "$out/output.txt"
    echo "jni-host-test: failed (exit $status)" >&2
    exit 1
fi
# The contained callback exceptions are described by the VM; show only the summary.
grep '^jni-host-test:' "$out/output.txt"
