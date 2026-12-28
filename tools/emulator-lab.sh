#!/bin/sh
# Optional lab projection run of the app on ART: the debug APK in a headless x86_64
# emulator streams its scene to the controlled lab receiver, which decodes the H.264 with
# libavcodec, taps each button, and checks that the decoded picture changes. Offline: the
# receiver and the emulator share one Podman pod whose only interface is loopback, and the
# app reaches the receiver through an abstract local socket forwarded by adbd
# (`adb reverse`), so the APK still has no INTERNET permission and no network transport.
#
# This is lab evidence for the app's encoder, EGL renderer, media submission, and input
# handling. It is not device or vehicle evidence: the phone is arm64 GrapheneOS, the
# emulator has a software encoder, and no head unit is involved. It cannot pass G4 or G5.
#
# Needs /dev/kvm, localhost/openauto-emulator:smoke (tools/emulator-image.sh),
# localhost/openauto-lab-receiver:p4 with tools/lab-receiver.sh build, and the debug APK
# from tools/android-build.sh. Results go to $OPENAUTO_CACHE/emulator-lab/<UTC time>/.
#
#   tools/emulator-lab.sh [taps|focus|stall|audio|track|navigation|guidance|daynight|controls|endroute|calls|speech|card|voice|traffic|weather|congestion|assistant|settings|none]
#
# The congestion script (2026-10-11, report d11eec1e) makes the receiver a head unit that
# falls behind the video for a while and then catches up: 5 s normal, LAB_CONGESTION_SLOW_MS
# (default 45000) acknowledging each unit only when a serial decoder of
# LAB_CONGESTION_KBPS (default 1500) kilobits a second plus LAB_CONGESTION_FRAME_MS
# (default 4) a frame would have finished it, then 20 s normal. The receiver checks the
# picture decodes without an error throughout and flows again afterwards, and with
# LAB_CONGESTION_EXPECT=restart (the default) that the app restarted the stream while slow;
# this script checks the app's own timeline and restart counters. LAB_CONGESTION_RESTART=0
# clears the app's restart (expect none). LAB_CONGESTION_EXPECT=any checks nothing of the
# app's side, for a build that predates it: LAB_APK=<debug APK> installs that APK instead
# of the workspace's, and LAB_NATIVE_TREE=<source tree> builds the emulator's native
# library from there, so an older build's policy can be run against the same head unit.
#
# The audio script (P5.3) makes the receiver advertise one PCM MEDIA channel, grant audio
# focus, and measure the PCM the app's own AudioSource produces against the tone it says
# it is sending; LAB_AUDIO=1 adds the audio channel to any other script.
#
# The navigation script (P6.2) makes the receiver advertise the instrument cluster
# channel, announce a cluster and grant navigation focus, then decodes the scripted
# maneuver sequence the app sends and times it against the advertised floor. It is the
# only script whose evidence is not in the picture: the cluster is a display of the head
# unit's own. LAB_NAVIGATION=1 adds the channel to any other script.
#
# LAB_NAVIGATION_CLUSTER=none leaves the receiver as Prodigy actually behaves — a head
# unit that advertises the service and never says a cluster is there — so the app must
# send nothing at all. LAB_NAVIGATION_FORCE=1 ticks the app's own "send regardless" box
# through the lab intent, which is the pair a vehicle attempt has to choose between.
# LAB_NAVIGATION_LANES=1 ticks "Send lanes to the cluster" the same way: the receiver then
# prints the lanes of every step that has some, and without it one step with lanes fails.
#
# The track script (P6.1) plays a moving synthetic position into the sensor channel and
# checks that the projected map pane follows it while the static half of the dashboard
# does not. It needs map data (LAB_OBF, installed by default): with no map data the pane
# draws a message instead of a map, and a message does not move. LAB_TRACK=1 drives the
# same track under any other script and checks nothing, which is how to watch a long drive
# in the captured frames.
#
# LAB_OBF="<file.obf>[:<file.obf>...]" (P11), colon-separated as PATH is, chooses the OsmAnd
# maps the lab installs: they are mounted read-only and moved into the debug app's
# files/lab-obf/, which a debug build reads beside the maps folder (a folder grant cannot be
# scripted). OsmAnd maps are the app's only map and routing data. Unset, the region's own file
# goes in ($OPENAUTO_CACHE/obf/Us_massachusetts_northamerica.obf, or
# Us_texas_austin_northamerica.obf with LAB_REGION=austin) for every script and switch that
# needs a map or a route: track, guidance, daynight, controls, endroute, voice, traffic,
# osmand, assistant, LAB_ROUTE, LAB_DESTINATION, LAB_POI and LAB_POI_AHEAD, and by default for every
# Austin run. Every other script runs map-less unless LAB_OBF is given (the first-run check);
# LAB_OBF=none forces that, Austin included, wherever no map is needed. With two files or
# more the report must say the engine opened them all (data=obf:N) and that no map failed:
# the app draws every installed map as one.
#
# LAB_ROUTE (P6.3) asks the app for a cross-town route through a debug intent once it is
# projecting: LAB_ROUTE=1 for the region's (the lab position to Boston Common, about 14 km of
# town streets and one motorway; in Austin, downtown to Guadalupe Street by the university,
# about 3 km), or
# LAB_ROUTE="lat,lon lat,lon" for those two points, both inside the installed maps. It works
# under any script that does not share a destination of its own. The checks are the app's
# own: the route came back, on the routing thread, and the projection it ran beside still
# passed its own.
#
# LAB_DESTINATION=1 (P6.4) replaces that debug intent with the two ways
# a destination really arrives: an ACTION_VIEW geo: URI, as OsmAnd's "Geo" share item
# sends, and then an ACTION_SEND text in OsmAnd's "Message" format, which supersedes it.
# An address-only geo: goes first and must be refused. The checks: both routes started
# from the vehicle, the second replaced the first, the map engine holds a route line, no
# label or coordinate reached the report, and the decoded picture shows the line — route
# colour absent from the first frames and present in the last.
#
# The guidance script (P6.5, needs OBF data) is the whole loop: the app is
# sent a destination as an OsmAnd text share while the vehicle is parked, routes to it,
# and puts it on the receiver cluster; the receiver then drives LAB_DRIVE (default
# tools/lab-receiver/drives/lexington.csv, austin.csv with LAB_REGION=austin, written by
# tools/jni-host-test/LabDrive.java) -
# real streets that follow the route, miss a turn, and reach the destination another way -
# and checks what the cluster was told: a countdown, REROUTING, a new route, arrival. The
# app side checks its own guidance counters and that no destination reached the report.
# LAB_DRIVE_SPEED sets the cruise in m/s (default 18). LAB_GUIDE_DEST="lat,lon" sends a
# different destination, for a LAB_DRIVE of its own (the live alternatives need a trip long
# enough to have some); the arrival and re-route checks then fail by design.
#
# LAB_REROUTE=fail (guidance only) is the re-route that finds nothing: once the first route
# is computed the lab intent's lab_routes_fail makes every search fail with an ordinary
# routing error for the rest of that attempt (Routing.labFailFor, debug builds only), as a
# real one does where OsmAnd cannot place the vehicle, and not as "outside the maps", which
# would stop re-routes altogether. LAB_DRIVE defaults to
# tools/lab-receiver/drives/lexington-return.csv (austin-return.csv in Austin), which misses the same turn, turns round
# and rejoins the route it had. The cluster must go REROUTING and then ACTIVE again on the
# old route, with no new route, and arrive; the app side checks the failures were counted
# as that error, none was computed, and that it said it was back on the route. Once the
# attempt is over a lab route must be computed again: the hook ends with its attempt.
#
# LAB_FAVORITES="name@lat,lon;name@lat,lon" seeds the dashboard's favorites tile through
# the lab intent before the attempt starts, so the captured frames show the list drawn
# with rows in it (and, past three, its scrollbar). Nothing taps it: the tile's tap and
# scroll rules are host-tested in DashboardTest, and this is the picture of them.
# LAB_RECENT="name@lat,lon" (with LAB_FAVORITES) adds the recent destination above them,
# drawn with its history icon.
#
# LAB_PANES=auto leaves the dashboard's panes to move by themselves, as on a new install, for
# frames of them. By default (still) their four switches are seeded off, because the
# receiver's presses are aimed at the arrangement that stays put; under auto they may miss.
#
# LAB_REORDER=1 (needs LAB_FAVORITES with two places or more) drags the first favorite's
# handle on the phone's Home tab down one row and checks that the two rows changed places
# on the screen and that the app said it moved one. It works under any script.
#
# The daynight script (P7.6, needs OBF data) parks the vehicle, starts the head unit in
# day (NIGHT_DATA is_night=false), and once the map has settled flips it to night, back
# to day, and to night again. The receiver watches the map pane in every decoded picture
# across each flip: it must change theme (most of the pane, darker for night, lighter for
# day), settle, and show no blank or half-drawn picture on the way; the second day and
# night must match the first, so no tile was left in the wrong theme. The app side checks
# its own switch counters: three switches, none of which gave up waiting for its tiles.
# Frames of each theme are in frames/; the receiver prints the video second of each flip.
#
# The controls script (P7.2, P7.3, needs OBF data) presses the dashboard's own controls
# on the projected picture: +, +, -, the notification pause and day/night, each on a
# settled picture. The receiver checks each press changed what it should (the map pane,
# the pause icon, a header gone light); the app side checks its report says zoom 17, three
# zoom presses, the pause on, Day over a head unit still saying night, and that both
# choices were saved to the settings file.
#
# LAB_MARKER=<colour> and LAB_DIAGNOSTICS=1 (P7.2, P7.3) seed the app's saved settings
# before its first launch, the way LAB_OBF installs a map: the marker colour and the
# header's debug line are display choices the session reads from the settings, never
# from the lab intent, so this is how a lab frame shows a non-default one.
#
# LAB_NIGHT=day|night|flip:<seconds> sets what NIGHT_DATA says under any other script:
# night is what every run before P7.6 sent and stays the default; flip starts in day and
# sends night that long after the app subscribes. It needs LAB_SENSORS=all (the default).
#
# The endroute script (P7.4, P7.5, needs OBF data) shares the guidance
# destination while parked, and once the cluster has the route presses Routes on the trip
# panel, holds it open 10 s and presses it again: the receiver checks the map left the
# vehicle for the overview, the app side that it asked for the other routes once and framed
# the map once. Then it presses End route. The receiver checks the cluster went INACTIVE
# and heard no route after it, and that the trip panel and the turn card left the picture;
# the app side checks it was End route that ended it, and that no destination reached the
# report. It then presses
# the first Resume row of the idle media pane, which in the emulator lists whatever
# browser services its image has, and checks only the app own counters for that press.
# Since P7.4a the destination is then shared again: the receiver checks the cluster was
# handed back (NAV_FOCUS_NATIVE) when End route was pressed, that the new route asked for
# it again before reaching it, and presses End route once more for a second hand-back.
#
# The calls script (P7.8, P7.9) needs the lab player (tools/lab-player.sh build): it turns
# on dashboard notifications and Call controls in the seeded settings, grants the app
# notification access, and while projecting posts three alerting notifications from the
# lab player. The receiver taps the first row (read aloud, and its card opens), the app side then
# removes one on the phone, and the receiver presses the pause twice (paused, then the
# shade re-read). Then a call rings, and the receiver waits for the green Answer, presses
# it, and with LAB_CALL_ROUTE=telecom presses Mute, Keypad, the keys 1, 2 and #, Close and
# Hang up; with LAB_CALL_ROUTE=notification (the default) only Hang up, which is all that
# route offers. Each press is checked in the picture; the app side checks its report.
#   * telecom: MANAGE_ONGOING_CALLS is allowed with appops, as the operator would over adb,
#     and the call is a real modem call (adb emu gsm call). The emulator modem simulator
#     dials the host at ::1, which glibc refuses to resolve on a host with no IPv6 address
#     but loopback, so this run alone puts the pod on an internal IPv6 network
#     (oaa-lab-v6: no route out, created on first use) instead of none.
#   * notification: the app-op is left at its default, so calls go through the call
#     notification. The emulator dialer does not post CallStyle, so the lab player posts
#     one, as Google Phone does, and logs which of its intents the dashboard sent.
# Every run also checks that no caller, notification text or keypad digit reached the
# report. LAB_NIGHT works with it, for day frames.
#
# The speech script (P8.1) also needs the lab player. With dashboard notifications on and
# notification access granted, the lab player posts two notifications, the newer with a
# text of about 600 characters; the receiver taps the first row (read, its card open), taps
# the card (which stops it), presses Back, taps the row again (read again) and presses Back
# while it is read, 2.5 s apart, then waits 30 s. The emulator has no
# A2DP output, so the lab intent turns on Speaker's debug-only Bluetooth override
# (speech_gate=lab). The AOSP image has no text-to-speech engine, so LAB_SPEECH_ENGINE
# picks one:
#   * espeak (the default when $OPENAUTO_CACHE/tts/espeak-ng.apk is there): eSpeak NG for
#     Android, placed there by the operator; this script never downloads one. Installed
#     and made the default engine.
#   * lab (the default otherwise): the lab player's silent stand-in engine, enabled with
#     pm. It speaks 25 ms of silence a character and logs only how many characters.
#   * none: no engine, which checks the degraded path: every tap counted as
#     skipped_no_engine and nothing asked of the audio system.
# The app side checks the report's read-aloud counts for whichever it was, and that no
# sender, text or app reached it. Nothing in the lab listens to the audio.
#
# P8.3 adds the phone's Maps & routing -> Voice guidance card to the speech script,
# through uiautomator. Before the notifications, its Speak turn prompts switch is turned
# off and on: each flip must be saved and noted by the projection ("phone voice guidance").
# Once the last read is over, Play a sample is pressed during the projection: it must be
# counted as voice_samples_*, never as a prompt, and the phone must say it was spoken.
# After the session, Play a sample again with nothing bound: the engine is bound for it,
# handed the 40-character sample, and released (the stand-in service is gone from
# dumpsys); then the lab Bluetooth override is withdrawn and the phone must say there is
# no Bluetooth audio. screen-maps-voice-session.png, screen-voice-sample-*.png.
#
# The card script needs what the assistant script needs to hear (below), but no OBF data. The
# lab player posts two notifications, the newer with a long text and an inline reply action.
# The receiver opens the newer card (renders/card-reply-*.png in both palettes), stops its
# read with a tap on it, presses Back, opens the older card at once (card-no-reply.png: no
# Reply) and presses Dismiss. The lab then updates the dismissed one silently, which must
# show nothing, and alerting, which must bring its row back; the receiver opens it and leaves
# it to its 30 s timeout. Last it opens the newer card again and presses Reply, and the clips
# "I will be there in ten minutes" and "Yes, send it" answer the conversation: the lab player
# must log the reply sent through its action. Then two conversations of one group that leaves
# its alerts to the summary are posted and dismissed. An update of one with no summary must
# show nothing; one after the summary alerts must bring it back, and not its sibling, posted
# again to alert only once; the sibling, updated before its summary alerts, must come back
# too. With a card open the phone's Notifications on the dashboard switch is turned off, which
# must empty the tile at once. The report must count each of those and carry no sender, text,
# app, key or reply. LAB_VIDEO_CONFIG and LAB_MARGINS give the sizes.
#
# The voice script (P8.2, needs OBF data and the lab player) is the guidance
# drive with turn prompts: the same destination, drive and checks as the guidance script,
# with the speech script's engine (LAB_SPEECH_ENGINE, the lab player's silent stand-in by
# default) and Bluetooth override. On the way the receiver presses the trip panel's voice
# toggle off 15 s after pulling away and on again 20 s later, before the drive leaves the
# route, and checks each press changed the toggle's picture and the second put it back.
# The app side checks the saved voice_guidance after each press, and the report: two
# presses, the toggle on at the end, prompts spoken at prepare and at the turn, the
# re-route and the arrival announced, none refused for want of an engine or Bluetooth,
# and no instruction, street or destination in it. P8.3: the phone shows its Voice
# guidance card through the drive, and its switch must follow each press
# (screen-voice-phone-off.png, screen-voice-phone-on.png).
#
# The lab player is also what the endroute script's Resume press plays: the emulator image
# has no launchable player, and since part 2b only launchable apps are listed.
#
# The traffic script (P9, needs OBF data; LAB_TRAFFIC set with no
# script names it too) runs live traffic against a stand-in HERE server,
# tools/here-standin/here-standin.py, started in the pod beside the emulator on 127.0.0.1:8765,
# which the emulator reaches as http://10.0.2.2:8765 (the debug build allows cleartext to that
# host alone). The lab intent turns traffic on (off for LAB_TRAFFIC=off) with the stand-in's
# URL and key, a 5 minute refresh and a cleared count, and shares Boston Common while the
# vehicle is parked at the start of LAB_DRIVE (default tools/lab-receiver/drives/traffic.csv).
# The stand-in serves hand-written responses in HERE's shape from tools/here-standin/scenarios
# (written by tools/jni-host-test/LabTraffic.java, which also writes expected.txt: what the
# app's own code finds for each on the host); which one is read from /out/here/scenario at
# every request, and a scenario change is fetched at once by turning traffic off and on.
# Its counts are in here/stats.txt and its requests, key hidden, in here/requests.log.
# LAB_TRAFFIC picks the run:
#   * offer (the default): scenario a, a slow stretch just ahead (amber),
#     a queue on Route 2 from 2 km on (red; its way round, the route closed there, takes 301 s
#     more) and a closure on a side road. The receiver checks
#     the route line turns amber in the picture, waits for the divided turn card (Take filled
#     in the accent), checks the map reframed, shows the card in the other palette and back,
#     presses Keep and checks the card is whole and the map back on the vehicle. The script
#     then serves a2 (the queue slower) and turns traffic off and on; the receiver waits for
#     the next offer and presses Take. The app side checks the delay against expected.txt
#     (+-60 s), the first offer against the host way round (+-1 min) and, apart from that,
#     that it came from the way round of a look before that look ended, the one taken against
#     the host ways round on a2, the pieces drawn and not stale, the credit, "+N min" on the
#     trip panel, the offers made, kept and taken, both fits and refollows, and the route
#     through the offer's via point; after the run, that the cluster's time rose by the delay
#     and equals the trip panel's (receiver-eta.txt against app-report-a.txt).
#   * closure (check 4): scenario side (the side-road closure must not re-route), then b, the
#     closure moved onto the route 30 m ahead, fetched by turning traffic off and on. The
#     receiver checks the closure's colour in the picture and REROUTING then a new route on the
#     cluster; the app side one closure re-route, a new route with points that does not go
#     through the closure. Then traffic is turned off: nothing held within 8 s, and the
#     stand-in hears no request after.
#   * off (check 5): the key and URL saved but the switch off; the vehicle drives LAB_DRIVE on
#     the route. The stand-in must accept no connection at all, and the app count none.
#   * drive: scenario a, and once it has arrived the vehicle drives LAB_DRIVE through the slow
#     stretch: the colour on the move, its rebuilds, nothing behind the marker (frames), and the
#     frame cost with the traffic layers (the report's frames and drops against the time).
#   * render (P9.6's pictures for James): offer as far as Keep, with the same checks on the way,
#     and no second offer: the divided card in both palettes, in the least lab time.
# The stand-in also serves TomTom's Orbis traffic API (flow tiles and incident details), converted
# from the same scenarios on each request, so every run above works against TomTom or both:
# LAB_TRAFFIC_SELECTION (here, the default | tomtom | here_tomtom | tomtom_here) is the card's
# Provider, and LAB_TRAFFIC_TANDEM (combined, the default | failover) how two are used. The lab
# intent saves the stand-in's TomTom key beside HERE's. The run checks whose data the app holds
# (traffic_providers_held): both when combined, the first named alone on failover; and the
# stand-in's counts: TomTom tiles and incidents at least 1 when TomTom's is held and 0 when not,
# HERE's flow likewise.
# LAB_OFFER_LAYOUT=side-by-side|stacked tells the app (lab_offer_layout) and the receiver how
# the turn card divides, and LAB_MARGINS=WxH advertises video margins (74x0 on 800x480 is
# Ford's 726x480 content rectangle), for the renders of the divided card (P9.6). Every run
# checks that no key, road, reason, stand-in description or coordinate reached the report.
# LAB_ALTERNATIVES=off seeds Show alternatives off (route_show_alternatives), so a traffic look
# searches only the engine's way round and that one search decides the offer: kept, replaced or
# withdrawn (docs/navigation.md, "The offer"). The offer run's checks are the same, and the
# report must say the bubbles were off.
# Every traffic run also keeps what a dropped session needs: the whole logcat (a 32 MB
# buffer), top.txt (the busiest guest threads every 10 s) and the adb server's transport
# trace (adb.*.log), since the projection reaches the receiver through adb reverse.
#
# The weather script (P10; LAB_WEATHER set with no script names it too) runs weather
# against the stand-in Breezy Weather, tools/breezy-standin (tools/breezy-standin.sh builds it
# into $OPENAUTO_CACHE/breezy-standin/breezy-standin.apk). It has Breezy's package name, so it
# is installed on this emulator only, before the app so that its READ_PROVIDER permission
# exists, and the permission is then granted with pm grant as the operator would. Its
# scenario is chosen with a broadcast to its ScenarioReceiver, and every provider query it
# answers is logged under BreezyStandin, which this script records for the whole attempt
# (breezy-standin-log.txt). The lab intent turns Show weather on (off for LAB_WEATHER=off).
# The receiver and this script hand off through two files in the results: the receiver says
# what it has seen in weather-receiver.txt and waits for weather-lab.txt. LAB_WEATHER picks:
#   * show (the default): the Lexington fixture, 78°F partly cloudy. The receiver checks the
#     header draws the glyph and that the header text ends clear of the item, presses it, and
#     checks the flex tile opens the view; it frames the view in both palettes (renders) and
#     closes it with a second press. LAB_VIDEO_CONFIG and LAB_MARGINS give the sizes.
#   * tap: the second press, a press on the view and an untouched 30 s each close it; the
#     view is opened again, and a modem call (adb emu gsm call, the calls script's telecom
#     route) rings over it; a press on the item during the call must leave the call on the
#     tile. The call is then cancelled from the modem, and the view must not come back.
#   * alert: dashboard notifications on, one posted by the lab player; the scenario then
#     becomes alert (two severe alerts) and is read through the lab cue. The receiver checks
#     the alert takes the tile, the glyph gains its warning mark, and two presses dismiss the
#     two alerts, the notification returning. With LAB_WEATHER_VOICE=on (the default) the
#     trip panel's voice toggle is seeded on and the speech script's engine and Bluetooth
#     override are used: the alert must be spoken; with off it must be counted toggle_off.
#   * stale: two places, Waco and Goffstown NH, the nearer 4 h old; once the vehicle's fix
#     is in, a lab cue reads it again: the view in both palettes, far and old (renders).
#   * unsupported: provider version 1.0; the view says so (render).
#   * off: Show weather off. The receiver checks no item is drawn and a press where it would
#     be opens nothing; the notifier and the lab cue are sent anyway. The stand-in must log no
#     query at all during the attempt; after it, a debug capture must be logged, which shows
#     the log was listening.
#   * notifier: show, then the scenario becomes notifier (64°F) and Breezy's update notifier
#     is broadcast to the app; the receiver times the header's change from the broadcast
#     (2 s at most).
# Every run checks that no place, condition, headline or fixture text reached the report.
#
# LAB_REGION=austin (P11, docs/verification.md, "Emulator lab") moves the lab to Texas: LAB_OBF
# defaults to $OPENAUTO_CACHE/obf/Us_texas_austin_northamerica.obf, installed for every script,
# the receiver's fixed fix and the track's start are downtown Austin by I-35 (30.2660,-97.7360;
# --position: the spot near downtown with the most gas stations, food and shops within the
# 800x480 pane), and LAB_ROUTE and the guidance destination default to Austin points: the
# destination is Guadalupe Street by the university (AUSTIN_DEST), whose route's last turn is
# about 650 m before its end, so the cluster is sent the destination step before arrival. Guidance
# and voice drive tools/lab-receiver/drives/austin.csv (austin-return.csv with
# LAB_REROUTE=fail), written by LabDrive.java with `austin`.
#
# LAB_POI=gas,food,shop (P11.5) lights those map buttons when the projection starts (debug builds
# read files/lab-poi, written here; the buttons are otherwise off at every start). It installs
# OBF data; the Austin position is the one chosen for it. With the track script the
# receiver (--poi) waits, parked, for the lit
# kinds' markers in the map pane, counted by colour, in the palette it starts in and then the
# other, saves renders/poi-night.png and renders/poi-day.png, taps a marker (the first window of
# a lit kind's colour), checks the flex tile shows its card (renders/poi-card-*.png), presses
# Close, checks the tile is back, and only then drives. The app side
# checks its report counted queries and markers, and that no OBF file name reached it.
#
# LAB_POI_AHEAD=gas|food|shop (P11.5a, the track script with LAB_REGION=austin) is
# search ahead on the route. Once projecting, Round Rock (north up I-35) is shared as OsmAnd shares
# a destination, from the parked vehicle downtown; once the route is computed this script writes
# /out/poi-ahead-go and the receiver (--poi-ahead) presses that kind's button, laid out under the
# turn card, waits for the flex tile to show the search-ahead card (renders/poi-ahead-*.png),
# presses Add stop on it, and only then drives. The phone side waits for the search's note and
# for the route through the stop. The speech script's engine and Bluetooth override are used
# (LAB_SPEECH_ENGINE, the lab player's silent stand-in by default), so the announcement is
# counted as spoken. The app side checks the press, the search, at least one detour routed, the
# announcement, the card, Add stop and a route through the via point after it, and that no
# place, coordinate or OBF file reached the report.
#
# The assistant script (the voice assistant; LAB_REGION=austin and the lab player) puts real
# synthesized speech through the assistant: eSpeak NG clips of fixed phrases
# (tools/voice-clips/phrases.tsv; tools/voice-clips.sh writes $OPENAUTO_CACHE/voice-clips/
# when a clip is missing), recognised by whisper.cpp with the tiny English model
# ($OPENAUTO_CACHE/whisper/ggml-tiny.en.bin, or LAB_WHISPER_MODEL), which the lab container
# builds for x86_64 Android and injects beside libaap_jni. The model goes in as
# files/lab-speech-model.bin; READ_CONTACTS, SEND_SMS and CALL_PHONE are granted
# with pm grant; the contacts John Smith (mobile) and Mom (mobile and home) are added through
# the contacts provider; and the lab intent turns Voice input on with destinations, text, call
# and media (lab_voice_parts) and the speech script's Bluetooth override. The speech engine is
# the lab player's silent stand-in unless LAB_SPEECH_ENGINE=espeak. The modem is on, as for
# the calls script's telecom route, so a text is confirmed and a call placed. Six scenes,
# each queueing its clips in files/lab-voice/ (a debug build plays them in place of the car's
# microphone, through the real end-of-speech detector) and then writing /out/assistant-go-<n>,
# on which the receiver presses:
#   1. a VOICE_SESSION_REQUEST: "Navigate to the Walmart in Rockdale", "Yes": routed,
#      with one pin and the map moved to Rockdale (renders/assistant-rockdale.png);
#   2. the mic bubble: "Navigate to the Walmart in Round Rock", "The second one": routed from a
#      pick list, with dashboard_voice_pins_max=5 in a lab_report snapshot taken after it
#      (app-report-pins.txt, renders/assistant-round-rock.png);
#   3. key 84: "What's the weather like", "Cancel": one retry, then cancelled;
#   4. the mic bubble: "Text John, I'm on my way", "Yes, send it": sms_sent;
#   5. key 84: "Call Mom at home": "Calling Mom, home." and called; Android's call log must
#      show the outgoing call to the home number, and no call may still be up for scene 6;
#   6. the mic bubble with nothing queued: mic_failed, the real capture path getting no
#      audio from a car microphone.
# Scenes 1 and 5 use the phrasings tiny.en hears on these clips: with "on 79" and "on
# mobile" it misses (tools/voice-clips/phrases.tsv marks those rows as known misses).
# Each scene waits for the app's "voice: outcome" note, and fails naming what was missing.
# The report must then hold those outcomes, at least one retry, every clip played, an
# assistant utterance started for every turn that speaks, and no contact, number, message,
# place or transcript. This proves that the recognizer, the dialog, the place searches and
# the actions work on real synthesized speech in the app on ART. It does not prove the head
# unit's microphone channel, real voices or accents, or cabin noise: the clips are clean eSpeak NG
# fed straight into the detector.
#
# LAB_SCREENS=1 (P7.7) also photographs the phone screen, after any route or destination
# step so it delays none of them: each tab of the connection screen in turn
# (screen-home.png, screen-setup.png, ...), found by its label through uiautomator and
# tapped, the Voice guidance card on Maps (screen-maps-voice.png and -lower, P8.3), the
# Diagnostics tab after turning its switch on in Settings, then Home and
# Settings again with the system in dark mode (screen-home-dark.png, ...). It works under
# any script, checks nothing, and is the only way the lab sees the phone's own screen:
# the frames are the head unit's. The session may have ended by the time it runs.
set -eu
cd "$(dirname "$0")/.."
. tools/podman-env.sh
EMULATOR_IMAGE=localhost/openauto-emulator:smoke
RECEIVER_IMAGE=localhost/openauto-lab-receiver:p4
# LAB_WIRELESS_TCP=10.0.2.2:5288 runs the attempt through W2's wireless transport instead of
# the adb-reversed local socket: WirelessLink opens TCP to the receiver on the pod loopback
# (the emulator's 10.0.2.2) and the service runs the session over it. There is no Bluetooth
# bootstrap and no Wi-Fi join in the emulator; this checks the transport and its cleanup.
# The settings script (needs OBF data; LAB_ROUTE is set for it) changes each display setting on
# the phone's Settings tab while the dashboard projects a parked vehicle's route, and checks
# the values in force by the app's report. The receiver runs no script of its own.
# The osmand script (LAB_REGION=austin) is OsmAnd routing with traffic held, the path that
# ran out of memory on the Pixel (2026-11-13, docs/navigation.md, "Routing on OsmAnd maps").
# The receiver runs no script of its own. The stand-in HERE server serves scenario austin, a
# queue on I-35 north of downtown. While projecting, from the fixed fix downtown, a share to
# Guadalupe Street by the university (3 km) gives traffic a route to fetch around; traffic is
# turned on and the jam held as no-go points; then Taylor is shared (57 km), so its search is
# priced and runs without OsmAnd's highway hierarchy. The run passes when that route comes
# back, shaped by traffic, and no coordinate of it or of OsmAnd's own error reached the report.
# LAB_OSMAND_EXPECT=fail inverts the last check, for running it against a build from before
# the fix.
SCRIPT=${1:-$(if [ -n "${LAB_TRAFFIC:-}" ]; then echo traffic; elif [ -n "${LAB_WEATHER:-}" ]; then echo weather; else echo taps; fi)}
# P9: which traffic run, and how the offer divides the turn card.
TRAFFIC_MODE=${LAB_TRAFFIC:-offer}
case $TRAFFIC_MODE in offer|render|closure|off|drive) ;; *) echo "emulator-lab: LAB_TRAFFIC is offer, render, closure, off or drive" >&2; exit 1 ;; esac
# P9: which traffic provider or providers the card selects, and how two are used.
TRAFFIC_SELECTION=${LAB_TRAFFIC_SELECTION:-here}
case $TRAFFIC_SELECTION in here|tomtom|here_tomtom|tomtom_here) ;;
    *) echo "emulator-lab: LAB_TRAFFIC_SELECTION is here, tomtom, here_tomtom or tomtom_here" >&2; exit 1 ;; esac
TRAFFIC_TANDEM=${LAB_TRAFFIC_TANDEM:-combined}
case $TRAFFIC_TANDEM in combined|failover) ;; *) echo "emulator-lab: LAB_TRAFFIC_TANDEM is combined or failover" >&2; exit 1 ;; esac
OFFER_LAYOUT=${LAB_OFFER_LAYOUT:-side-by-side}
case $OFFER_LAYOUT in side-by-side|stacked) ;; *) echo "emulator-lab: LAB_OFFER_LAYOUT is side-by-side or stacked" >&2; exit 1 ;; esac
ALTERNATIVES=${LAB_ALTERNATIVES:-on}
case $ALTERNATIVES in on|off) ;; *) echo "emulator-lab: LAB_ALTERNATIVES is on or off" >&2; exit 1 ;; esac
# P10: which weather run, and whether the trip panel's voice toggle is on for the alert.
WEATHER_MODE=${LAB_WEATHER:-show}
case $WEATHER_MODE in show|tap|alert|stale|unsupported|off|notifier) ;;
    *) echo "emulator-lab: LAB_WEATHER is show, tap, alert, stale, unsupported, off or notifier" >&2; exit 1 ;; esac
WEATHER_VOICE=${LAB_WEATHER_VOICE:-on}
case $WEATHER_VOICE in on|off) ;; *) echo "emulator-lab: LAB_WEATHER_VOICE is on or off" >&2; exit 1 ;; esac
# The stand-in's keys: sent by the app to the stand-in only, and looked for in the report.
TRAFFIC_KEY=labkey-p9-standin-7f3a
TOMTOM_KEY=labkey-p9-tomtom-standin-4c2e
# The track script drives for about half a minute after the map has settled, so it gets
# a longer window than the scripts that finish as soon as their taps land.
if [ "$SCRIPT" = track ] || [ "$SCRIPT" = daynight ] || [ "$SCRIPT" = controls ] || [ "$SCRIPT" = endroute ]; then DEFAULT_MS=90000; else DEFAULT_MS=40000; fi
# P7.8, P7.9: notifications, a pause and back, then a call rung, answered and hung up.
if [ "$SCRIPT" = calls ]; then DEFAULT_MS=180000; fi
# P8.1: notifications, three taps and half a minute for the last read to finish.
if [ "$SCRIPT" = speech ]; then DEFAULT_MS=150000; fi
# The card: a score of presses, a 30 s timeout, updates one by one and a spoken reply.
if [ "$SCRIPT" = card ]; then DEFAULT_MS=600000; fi
if [ "$SCRIPT" = settings ]; then DEFAULT_MS=300000; fi
# The guidance drive is several kilometres long and ends only when the app says it arrived.
if [ "$SCRIPT" = guidance ] || [ "$SCRIPT" = voice ]; then DEFAULT_MS=600000; fi
# The voice assistant: six scenes, each a few listens, a recognition and an action.
if [ "$SCRIPT" = assistant ]; then
    DEFAULT_MS=900000
    [ "${LAB_REGION:-}" = austin ] || { echo "emulator-lab: the assistant script needs LAB_REGION=austin" >&2; exit 1; }
fi
# P9: two offers, each a live alternatives search with no-go points in a debug build.
if [ "$SCRIPT" = traffic ]; then
    case $TRAFFIC_MODE in offer) DEFAULT_MS=2400000 ;; render|closure) DEFAULT_MS=1200000 ;; off|drive) DEFAULT_MS=600000 ;; esac
fi
if [ "$SCRIPT" = osmand ]; then
    DEFAULT_MS=600000
    [ "${LAB_REGION:-}" = austin ] || { echo "emulator-lab: the osmand script needs LAB_REGION=austin" >&2; exit 1; }
fi
OSMAND_EXPECT=${LAB_OSMAND_EXPECT:-ok}
case $OSMAND_EXPECT in ok|fail) ;; *) echo "emulator-lab: LAB_OSMAND_EXPECT is ok or fail" >&2; exit 1 ;; esac
# P10: a few presses and holds; tap adds the 30 s timeout and a call.
if [ "$SCRIPT" = weather ]; then
    if [ "$WEATHER_MODE" = tap ]; then DEFAULT_MS=360000; else DEFAULT_MS=240000; fi
fi
# The congestion script: 5 s, the slow phase, 20 s, and the app's start and stop around them.
if [ "$SCRIPT" = congestion ]; then DEFAULT_MS=$(( ${LAB_CONGESTION_SLOW_MS:-45000} + 80000 )); fi
CONGESTION_EXPECT=${LAB_CONGESTION_EXPECT:-$([ "${LAB_CONGESTION_RESTART:-1}" = 0 ] && echo none || echo restart)}
case $CONGESTION_EXPECT in restart|none|any) ;; *) echo "emulator-lab: LAB_CONGESTION_EXPECT is restart, none or any" >&2; exit 1 ;; esac
CONGESTION_RESTART=$([ "${LAB_CONGESTION_RESTART:-1}" = 0 ] && echo false || echo true)
CONGESTION_ARGS=
if [ "$SCRIPT" = congestion ]; then
    CONGESTION_ARGS="--congestion-kbps ${LAB_CONGESTION_KBPS:-1500} --congestion-frame-ms ${LAB_CONGESTION_FRAME_MS:-4} \
        --congestion-slow-ms ${LAB_CONGESTION_SLOW_MS:-45000} --congestion-expect $CONGESTION_EXPECT"
fi
# An older build against the same head unit (the congestion A/B): its APK, and the tree its
# native library is built from. Both are mounted read-only; neither is copied into results.
LAB_APK_MOUNT=
if [ -n "${LAB_APK:-}" ]; then
    [ -f "$LAB_APK" ] || { echo "emulator-lab: no APK at $LAB_APK" >&2; exit 1; }
    LAB_APK_MOUNT="-v $(realpath "$LAB_APK"):/lab-input/app.apk:ro"
fi
LAB_NATIVE_MOUNT=
if [ -n "${LAB_NATIVE_TREE:-}" ]; then
    [ -f "$LAB_NATIVE_TREE/Cargo.toml" ] || { echo "emulator-lab: no Cargo.toml in $LAB_NATIVE_TREE" >&2; exit 1; }
    LAB_NATIVE_MOUNT="-v $(realpath "$LAB_NATIVE_TREE"):/native"
fi
# P11.5: the track script waits for the POI markers in both palettes before it drives.
if [ "$SCRIPT" = track ] && [ -n "${LAB_POI:-}" ]; then DEFAULT_MS=180000; fi
# P11.5a: a route, a search ahead with ten short routes and a re-route, all in a debug build.
if [ "$SCRIPT" = track ] && [ -n "${LAB_POI_AHEAD:-}" ]; then DEFAULT_MS=480000; fi
PROJECTION_MS=${LAB_PROJECTION_MS:-$DEFAULT_MS}
# The app-owned audio path: on for --script audio, and available alongside the others so
# a run also covers audio interleaving with fragmenting video keyframes.
if [ -n "${LAB_AUDIO:-}" ] || [ "$SCRIPT" = audio ]; then AUDIO=1; else AUDIO=0; fi
# The app-driven cluster path (P6.2), on the same footing.
if [ -n "${LAB_NAVIGATION:-}" ] || [ "$SCRIPT" = navigation ] || [ "$SCRIPT" = guidance ] || [ "$SCRIPT" = endroute ] \
    || [ "$SCRIPT" = voice ] || [ "$SCRIPT" = traffic ]; then NAVIGATION=1; else NAVIGATION=0; fi
# The navigation script plays the session own demonstration; the app now defaults to the
# followed route, so that script asks for the demonstration by name.
if [ "$SCRIPT" = navigation ]; then NAVIGATION_SCRIPT=1; else NAVIGATION_SCRIPT=0; fi
if [ -n "${LAB_NAVIGATION_FORCE:-}" ]; then NAVIGATION_FORCE=1; else NAVIGATION_FORCE=0; fi
if [ -n "${LAB_NAVIGATION_LANES:-}" ]; then NAVIGATION_LANES=1; else NAVIGATION_LANES=0; fi
NAVIGATION_CLUSTER=${LAB_NAVIGATION_CLUSTER:-start}
case $NAVIGATION_CLUSTER in start|none) ;; *) echo "emulator-lab: LAB_NAVIGATION_CLUSTER is start or none" >&2; exit 1 ;; esac
# A forced source sends whether or not a cluster was announced, so the receiver expects a
# sequence either way; an unforced one against a silent cluster must stay quiet.
if [ "$NAVIGATION_FORCE" = 1 ]; then NAVIGATION_EXPECT=sequence; else NAVIGATION_EXPECT=auto; fi
work=$CACHE_ROOT/receiver
[ -f app/build/outputs/apk/debug/app-debug.apk ] || { echo "run tools/android-build.sh first" >&2; exit 1; }
[ -x "$work/build/lab-receiver" ] || { echo "run tools/lab-receiver.sh build first" >&2; exit 1; }
# OPENAUTO_REMOTE_KVM=1: the container engine is remote and has /dev/kvm where this shell does not.
[ -e /dev/kvm ] || [ "${OPENAUTO_REMOTE_KVM:-}" = 1 ] || { echo "emulator-lab: /dev/kvm is required" >&2; exit 1; }
out=$CACHE_ROOT/emulator-lab/$(date -u +%Y%m%dT%H%M%SZ)
mkdir -p "$out" "$CACHE_ROOT/emulator-avd"
# LAB_VIDEO_CONFIG=1920x1080 advertises the resolution the vehicle actually projects,
# which is what the owned map's label density and frame cost should be judged at.
# The maps the lab installs (LAB_OBF, see the header) have to cover the position
# LabSensorHandler reports (42.4242, -71.2121, or Austin's) or the pane draws an empty
# map, which looks identical to a broken one.
# Lab data is never copied into a run's results (once ~100 copies of a 201 MB map, 50 GB):
# the OsmAnd maps are mounted read-only into the emulator container under /lab-data/obf
# and pushed from there. The central copies live in $OPENAUTO_CACHE/obf.
# P11: the Austin lab (LAB_REGION=austin): its OBF file, and the receiver's fixed fix moved to
# downtown Austin.
REGION=${LAB_REGION:-massachusetts}
case $REGION in massachusetts|austin) ;; *) echo "emulator-lab: LAB_REGION is massachusetts or austin" >&2; exit 1 ;; esac
POSITION_ARGS=
# AUSTIN_DEST: Austin's guidance destination, LAB_ROUTE's end and the osmand script's first share.
AUSTIN_DEST=30.28750,-97.74170
if [ "$REGION" = austin ]; then
    POSITION_ARGS="--position 30.2660,-97.7360"
    REGION_OBF=$CACHE_ROOT/obf/Us_texas_austin_northamerica.obf
else
    REGION_OBF=$CACHE_ROOT/obf/Us_massachusetts_northamerica.obf
fi
# P6.3: the cross-town route asked for through the lab intent: LAB_ROUTE=1 the region own,
# otherwise the two points given.
ROUTE=
if [ "$SCRIPT" = settings ]; then LAB_ROUTE=${LAB_ROUTE:-1}; fi
if [ -n "${LAB_ROUTE:-}" ]; then
    if [ "$LAB_ROUTE" != 1 ]; then ROUTE=$LAB_ROUTE
    elif [ "$REGION" = austin ]; then ROUTE="30.2660,-97.7360 $AUSTIN_DEST"
    else ROUTE="42.4242,-71.2121 42.3551,-71.0656"; fi
fi
# The osmand script shares its own destinations and checks the route it gets for each; a
# lab route or the destination shares beside it would answer for one and spoil the other.
if [ "$SCRIPT" = osmand ] && { [ -n "$ROUTE" ] || [ -n "${LAB_DESTINATION:-}" ]; }; then
    echo "emulator-lab: LAB_ROUTE and LAB_DESTINATION do not combine with the osmand script" >&2
    exit 1
fi
# P11.5: the POI buttons lit at the start, through files/lab-poi (debug builds).
POI_ARGS=
if [ -n "${LAB_POI:-}" ]; then
    echo "$LAB_POI" | grep -Eq "^(gas|food|shop)(,(gas|food|shop))*$" || { echo "emulator-lab: LAB_POI is a list of gas, food and shop" >&2; exit 1; }
    echo "$LAB_POI" > "$out/lab-poi"
    [ "$SCRIPT" != track ] || POI_ARGS="--poi $LAB_POI"
fi
# P11.5a: search ahead from a followed route; the receiver presses the button.
POI_AHEAD=
if [ -n "${LAB_POI_AHEAD:-}" ]; then
    case $LAB_POI_AHEAD in gas|food|shop) ;; *) echo "emulator-lab: LAB_POI_AHEAD is gas, food or shop" >&2; exit 1 ;; esac
    [ "$SCRIPT" = track ] || { echo "emulator-lab: LAB_POI_AHEAD is for the track script" >&2; exit 1; }
    [ "$REGION" = austin ] || { echo "emulator-lab: LAB_POI_AHEAD needs LAB_REGION=austin" >&2; exit 1; }
    case ${LAB_POI:-} in *$LAB_POI_AHEAD*) echo "emulator-lab: LAB_POI must not light the LAB_POI_AHEAD button: the press would turn it off" >&2; exit 1 ;; esac
    POI_AHEAD=$LAB_POI_AHEAD
    POI_ARGS="$POI_ARGS --poi-ahead $LAB_POI_AHEAD"
fi
# Which runs need OsmAnd maps (a map to draw, a route to compute, places to find), and which
# get the region own map by default: those, and every Austin run. LAB_OBF names others, a
# colon-separated list as PATH is (Podman mounts cannot name a path with a colon anyway);
# LAB_OBF=none runs map-less, which only a run that needs no map may do.
NEEDS_OBF=0
case $SCRIPT in track|guidance|daynight|controls|endroute|voice|traffic|osmand|assistant|settings) NEEDS_OBF=1 ;; esac
if [ -n "$ROUTE" ] || [ -n "${LAB_DESTINATION:-}" ] || [ -n "${LAB_POI:-}" ] || [ -n "$POI_AHEAD" ]; then NEEDS_OBF=1; fi
if [ -n "${LAB_OBF:-}" ]; then OBF_FILES=$LAB_OBF
elif [ "$NEEDS_OBF" = 1 ] || [ "$REGION" = austin ]; then OBF_FILES=$REGION_OBF
else OBF_FILES=; fi
if [ "$OBF_FILES" = none ]; then
    [ "$NEEDS_OBF" = 0 ] || { echo "emulator-lab: LAB_OBF=none, but the $SCRIPT run needs map data" >&2; exit 1; }
    OBF_FILES=
fi
# Each file is its own Podman argument (the positional parameters, unused from here on), so
# a path may hold spaces; the name it keeps on the phone may not hold anything the Android
# shell would read (the container script quotes it with double quotes).
set --
OBF_COUNT=0
OBF_NAMES=/
if [ -n "$OBF_FILES" ]; then
    set -f
    old_ifs=$IFS
    IFS=:
    for obf in $OBF_FILES; do
        [ -n "$obf" ] || continue
        name=$(basename "$obf")
        case $name in *.obf) ;; *) echo "emulator-lab: LAB_OBF names $obf, not an .obf file" >&2; exit 1 ;; esac
        case $name in *[!A-Za-z0-9\ ._+-]*) echo "emulator-lab: LAB_OBF file name $name: letters, digits, space and ._+- only" >&2; exit 1 ;; esac
        [ -f "$obf" ] || { echo "emulator-lab: no OBF file at $obf" >&2; exit 1; }
        case $OBF_NAMES in *"/$name/"*) echo "emulator-lab: LAB_OBF names two files called $name" >&2; exit 1 ;; esac
        OBF_NAMES="$OBF_NAMES$name/"
        set -- "$@" -v "$(realpath "$obf"):/lab-data/obf/$name:ro"
        OBF_COUNT=$((OBF_COUNT + 1))
    done
    IFS=$old_ifs
    set +f
    [ "$OBF_COUNT" -ge 1 ] || { echo "emulator-lab: LAB_OBF lists no file" >&2; exit 1; }
fi
DRIVE_ARGS=
REROUTE_MODE=${LAB_REROUTE:-ok}
case $REROUTE_MODE in ok|fail) ;; *) echo "emulator-lab: LAB_REROUTE is ok or fail" >&2; exit 1 ;; esac
# After LAB_REROUTE=fail's attempt a lab route must still be computed: the run's own
# LAB_ROUTE, else the region's parked position to its guidance destination (the Battle
# Green; Guadalupe Street in Austin).
if [ -n "$ROUTE" ]; then AFTER_ROUTE=$ROUTE
elif [ "$REGION" = austin ]; then AFTER_ROUTE="30.2660,-97.7360 $AUSTIN_DEST"
else AFTER_ROUTE="42.4242,-71.2121 42.4495,-71.2310"; fi
if [ "$REROUTE_MODE" = fail ] && [ "$SCRIPT" != guidance ]; then
    echo "emulator-lab: LAB_REROUTE=fail is for the guidance script" >&2
    exit 1
fi
if [ "$SCRIPT" = guidance ] || [ "$SCRIPT" = voice ] || [ "$SCRIPT" = traffic ]; then
    town=$(if [ "$REGION" = austin ]; then echo austin; else echo lexington; fi)
    if [ "$SCRIPT" = traffic ]; then drive=${LAB_DRIVE:-tools/lab-receiver/drives/traffic.csv}
    elif [ "$REROUTE_MODE" = fail ]; then drive=${LAB_DRIVE:-tools/lab-receiver/drives/$town-return.csv}
    else drive=${LAB_DRIVE:-tools/lab-receiver/drives/$town.csv}; fi
    [ -f "$drive" ] || { echo "emulator-lab: no drive at $drive" >&2; exit 1; }
    cp "$drive" "$out/drive.csv"
    DRIVE_ARGS="--track-file /out/drive.csv --track-speed ${LAB_DRIVE_SPEED:-18}"
fi
# P10: the weather script's receiver side; the stand-in Breezy, never anywhere but this emulator.
WEATHER_ARGS=
if [ "$SCRIPT" = weather ]; then
    WEATHER_ARGS="--weather-mode $WEATHER_MODE --weather-dir /out"
    [ -f "$CACHE_ROOT/breezy-standin/breezy-standin.apk" ] || { echo "emulator-lab: run tools/breezy-standin.sh first" >&2; exit 1; }
    cp "$CACHE_ROOT/breezy-standin/breezy-standin.apk" "$out/breezy-standin.apk"
fi
# P9: the traffic script's receiver side, and the margins a Ford-sized render needs.
TRAFFIC_ARGS=
if [ "$SCRIPT" = traffic ]; then
    TRAFFIC_ARGS="--traffic-mode $TRAFFIC_MODE --offer-layout $OFFER_LAYOUT --eta-out /out/receiver-eta.txt"
fi
MARGIN_ARGS=
if [ -n "${LAB_MARGINS:-}" ]; then
    echo "$LAB_MARGINS" | grep -Eq "^[0-9]+x[0-9]+$" || { echo "emulator-lab: LAB_MARGINS is WxH" >&2; exit 1; }
    MARGIN_ARGS="--margins $LAB_MARGINS"
fi
# P7.6: what NIGHT_DATA says. Unset leaves the receiver at its default, night.
NIGHT_ARGS=
if [ -n "${LAB_NIGHT:-}" ]; then
    case $LAB_NIGHT in day|night|flip:*) ;; *) echo "emulator-lab: LAB_NIGHT is day, night or flip:<seconds>" >&2; exit 1 ;; esac
    [ "$SCRIPT" != daynight ] || { echo "emulator-lab: the daynight script sets NIGHT_DATA itself" >&2; exit 1; }
    [ "$SCRIPT" != controls ] || { echo "emulator-lab: the controls script needs the default night" >&2; exit 1; }
    NIGHT_ARGS="--night $LAB_NIGHT"
fi
# P7.8, P7.9: which way calls reach the calls script's dashboard, and whether the
# emulator needs its modem (and so the IPv6 network the modem simulator dials over).
CALL_ROUTE=${LAB_CALL_ROUTE:-notification}
# P10: the weather tap run's call is a modem call, as the calls script's telecom route.
if [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = tap ]; then CALL_ROUTE=telecom; fi
case $CALL_ROUTE in telecom|notification) ;; *) echo "emulator-lab: LAB_CALL_ROUTE is telecom or notification" >&2; exit 1 ;; esac
MODEM=no
POD_NETWORK=none
# The assistant script's text is confirmed by the modem and its call placed on it.
if { { [ "$SCRIPT" = calls ] || [ "$SCRIPT" = weather ]; } && [ "$CALL_ROUTE" = telecom ]; } || [ "$SCRIPT" = assistant ]; then
    MODEM=yes
    POD_NETWORK=oaa-lab-v6
    podman network exists "$POD_NETWORK" \
        || podman network create --internal --ipv6 --subnet fd0a:a0a0:1::/64 "$POD_NETWORK" > /dev/null
fi
CALL_ARGS=
if [ "$SCRIPT" = calls ]; then
    CALL_ARGS="--call-controls $([ "$CALL_ROUTE" = telecom ] && echo full || echo basic)"
fi
# The scripts that hear a voice: the assistant and card scripts run the real recognizer over
# synthesized clips.
HEARS=0
if [ "$SCRIPT" = assistant ] || [ "$SCRIPT" = card ]; then HEARS=1; fi
# The lab player (tools/lab-player.sh): a launchable player for Resume, and the stand-in
# dialer and messenger for the calls script. Small; copied in beside the app.
if [ -f "$CACHE_ROOT/lab-player/lab-player.apk" ]; then
    cp "$CACHE_ROOT/lab-player/lab-player.apk" "$out/lab-player.apk"
elif [ "$SCRIPT" = calls ] || [ "$SCRIPT" = endroute ] || [ "$SCRIPT" = speech ] || [ "$SCRIPT" = voice ] || [ "$HEARS" = 1 ] \
    || { [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = alert ]; } || [ -n "$POI_AHEAD" ]; then
    echo "emulator-lab: the $SCRIPT script needs the lab player; run tools/lab-player.sh first" >&2
    exit 1
fi
# P8.1: the speech script's engine; an operator-supplied one comes from the cache only. P10:
# the weather alert run speaks too.
SPEAKS=0
if [ "$SCRIPT" = speech ] || [ "$SCRIPT" = voice ] || [ "$HEARS" = 1 ] || { [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = alert ]; } \
    || [ -n "$POI_AHEAD" ]; then SPEAKS=1; fi
# The assistant and card scripts time what the stand-in engine was handed, so they take the
# stand-in unless eSpeak NG is asked for by name.
if [ "$HEARS" = 1 ]; then SPEECH_ENGINE=${LAB_SPEECH_ENGINE:-lab}
elif [ -f "$CACHE_ROOT/tts/espeak-ng.apk" ]; then SPEECH_ENGINE=${LAB_SPEECH_ENGINE:-espeak}; else SPEECH_ENGINE=${LAB_SPEECH_ENGINE:-lab}; fi
case $SPEECH_ENGINE in espeak|lab|none) ;; *) echo "emulator-lab: LAB_SPEECH_ENGINE is espeak, lab or none" >&2; exit 1 ;; esac
if [ "$HEARS" = 1 ] && [ "$SPEECH_ENGINE" = none ]; then
    echo "emulator-lab: the $SCRIPT script needs a speech engine (lab or espeak)" >&2
    exit 1
fi
if [ "$SPEAKS" = 1 ] && [ "$SPEECH_ENGINE" = espeak ]; then
    [ -f "$CACHE_ROOT/tts/espeak-ng.apk" ] || { echo "emulator-lab: no $CACHE_ROOT/tts/espeak-ng.apk" >&2; exit 1; }
    cp "$CACHE_ROOT/tts/espeak-ng.apk" "$out/tts-engine.apk"
fi
# The voice assistant: the speech model and the clips, mounted read-only (lab data, never
# copied into results) and moved into the app from there. The clips are made here, offline,
# when any the scenes use is missing.
if [ "$HEARS" = 1 ]; then
    model=${LAB_WHISPER_MODEL:-$CACHE_ROOT/whisper/ggml-tiny.en.bin}
    [ -f "$model" ] || { echo "emulator-lab: no speech model at $model (LAB_WHISPER_MODEL)" >&2; exit 1; }
    clips=$CACHE_ROOT/voice-clips
    # The clips the script queues, in phrases.tsv's ids.
    if [ "$SCRIPT" = card ]; then needed="dictate-late ans-yes"; else needed="nav-walmart-rockdale-town ans-yes-plain nav-walmart-round-rock ans-second unknown-weather cancel text-john ans-yes call-mom-home"; fi
    for id in $needed; do
        if [ ! -f "$clips/$id.pcm" ]; then
            tools/voice-clips.sh "$clips"
            break
        fi
    done
    for id in $needed; do
        [ -f "$clips/$id.pcm" ] || { echo "emulator-lab: tools/voice-clips.sh made no $clips/$id.pcm" >&2; exit 1; }
    done
    set -- "$@" -v "$(realpath "$model"):/lab-data/whisper-model.bin:ro" -v "$(realpath "$clips"):/lab-data/voice-clips:ro"
fi
# P7.2, P7.3: display choices in the app's own settings file, installed before launch.
PANES=${LAB_PANES:-still}
case $PANES in still|auto) ;; *) echo "emulator-lab: LAB_PANES is still or auto" >&2; exit 1 ;; esac
if [ "$PANES" = still ] || [ -n "${LAB_MARKER:-}" ] || [ -n "${LAB_DIAGNOSTICS:-}" ] || [ "$SCRIPT" = calls ] || [ "$SCRIPT" = speech ] || [ "$SCRIPT" = card ] \
    || [ "$SCRIPT" = voice ] || [ "$SCRIPT" = weather ] || [ "$ALTERNATIVES" = off ]; then
    case ${LAB_MARKER:-blue} in blue|white|yellow|orange|green|red|magenta) ;;
        *) echo "emulator-lab: LAB_MARKER is one of blue white yellow orange green red magenta" >&2; exit 1 ;; esac
    {
        echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>"
        echo "<map>"
        [ -z "${LAB_MARKER:-}" ] || echo "    <string name=\"marker_colour\">$LAB_MARKER</string>"
        [ -z "${LAB_DIAGNOSTICS:-}" ] || echo "    <boolean name=\"diagnostics\" value=\"true\" />"
        # The receiver works out where to press from the arrangement with nothing moving by itself.
        if [ "$PANES" = still ]; then
            for switch in shrink_idle_media hide_empty_tiles grow_map_on_route call_popup; do
                echo "    <boolean name=\"panes_$switch\" value=\"false\" />"
            done
        fi
        [ "$ALTERNATIVES" = on ] || echo "    <boolean name=\"route_show_alternatives\" value=\"false\" />"
        # P7.8, P7.9: both are off by default and are the operator's to turn on.
        if [ "$SCRIPT" = calls ]; then
            echo "    <boolean name=\"notifications_on_dashboard\" value=\"true\" />"
            echo "    <boolean name=\"call_controls\" value=\"true\" />"
        fi
        # P8.1: read aloud is on by default once the tile is; seeded anyway, and Pause media.
        if [ "$SCRIPT" = speech ] || [ "$SCRIPT" = card ]; then
            echo "    <boolean name=\"notifications_on_dashboard\" value=\"true\" />"
            echo "    <boolean name=\"read_aloud\" value=\"true\" />"
            echo "    <string name=\"speech_media\">pause</string>"
        fi
        # P8.2: voice guidance is on by default; seeded on so the first press turns it off.
        if [ "$SCRIPT" = voice ]; then
            echo "    <boolean name=\"voice_guidance\" value=\"true\" />"
            echo "    <string name=\"speech_media\">pause</string>"
        fi
        # P10: the tap run's call reaches the tile the telecom way; the alert run shows over
        # a notification, and speaks with the trip panel's voice toggle as LAB_WEATHER_VOICE.
        if [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = tap ]; then
            echo "    <boolean name=\"notifications_on_dashboard\" value=\"true\" />"
            echo "    <boolean name=\"call_controls\" value=\"true\" />"
        fi
        if [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = alert ]; then
            echo "    <boolean name=\"notifications_on_dashboard\" value=\"true\" />"
            echo "    <boolean name=\"voice_guidance\" value=\"$([ "$WEATHER_VOICE" = on ] && echo true || echo false)\" />"
            echo "    <string name=\"speech_media\">pause</string>"
        fi
        echo "</map>"
    } > "$out/settings.xml"
fi
DESTINATION=0
if [ -n "${LAB_DESTINATION:-}" ]; then DESTINATION=1; fi
pod=openauto-lab-$$
trap 'podman pod rm -f "$pod" > /dev/null 2>&1 || true' EXIT
# Only loopback, shared by the receiver and the emulator; the telecom calls run adds the
# internal IPv6 network above, which has no route out either.
podman pod create --name "$pod" --network "$POD_NETWORK" --userns keep-id > /dev/null

# The receiver, with freshly generated credentials, waiting for the app.
podman run -d --pod "$pod" --name "$pod-receiver" --security-opt label=disable \
  -v "$work:/receiver" -v "$out:/out" "$RECEIVER_IMAGE" sh -ec '
    cd /out
    openssl req -x509 -newkey rsa:2048 -sha256 -nodes -days 7 \
        -subj "/CN=HeadLink lab receiver" \
        -keyout receiver-key.pem -out receiver-cert.pem 2>/dev/null
    export OAA_LAB_CERT_PEM=/out/receiver-cert.pem OAA_LAB_KEY_PEM=/out/receiver-key.pem
    # Caught rather than left to -e: a failed check is when the frames matter most.
    status=0
    openssl x509 -in receiver-cert.pem -noout -fingerprint -sha256 \
        | sed "s/.*=//; s/://g" | tr "A-F" "a-f" > receiver-fingerprint.txt
    /receiver/build/lab-receiver --listen 127.0.0.1:5288 --request-version 1.1 --projection \
        --script '"$(case $SCRIPT in osmand|settings) echo none ;; *) echo "$SCRIPT" ;; esac)"' --timeout-ms '"$((PROJECTION_MS + 120000))"' --hold-ms 2000 --tolerance 24 \
        --video-config '"${LAB_VIDEO_CONFIG:-800x480}"' \
        '"$([ "$AUDIO" = 1 ] && echo '--audio --audio-out /out/audio.pcm')"' \
        '"$([ "$NAVIGATION" = 1 ] && echo "--navigation --navigation-cluster $NAVIGATION_CLUSTER --navigation-expect $NAVIGATION_EXPECT --navigation-lanes $([ "$NAVIGATION_LANES" = 1 ] && echo any || echo none)")"' \
        '"$([ -n "${LAB_SENSORS:-all}" ] && echo "--sensors ${LAB_SENSORS:-all}")"' \
        '"$([ -n "${LAB_TRACK:-}" ] && echo '--track')"' '"$DRIVE_ARGS"' '"$NIGHT_ARGS"' '"$CALL_ARGS"' \
        '"$TRAFFIC_ARGS"' '"$MARGIN_ARGS"' '"$WEATHER_ARGS"' '"$POSITION_ARGS"' '"$POI_ARGS"' '"$CONGESTION_ARGS"' \
        --trace /out/receiver-trace.jsonl --video-out /out/video.h264 > /out/receiver.txt 2> /out/receiver-err.txt \
        || status=$?
    echo "receiver_exit=$status" >> /out/receiver.txt
    if [ -s /out/video.h264 ]; then
        ffmpeg -v error -xerror -i /out/video.h264 -f null - > /out/ffmpeg.txt 2>&1
        echo "ffmpeg_exit=$? video_bytes=$(wc -c < /out/video.h264)" >> /out/ffmpeg.txt
        mkdir -p /out/frames
        # A picture a second from the app-encoded stream, as projection evidence.
        ffmpeg -v error -i /out/video.h264 -vf fps=1 /out/frames/%03d.png >> /out/ffmpeg.txt 2>&1 || true
        # P10: the pictures the weather, POI, assistant and card scripts named, whole, for the
        # renders. The receiver counts decoded pictures from one, ffmpeg from zero; -nostdin
        # keeps ffmpeg from eating the next line this loop reads.
        grep -E "^receiver_(weather|poi|assistant|card)=render " /out/receiver.txt | while read -r line; do
            name=$(echo "$line" | sed "s/^receiver_[a-z]*=render \([^ ]*\) .*/\1/")
            n=$(echo "$line" | sed "s/.* picture=\([0-9]*\).*/\1/")
            mkdir -p /out/renders
            ffmpeg -nostdin -v error -i /out/video.h264 -vf "select=eq(n\,$((n - 1)))" -vsync 0 -frames:v 1 "/out/renders/$name.png" \
                >> /out/ffmpeg.txt 2>&1 || true
        done
    fi
    exit $status
  ' > /dev/null

name=openauto-emulator-lab-$$
status=0
podman run --rm --pod "$pod" --name "$name" --security-opt label=disable \
  --passwd-entry '$USERNAME:*:$UID:$GID:$NAME:/tmp:/bin/sh' \
  -v "$PWD:/workspace" -w /workspace -v "$CACHE_ROOT/cargo:/cache/cargo" -e CARGO_HOME=/cache/cargo \
  -v "$CACHE_ROOT/sources:/cache/sources:ro" --device /dev/kvm \
  -v "$CACHE_ROOT/android-user:/cache/android-user" -e ANDROID_USER_HOME=/cache/android-user \
  -v "$CACHE_ROOT/emulator-avd:/cache/avd" -e ANDROID_AVD_HOME=/cache/avd \
  -e ANDROID_EMULATOR_HOME=/cache/avd -e ANDROID_SDK_ROOT=/opt/android-sdk \
  -e PROJECTION_MS="$PROJECTION_MS" -e SOFTWARE_ENCODER="${LAB_SOFTWARE_ENCODER:-false}" \
  -e AUDIO="$AUDIO" -e NAVIGATION="$NAVIGATION" -e NAVIGATION_FORCE="$NAVIGATION_FORCE" \
  -e NAVIGATION_LANES="$NAVIGATION_LANES" \
  -e NAVIGATION_CLUSTER="$NAVIGATION_CLUSTER" -e REROUTE_MODE="$REROUTE_MODE" -e AFTER_ROUTE="$AFTER_ROUTE" \
  -e LAB_SENSORS="${LAB_SENSORS:-all}" -e SCRIPT="$SCRIPT" -e ROUTE="$ROUTE" -e OSMAND_EXPECT="$OSMAND_EXPECT" \
  -e DESTINATION="$DESTINATION" -e NAVIGATION_SCRIPT="$NAVIGATION_SCRIPT" \
  -e GUIDE_DEST="${LAB_GUIDE_DEST:-$(if [ "$REGION" = austin ]; then echo $AUSTIN_DEST; elif [ "$SCRIPT" = traffic ]; then echo 42.35510,-71.06560; else echo 42.44950,-71.23100; fi)}" \
  -e AUSTIN_DEST="$AUSTIN_DEST" \
  -e POI_AHEAD="$POI_AHEAD" -e OBF_COUNT="$OBF_COUNT" \
  -e LAB_FAVORITES="${LAB_FAVORITES:-}" -e LAB_RECENT="${LAB_RECENT:-}" -e LAB_SCREENS="${LAB_SCREENS:-}" \
  -e LAB_REORDER="${LAB_REORDER:-}" -e LAB_WIRELESS_TCP="${LAB_WIRELESS_TCP:-}" \
  -e CALL_ROUTE="$CALL_ROUTE" -e MODEM="$MODEM" -e SPEECH_ENGINE="$SPEECH_ENGINE" \
  -e TRAFFIC_MODE="$TRAFFIC_MODE" -e OFFER_LAYOUT="$OFFER_LAYOUT" -e TRAFFIC_KEY="$TRAFFIC_KEY" -e ALTERNATIVES="$ALTERNATIVES" \
  -e TRAFFIC_SELECTION="$TRAFFIC_SELECTION" -e TRAFFIC_TANDEM="$TRAFFIC_TANDEM" -e TOMTOM_KEY="$TOMTOM_KEY" \
  -e WEATHER_MODE="$WEATHER_MODE" -e WEATHER_VOICE="$WEATHER_VOICE" -e SPEAKS="$SPEAKS" -e HEARS="$HEARS" \
  -e CONGESTION_EXPECT="$CONGESTION_EXPECT" -e CONGESTION_RESTART="$CONGESTION_RESTART" \
  $LAB_APK_MOUNT $LAB_NATIVE_MOUNT \
  "$@" -v "$out:/out" "$EMULATOR_IMAGE" sh -eu -c '
    package=com.jw6ventures.headlink
    log() { echo "emulator-lab: $*"; }
    # The newest *session* report. Wireless probe and link reports share the folder and
    # can start in the same second as a session, when the name alone no longer orders them.
    session_report() {
        adb shell run-as $package grep -rl "^report_format=" files/reports 2>/dev/null | tr -d "\r" | sed "s|.*/||" | sort | tail -n 1
    }
    fail() {
        echo "emulator-lab: FAIL $*" >&2
        # The assistant receiver waits for this to end its session; without it a failure
        # here would hold the run until the projection limit.
        [ "$SCRIPT" = assistant ] && date +%s%3N > /out/assistant-done
        [ "$SCRIPT" = card ] && touch /out/card-go-reply /out/card-go-grouped /out/card-go-off /out/card-go-done
        timeout 20 adb logcat -d > /out/logcat.txt 2>&1 || true
        # The saved report says why the app gave up, which logcat does not: this source
        # records its reasons in the report rather than in the system log.
        last=$(session_report)
        [ -n "$last" ] && adb exec-out run-as $package cat "files/reports/$last" > /out/app-report.txt 2>/dev/null
        exit 1
    }

    # LAB_NATIVE_TREE: the native library from another tree, built in that tree.
    native=/workspace
    [ -d /native ] && native=/native
    (
        cd $native
        tools/openssl-build.sh x86_64-linux-android
        . tools/openssl-env.sh
        cargo build -p aap-jni --release --target x86_64-linux-android --offline --locked 2>&1 | tail -n 1
    )
    [ "$native" = /workspace ] || log "native library built from LAB_NATIVE_TREE"
    # The assistant and card scripts: whisper.cpp for x86_64 Android, built from this workspace into
    # target/whisper/x86_64-linux-android (the build removes its output before it starts, so
    # a failed build leaves no library behind).
    if [ "$HEARS" = 1 ]; then
        tools/whisper-build.sh x86_64-linux-android 2>&1 | tail -n 1
        [ -f target/whisper/x86_64-linux-android/libwhisper_jni.so ] || fail "tools/whisper-build.sh x86_64-linux-android made no library"
    fi

    work=$(mktemp -d)
    if [ -f /lab-input/app.apk ]; then
        cp /lab-input/app.apk "$work/unsigned.apk"
        log "APK from LAB_APK"
    else
        cp app/build/outputs/apk/debug/app-debug.apk "$work/unsigned.apk"
    fi
    # The APK ships arm64-v8a only, so the emulator copy gets x86_64 builds of both
    # native libraries injected: the one from this project, and the VTM tessellator.
    # Without the second the dashboard still runs and reports that the map did not
    # load, which is the degradation path rather than the map itself.
    # NOTE: no apostrophes anywhere in this container script. It is one single-quoted
    # sh -c argument, so a stray quote ends it and everything after is silently lost.
    vtm_natives=/cache/sources/vtm-android-0.25.0-natives-x86_64.jar
    python3 -c "import sys, zipfile
with zipfile.ZipFile(sys.argv[1], \"a\") as apk:
    apk.write(sys.argv[2], \"lib/x86_64/libaap_jni.so\", compress_type=zipfile.ZIP_STORED)
    if len(sys.argv) > 3:
        with zipfile.ZipFile(sys.argv[3]) as natives:
            apk.writestr(
                zipfile.ZipInfo(\"lib/x86_64/libvtm-jni.so\"),
                natives.read(\"lib/x86_64/libvtm-jni.so\"),
                compress_type=zipfile.ZIP_STORED,
            )
" "$work/unsigned.apk" $native/target/x86_64-linux-android/release/libaap_jni.so \
        $([ -f "$vtm_natives" ] && echo "$vtm_natives")
    # The assistant script: the recognizer beside libaap_jni, as lib/x86_64/libwhisper_jni.so.
    if [ "$HEARS" = 1 ]; then
        python3 -c "import sys, zipfile
with zipfile.ZipFile(sys.argv[1], \"a\") as apk:
    apk.write(sys.argv[2], \"lib/x86_64/libwhisper_jni.so\", compress_type=zipfile.ZIP_STORED)
" "$work/unsigned.apk" target/whisper/x86_64-linux-android/libwhisper_jni.so
        log "whisper.cpp for x86_64 injected"
    fi
    zipalign -f -P 16 4 "$work/unsigned.apk" "$work/aligned.apk"
    apksigner sign --ks /cache/android-user/debug.keystore --ks-pass pass:android \
        --key-pass pass:android --out /out/lab.apk "$work/aligned.apk"

    rm -rf /cache/avd/smoke.avd /cache/avd/smoke.ini
    mkdir -p /cache/avd/smoke.avd
    printf "avd.ini.encoding=UTF-8\npath=/cache/avd/smoke.avd\ntarget=android-36\n" > /cache/avd/smoke.ini
    printf "%s\n" "AvdId=smoke" "abi.type=x86_64" "hw.cpu.arch=x86_64" \
        "image.sysdir.1=system-images/android-36/default/x86_64/" "tag.id=default" \
        "hw.ramSize=3072" "disk.dataPartition.size=2G" "hw.lcd.width=720" "hw.lcd.height=1280" \
        "hw.lcd.density=320" "hw.keyboard=yes" "hw.gpu.enabled=yes" "hw.gpu.mode=swangle_indirect" \
        "hw.gsmModem=$MODEM" "hw.gps=no" "hw.sensors.proximity=no" \
        > /cache/avd/smoke.avd/config.ini

    emulator -avd smoke -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data \
        -gpu swangle_indirect -feature -Vulkan $([ "$MODEM" = yes ] || echo -feature -ModemSimulator) -accel on -no-metrics \
        > /out/emulator.txt 2>&1 &
    emulator=$!
    # One way out for every exit, pass or fail: stop the sampler, the logcat reader, the
    # stand-in and the emulator, whichever were started, and keep the adb server transport
    # trace (P9: a dropped adb link, which the projection rides by adb reverse, shows which
    # side closed it; docs/verification.md).
    cleanup() {
        for pid in ${toplog:-} ${breezylog:-} ${playerlog:-} ${standin:-} ${emulator:-}; do kill "$pid" 2>/dev/null || true; done
        cp /tmp/adb.*.log /out/ 2>/dev/null || true
    }
    trap cleanup EXIT
    if [ "$SCRIPT" = traffic ]; then
        ADB_TRACE=transport adb start-server > /dev/null 2>&1
    else
        adb start-server > /dev/null 2>&1
    fi
    booted=
    for _ in $(seq 240); do
        if [ "$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d "\r")" = 1 ]; then booted=1; break; fi
        kill -0 $emulator 2>/dev/null || { tail -n 30 /out/emulator.txt >&2; fail "emulator exited"; }
        sleep 2
    done
    [ -n "$booted" ] || fail "emulator did not boot"
    log "booted: $(adb shell getprop ro.build.fingerprint | tr -d "\r")"
    timeout 30 adb root > /out/adb-root.txt 2>&1 || fail "adb root: $(cat /out/adb-root.txt)"
    sleep 3
    timeout 60 adb wait-for-device || fail "device not back after adb root"
    adb shell setprop debug.checkjni 1 || fail "setprop debug.checkjni"
    for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
        adb shell settings put global $setting 0
    done

    # P10: the stand-in Breezy first, so its READ_PROVIDER permission exists when the app,
    # which asks for it, is installed; granted after, as the operator would with pm grant.
    breezy=org.breezyweather
    if [ "$SCRIPT" = weather ]; then
        adb install /out/breezy-standin.apk > /out/install-breezy.txt 2>&1 || { cat /out/install-breezy.txt >&2; fail "stand-in Breezy install"; }
        log "stand-in Breezy installed (emulator only)"
    fi
    adb install /out/lab.apk > /out/install.txt 2>&1 || { cat /out/install.txt >&2; fail install; }
    adb shell pm grant $package android.permission.POST_NOTIFICATIONS
    # The assistant script: the CPU the x86_64 whisper build needs (SpeechCpu checks the same
    # flags before loading it), the permissions the operator grants on the phone, and two
    # contacts through the contacts provider: John Smith with a mobile number, and Mom with a
    # mobile and a home number (Phone.TYPE_MOBILE 2, TYPE_HOME 1), neither primary.
    if [ "$SCRIPT" = assistant ]; then
        flags=$(adb shell grep -m 1 "^flags" /proc/cpuinfo | tr -d "\r")
        echo "$flags" > /out/emulator-cpu-flags.txt
        for flag in ssse3 sse4_1 sse4_2 popcnt; do
            echo "$flags" | grep -qw $flag || fail "the emulator CPU lacks $flag, which the x86_64 whisper build needs"
        done
        for permission in READ_CONTACTS SEND_SMS CALL_PHONE; do
            adb shell pm grant $package android.permission.$permission || fail "grant $permission"
        done
        contact() { # display name, then kind:number pairs
            adb shell content insert --uri content://com.android.contacts/raw_contacts --bind starred:i:0 > /dev/null 2>&1 \
                || fail "raw contact for $1"
            id=$(adb shell content query --uri content://com.android.contacts/raw_contacts --projection _id \
                | sed -n "s/.*_id=\([0-9]*\).*/\1/p" | sort -n | tail -n 1)
            [ -n "$id" ] || fail "no raw contact id for $1"
            adb shell content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$id \
                --bind mimetype:s:vnd.android.cursor.item/name --bind "\"data1:s:$1\"" > /dev/null 2>&1 || fail "name of $1"
            name=$1
            shift
            for phone in "$@"; do
                adb shell content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$id \
                    --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:${phone#*:} --bind data2:i:${phone%%:*} \
                    > /dev/null 2>&1 || fail "a number of $name"
            done
        }
        contact "John Smith" 2:+15125550100
        contact Mom 2:+15125550111 1:+15125550122
        phones=$(adb shell content query --uri content://com.android.contacts/data/phones --projection _id | grep -c "^Row:" || true)
        [ "$phones" = 3 ] || fail "the contacts provider holds $phones phone numbers, not the 3 added"
        log "permissions granted; two contacts with three numbers added"
    fi
    # The stand-in scenario, as its ScenarioReceiver answers it: "scenario <name>".
    breezy_scenario() {
        adb shell am broadcast --include-stopped-packages -n $breezy/.ScenarioReceiver --es scenario "$1" > /out/breezy-scenario.txt 2>&1 || true
        grep -q "scenario $1" /out/breezy-scenario.txt || fail "the stand-in did not take scenario $1: $(cat /out/breezy-scenario.txt)"
        log "stand-in scenario $1"
    }
    if [ "$SCRIPT" = weather ]; then
        adb shell pm grant $package $breezy.READ_PROVIDER || fail "grant $breezy.READ_PROVIDER"
        case $WEATHER_MODE in stale|unsupported) breezy_scenario $WEATHER_MODE ;; *) breezy_scenario show ;; esac
    fi
    labplayer=com.jw6ventures.headlink.labplayer
    if [ -f /out/lab-player.apk ]; then
        adb install /out/lab-player.apk > /out/install-lab-player.txt 2>&1 || { cat /out/install-lab-player.txt >&2; fail "lab player install"; }
        adb shell pm grant $labplayer android.permission.POST_NOTIFICATIONS
        log "lab player installed"
    fi
    if [ "$SCRIPT" = calls ] || [ "$SCRIPT" = speech ] || [ "$SCRIPT" = card ] || { [ "$SCRIPT" = weather ] && { [ "$WEATHER_MODE" = tap ] || [ "$WEATHER_MODE" = alert ]; }; }; then
        # P7.8: what the operator does once in system Settings.
        adb shell cmd notification allow_listener $package/$package.MediaAccessService || fail "notification access"
        # P7.9: what the operator runs once from a computer (CallControl.GRANT_COMMAND).
        if [ "$CALL_ROUTE" = telecom ]; then
            adb shell appops set --user 0 $package MANAGE_ONGOING_CALLS allow || fail "appops"
            log "MANAGE_ONGOING_CALLS: $(adb shell appops get --user 0 $package MANAGE_ONGOING_CALLS | tr -d "\r")"
        fi
    fi
    # P8.1: which engines the image has, and the operator-supplied one if the cache had it.
    if [ "$SPEAKS" = 1 ]; then
        if [ "$SPEECH_ENGINE" = espeak ]; then
            adb install /out/tts-engine.apk > /out/install-tts.txt 2>&1 || { cat /out/install-tts.txt >&2; fail "speech engine install"; }
            engine=$(aapt2 dump packagename /out/tts-engine.apk 2>/dev/null | tr -d "\r")
            [ -n "$engine" ] && adb shell settings put secure tts_default_synth "$engine"
            log "speech engine installed from the cache: $engine"
        elif [ "$SPEECH_ENGINE" = lab ]; then
            adb shell pm enable $labplayer/.LabSpeechEngine > /dev/null || fail "enable the lab speech engine"
            adb shell settings put secure tts_default_synth $labplayer
            log "speech engine: the lab player stand-in (silent)"
        else
            log "no speech engine; the degraded path is checked"
        fi
        adb shell cmd package query-services --user 0 -a android.intent.action.TTS_SERVICE > /out/tts-services.txt 2>&1 || true
        log "speech engines on the image: $(grep -c "packageName=" /out/tts-services.txt || true)"
    fi
    # P7.2, P7.3: the seeded display choices, in place before the app first starts, so the
    # file it loads is this one. Owned and labelled as the app would have written it.
    if [ -f /out/settings.xml ]; then
        adb push /out/settings.xml /data/local/tmp/settings.xml > /dev/null 2>&1 || fail "settings push"
        uid=$(adb shell stat -c %u /data/data/$package | tr -d "\r")
        adb shell "mkdir -p /data/data/$package/shared_prefs \
            && chown $uid:$uid /data/data/$package/shared_prefs && chmod 771 /data/data/$package/shared_prefs \
            && cp /data/local/tmp/settings.xml /data/data/$package/shared_prefs/settings.xml \
            && chown $uid:$uid /data/data/$package/shared_prefs/settings.xml \
            && chmod 660 /data/data/$package/shared_prefs/settings.xml \
            && restorecon -R /data/data/$package/shared_prefs \
            && rm -f /data/local/tmp/settings.xml" || fail "settings install"
        log "settings seeded: $(tr -d "\n" < /out/settings.xml)"
    fi
    # P11: the OsmAnd maps, the app only map and routing data, in files/lab-obf/: a debug
    # build reads them beside the maps folder, whose grant cannot be scripted. There is no
    # download path (APP10), so the lab supplies them as the operator would supply the folder.
    # Moved, not copied, from the staging push: one copy on the small data partition.
    for obf in /lab-data/obf/*.obf; do
        [ -f "$obf" ] || continue
        name=$(basename "$obf")
        adb push "$obf" "/data/local/tmp/$name" > /dev/null 2>&1 || fail "OBF push"
        uid=$(adb shell stat -c %u /data/data/$package | tr -d "\r")
        adb shell "mkdir -p /data/data/$package/files/lab-obf \
            && mv \"/data/local/tmp/$name\" \"/data/data/$package/files/lab-obf/$name\" \
            && chown -R $uid:$uid /data/data/$package/files/lab-obf \
            && restorecon -R /data/data/$package/files" || fail "OBF install"
        log "OBF installed: $(adb shell stat -c %s "\"/data/data/$package/files/lab-obf/$name\"" | tr -d "\r") bytes"
    done
    # P11.5: the POI buttons the projection lights at its start (debug builds).
    if [ -f /out/lab-poi ]; then
        uid=$(adb shell stat -c %u /data/data/$package | tr -d "\r")
        adb push /out/lab-poi /data/local/tmp/lab-poi > /dev/null 2>&1 || fail "lab-poi push"
        adb shell "mkdir -p /data/data/$package/files && mv /data/local/tmp/lab-poi /data/data/$package/files/lab-poi \
            && chown $uid:$uid /data/data/$package/files /data/data/$package/files/lab-poi \
            && restorecon -R /data/data/$package/files" || fail "lab-poi install"
        log "POI buttons to light: $(cat /out/lab-poi)"
    fi
    # The assistant script: the speech model as files/lab-speech-model.bin, which a debug
    # build uses when no model has been chosen (SpeechModel.file). Moved, not copied.
    if [ "$HEARS" = 1 ]; then
        uid=$(adb shell stat -c %u /data/data/$package | tr -d "\r")
        adb push /lab-data/whisper-model.bin /data/local/tmp/lab-speech-model.bin > /dev/null 2>&1 || fail "speech model push"
        adb shell "mkdir -p /data/data/$package/files \
            && mv /data/local/tmp/lab-speech-model.bin /data/data/$package/files/lab-speech-model.bin \
            && chown $uid:$uid /data/data/$package/files /data/data/$package/files/lab-speech-model.bin \
            && restorecon -R /data/data/$package/files" || fail "speech model install"
        log "speech model installed: $(adb shell stat -c %s /data/data/$package/files/lab-speech-model.bin | tr -d "\r") bytes"
    fi
    adb logcat -c
    # P10: every query the stand-in Breezy answers, for the whole attempt, whatever the
    # logcat buffer keeps.
    if [ "$SCRIPT" = weather ]; then
        adb logcat -v time -s BreezyStandin:I > /out/breezy-standin-log.txt 2>&1 &
        breezylog=$!
    fi
    # The assistant script: what the stand-in engine is handed, by length, for the whole attempt.
    if [ "$HEARS" = 1 ]; then
        adb logcat -v time -s OaaLabPlayer:I > /out/lab-player-speech.txt 2>&1 &
        playerlog=$!
    fi
    # P9: the traffic runs search for minutes while projecting. A logcat buffer the whole
    # run fits in, the vCPUs, and every 10 s the busiest threads, for a session that drops.
    if [ "$SCRIPT" = traffic ]; then
        adb logcat -G 32M > /dev/null 2>&1 || true
        log "guest: $(adb shell nproc | tr -d "\r") vCPUs, $(adb shell sed -n 1p /proc/meminfo | tr -s " " | tr -d "\r")"
        ( while :; do echo "== $(date -u +%H:%M:%S)"; timeout 20 adb shell top -b -H -n 1 -m 15 2>&1 | tr -d "\r"; sleep 10; done ) > /out/top.txt 2>&1 &
        toplog=$!
    fi

    # The app reaches the receiver through adbd, so the APK needs no network permission.
    adb reverse localabstract:openauto-lab tcp:5288 || fail "adb reverse"
    log "adb reverse localabstract:openauto-lab -> tcp:5288"
    # P9: the stand-in HERE server, on the pod loopback the emulator reaches as 10.0.2.2. It
    # runs for the whole attempt, off included, since what it counts is every connection.
    if [ "$SCRIPT" = traffic ] || [ "$SCRIPT" = osmand ]; then
        case $SCRIPT:$TRAFFIC_MODE in osmand:*) first=austin ;; *:closure) first=side ;; *) first=a ;; esac
        python3 tools/here-standin/here-standin.py --port 8765 --scenarios tools/here-standin/scenarios \
            --state /out/here --key "$TRAFFIC_KEY" --tomtom-key "$TOMTOM_KEY" --scenario $first > /out/here-standin.txt 2>&1 &
        standin=$!
        sleep 1
        kill -0 $standin 2>/dev/null || fail "the stand-in HERE server did not start: $(cat /out/here-standin.txt)"
        log "stand-in HERE server on 127.0.0.1:8765, scenario $first"
    fi

    # First launch prepares the source identity (RSA key generation).
    adb shell am start -W -n $package/.ConnectionActivity > /out/launch.txt
    grep -q "Status: ok" /out/launch.txt || { cat /out/launch.txt >&2; fail launch; }
    ready=
    for _ in $(seq 180); do
        [ "$(adb shell run-as $package ls files/identity 2>/dev/null | tr -d "\r")" = source-identity.pem ] && { ready=1; break; }
        sleep 1
    done
    [ -n "$ready" ] || fail "source identity was not prepared"

    # The lab transport is a debug-build intent extra; a vehicle attempt never uses it.
    adb shell am start -n $package/.ConnectionActivity \
        --es lab_socket openauto-lab --es lab_stop_after projection \
        ${LAB_WIRELESS_TCP:+--es lab_wireless_tcp $LAB_WIRELESS_TCP} \
        --ez lab_software_encoder "$SOFTWARE_ENCODER" \
        --ez lab_audio "$([ "$AUDIO" = 1 ] && echo true || echo false)" \
        --ez lab_navigation "$([ "$NAVIGATION" = 1 ] && echo true || echo false)" \
        --ez lab_navigation_force "$([ "$NAVIGATION_FORCE" = 1 ] && echo true || echo false)" \
        --ez lab_navigation_lanes "$([ "$NAVIGATION_LANES" = 1 ] && echo true || echo false)" \
        --ez lab_navigation_script "$([ "$NAVIGATION_SCRIPT" = 1 ] && echo true || echo false)" \
        --ez lab_congestion_restart "$CONGESTION_RESTART" \
        --es lab_sensors "${LAB_SENSORS:-all}" \
        $([ "$SPEAKS" = 1 ] && echo "--ez lab_speech_bluetooth true") \
        $([ "$SCRIPT" = assistant ] && echo "--es lab_voice_parts destinations,text,call,media") \
        $([ "$SCRIPT" = card ] && echo "--es lab_voice_parts reply") \
        $([ "$SCRIPT" = weather ] && echo "--ez lab_weather $([ "$WEATHER_MODE" = off ] && echo false || echo true) \
            --ez lab_weather_speak true --es lab_weather_level severe") \
        ${LAB_FAVORITES:+--es lab_favorites "\"$LAB_FAVORITES\""} \
        ${LAB_RECENT:+--es lab_recent "\"$LAB_RECENT\""} \
        $({ [ "$SCRIPT" = traffic ] || [ "$SCRIPT" = osmand ]; } && echo "--ez lab_traffic false \
            --es lab_traffic_url http://10.0.2.2:8765 --es lab_traffic_key $TRAFFIC_KEY --ei lab_traffic_refresh 5 \
            --ei lab_traffic_limit 4500 --ez lab_traffic_reset true --es lab_offer_layout $OFFER_LAYOUT \
            --es lab_traffic_selection $TRAFFIC_SELECTION --es lab_traffic_tandem $TRAFFIC_TANDEM \
            --es lab_traffic_tomtom_key $TOMTOM_KEY") \
        --el lab_projection_ms "$PROJECTION_MS" > /out/lab-intent.txt 2>&1 || fail "lab intent"
    log "lab projection attempt started (${PROJECTION_MS} ms)"

    # P7.7: the stage is read from the saved report, not the screen. The report is
    # rewritten on every session event; the phone screen now says the status in words on
    # Home, and the old Stage line lives on the Diagnostics tab, which a lab run never
    # opens. Its event log gets one "stage=X" line per change and keeps it, so a stage is
    # seen even if it has already passed by the next poll; the [attempt] section holds
    # the current stage as a line of its own, "stage=X" and nothing else.
    report() {
        latest=$(session_report)
        [ -n "$latest" ] || return 0
        adb exec-out run-as $package cat "files/reports/$latest" 2>/dev/null || true
    }
    # The phone screen through uiautomator (P7.7, P8.3). tap_text taps the node whose
    # text starts with $1: the first in the view tree, or with $2=last the last one, which
    # for a tab label is the tab bar below the page. A button may be drawn in capitals, so
    # the P8.3 helpers match any case.
    dump() {
        adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || return 1
        adb exec-out cat /sdcard/ui.xml 2>/dev/null | tr ">" "\n"
    }
    tap_text() {
        nodes=$(dump | grep "text=\"$1" || true)
        if [ "${2:-first}" = last ]; then node=$(echo "$nodes" | tail -n 1); else node=$(echo "$nodes" | head -n 1); fi
        box=$(echo "$node" | sed -n "s/.*bounds=\"\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]\".*/\1 \2 \3 \4/p")
        [ -n "$box" ] || return 1
        set -- $box
        adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
        sleep 1
    }
    tap_texti() {
        node=$(dump | grep -i "text=\"$1" | head -n 1)
        box=$(echo "$node" | sed -n "s/.*bounds=\"\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]\".*/\1 \2 \3 \4/p")
        [ -n "$box" ] || return 1
        set -- $box
        adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
        sleep 1
    }
    shot() { adb exec-out screencap -p > "/out/screen-$1.png"; }
    swipe_up() { adb shell input swipe 360 1000 360 250 300; sleep 1; }
    # Scrolls until the node whose text starts with $1 (any case) sits in the middle of the
    # screen, clear of the app bar and the tab bar. The dump lists nodes scrolled out of
    # sight too, so being in it is not enough; short swipes, so none is jumped over.
    scroll_to() {
        for _ in $(seq 14); do
            box=$(dump | grep -i "text=\"$1" | head -n 1 \
                | sed -n "s/.*bounds=\"\[[0-9]*,\([0-9]*\)\]\[[0-9]*,\([0-9]*\)\]\".*/\1 \2/p")
            if [ -n "$box" ]; then
                top=${box% *}
                bottom=${box#* }
                y=$(( (top + bottom) / 2 ))
                if [ "$top" -lt "$bottom" ] && [ "$y" -ge 300 ] && [ "$y" -le 950 ]; then return 0; fi
                if [ "$y" -lt 300 ]; then adb shell input swipe 360 500 360 850 400; sleep 1; continue; fi
            fi
            adb shell input swipe 360 850 360 500 400
            sleep 1
        done
        return 1
    }
    # Whether the switch labelled $1 is on: true or false.
    checked() {
        dump | grep "text=\"$1\"" | head -n 1 | sed -n "s/.* checked=\"\([a-z]*\)\".*/\1/p"
    }
    # Whether any node text on screen contains $1.
    on_screen() {
        dump | grep -q "text=\"[^\"]*$1"
    }
    # P8.3: Maps and routing, scrolled to its Voice guidance card.
    voice_card() {
        tap_text Maps last || return 1
        scroll_to "Speak turn prompts"
    }
    projecting=
    for _ in $(seq 120); do
        if report | grep -q " stage=PROJECTING "; then projecting=1; break; fi
        sleep 1
    done
    [ -n "$projecting" ] || { adb exec-out screencap -p > /out/not-projecting.png; fail "the app never reached PROJECTING"; }
    log "app reached PROJECTING"
    adb exec-out screencap -p > /out/projecting.png
    computed() {
        report | grep -c "route computed in" || true
    }
    # Asked for only now, so the search runs while frames are being rendered and encoded.
    if [ "$SCRIPT" = guidance ] || [ "$SCRIPT" = endroute ] || [ "$SCRIPT" = voice ] || [ "$SCRIPT" = traffic ]; then
        # P6.5: one destination, shared as OsmAnd shares it, while the vehicle is parked
        # at the start of the drive. The receiver pulls away when the cluster goes active
        # (guidance), or presses End route on the trip panel (endroute, P7.4).
        # LAB_GUIDE_DEST="lat,lon" sends another destination with a LAB_DRIVE of its own;
        # the arrival and re-route checks are written for the default and will not pass.
        glat=${GUIDE_DEST%,*}
        glon=${GUIDE_DEST#*,}
        text="Location: geo:$glat,$glon?z=16&q=$glat,$glon(Guidemarker Green)
https://osmand.net/map?pin=$glat,$glon#16/$glat/$glon"
        adb shell am start -W -a android.intent.action.SEND -t text/plain -n $package/.DestinationActivity \
            --es android.intent.extra.TEXT "\"$text\"" > /out/lab-destination.txt 2>&1 || fail "SEND intent"
        routed=
        for _ in $(seq 180); do
            if [ "$(computed)" -ge 1 ]; then routed=1; break; fi
            sleep 1
        done
        [ -n "$routed" ] || fail "no route came back for the shared destination"
        # Setting it is what records it, before any of the drive (the event log is bounded, so
        # this line is looked for now; the guidance checks look for changes after it).
        report | grep -q "recent destination recorded (" || fail "the shared destination was not recorded as a recent one"
        log "route computed; the receiver drives once the cluster is active"
        if [ "$REROUTE_MODE" = fail ]; then
            # The debug build own hook (Routing.labFailFor): to the end of this attempt every
            # search fails with an ordinary error, never a coverage refusal, which would stop
            # re-routes.
            adb shell am start -n $package/.ConnectionActivity --ez lab_routes_fail true \
                > /out/lab-routes-fail.txt 2>&1 || fail "lab intent: routes fail"
            failing=
            for _ in $(seq 20); do
                if report | grep -q "lab routing fails every search"; then failing=1; break; fi
                sleep 1
            done
            [ -n "$failing" ] || fail "the app never said its searches fail"
            log "every route search fails from here: each re-route fails"
        fi
        if [ "$SCRIPT" = endroute ]; then
            # P7.4a: the next route after End route. Once the app has noted the press, and
            # after the receiver has watched the cluster stay clear and pressed Resume, the
            # same destination is shared again. The receiver checks that route asked for
            # the cluster again before using it, then presses End route a second time.
            pressed=
            for _ in $(seq 120); do
                if report | grep -q "dashboard end route pressed"; then pressed=1; break; fi
                sleep 1
            done
            [ -n "$pressed" ] || fail "End route was never pressed"
            sleep 10
            adb shell am start -W -a android.intent.action.SEND -t text/plain -n $package/.DestinationActivity \
                --es android.intent.extra.TEXT "\"$text\"" > /out/lab-destination-again.txt 2>&1 || fail "second SEND intent"
            routed=
            for _ in $(seq 180); do
                if [ "$(computed)" -ge 2 ]; then routed=1; break; fi
                sleep 1
            done
            [ -n "$routed" ] || fail "no route came back for the destination shared after End route"
            log "second route computed after End route"
        fi
        if [ "$SCRIPT" = voice ]; then
            # P8.3: the phone Voice guidance card, on screen through the drive, so its
            # switch can be seen to follow the trip panel toggle.
            voice_card || fail "no Voice guidance card on the phone"
            # P8.2: each press of the toggle is saved at once, like day/night, so the saved
            # file is read after each: off after the first, on after the second.
            for state in off on; do
                noted=
                for _ in $(seq 150); do
                    if report | grep -q "dashboard voice guidance $state"; then noted=1; break; fi
                    sleep 1
                done
                [ -n "$noted" ] || fail "the voice toggle was never pressed $state"
                sleep 1
                adb exec-out run-as $package cat shared_prefs/settings.xml > /out/app-settings-voice-$state.xml 2>/dev/null \
                    || fail "no saved settings file after the voice toggle went $state"
                if [ "$state" = off ]; then value=false; else value=true; fi
                grep -q "name=\"voice_guidance\" value=\"$value\"" /out/app-settings-voice-$state.xml \
                    || fail "voice_guidance was not saved as $value"
                log "voice toggle $state, saved as voice_guidance=$value"
                # P8.3: the phone switch shows it, redrawn by the note, not only on return.
                shown=
                for _ in $(seq 10); do
                    if [ "$(checked "Speak turn prompts")" = "$value" ]; then shown=1; break; fi
                    sleep 1
                done
                [ -n "$shown" ] || fail "the phone switch did not follow the trip panel toggle $state"
                shot voice-phone-$state
                log "phone switch shows $state"
            done
        fi
    elif [ "$DESTINATION" = 1 ]; then
        # P6.4: the intents a share really produces, sent to the share target itself.
        # The labels are markers the privacy check below looks for in the report.
        adb shell am start -W -a android.intent.action.VIEW -n $package/.DestinationActivity \
            -d "\"geo:0,0?q=1100+Labmarker+Street\"" > /out/lab-destination-0.txt 2>&1 \
            || fail "address-only VIEW intent"
        adb shell am start -W -a android.intent.action.VIEW -n $package/.DestinationActivity \
            -d "\"geo:42.35510,-71.06560?z=16&q=42.35510,-71.06560(Viewmarker Common)\"" \
            > /out/lab-destination-1.txt 2>&1 || fail "geo VIEW intent"
        log "destination shared as geo: while projecting"
        routed=
        for _ in $(seq 120); do
            if [ "$(computed)" -ge 1 ]; then routed=1; break; fi
            sleep 1
        done
        [ -n "$routed" ] || fail "no route came back for the geo: destination"
        log "first route computed; sharing a second destination as text"
        # OsmAnd Share -> Message: a geo: line, then its link on the next line.
        text="Location: geo:42.44950,-71.23100?z=16&q=42.44950,-71.23100(Sendmarker Green)
https://osmand.net/map?pin=42.44950,-71.23100#16/42.44950/-71.23100"
        adb shell am start -W -a android.intent.action.SEND -t text/plain -n $package/.DestinationActivity \
            --es android.intent.extra.TEXT "\"$text\"" > /out/lab-destination-2.txt 2>&1 || fail "SEND intent"
        routed=
        for _ in $(seq 120); do
            if [ "$(computed)" -ge 2 ]; then routed=1; break; fi
            sleep 1
        done
        [ -n "$routed" ] || fail "no route came back for the shared text"
        log "second route computed"
    elif [ -n "$POI_AHEAD" ]; then
        # P11.5a: a destination up I-35 (Round Rock), shared while parked downtown, so the
        # route followed has a destination to re-route to through the stop. The label is a
        # marker the privacy check looks for.
        text="Location: geo:30.50860,-97.67880?z=16&q=30.50860,-97.67880(Aheadmarker Rock)
https://osmand.net/map?pin=30.50860,-97.67880#16/30.50860/-97.67880"
        adb shell am start -W -a android.intent.action.SEND -t text/plain -n $package/.DestinationActivity \
            --es android.intent.extra.TEXT "\"$text\"" > /out/lab-destination.txt 2>&1 || fail "SEND intent"
        routed=
        for _ in $(seq 240); do
            if [ "$(computed)" -ge 1 ]; then routed=1; break; fi
            sleep 1
        done
        [ -n "$routed" ] || fail "no route came back for the search-ahead destination"
        # A few seconds for guidance to place the parked vehicle on it and the turn card to
        # show, which moves the buttons the receiver presses down under it.
        sleep 5
        date +%s%3N > /out/poi-ahead-go
        log "route up I-35 computed; the receiver presses $POI_AHEAD"
        announced=
        for _ in $(seq 360); do
            if report | grep -q "search ahead for $POI_AHEAD: "; then announced=1; break; fi
            sleep 1
        done
        [ -n "$announced" ] || fail "search ahead for $POI_AHEAD never finished"
        report | grep -E "search ahead|dashboard poi" | while read -r line; do log "$line"; done
        added=
        for _ in $(seq 360); do
            if report | grep -q "stop added "; then added=1; break; fi
            sleep 1
        done
        [ -n "$added" ] || fail "Add stop was never pressed"
        routed=
        for _ in $(seq 360); do
            if [ "$(computed)" -ge 2 ]; then routed=1; break; fi
            sleep 1
        done
        [ -n "$routed" ] || fail "no route through the stop came back"
        log "route through the added stop computed"
    elif [ -n "$ROUTE" ]; then
        adb shell am start -n $package/.ConnectionActivity --es lab_route "\"$ROUTE\"" \
            > /out/lab-route.txt 2>&1 || fail "lab route intent"
        labroute=1
        log "route requested while projecting"
    fi


    # P9: the traffic runs, beside the receiver. A field of the saved report, the report
    # saved under a name with the epoch milliseconds it was read at, waiting for a line of it,
    # turning traffic off or on through the lab intent, and the stand-in counts.
    field() { grep -oE "(^| )$1=[^ ]*" "$2" | tail -n 1 | sed "s/.*=//"; }
    # The saved report is written on each event, and its dashboard and map lines only at the
    # projection start and end; lab_report (debug builds) refreshes those and notes it, with
    # traffic left on or off as it is.
    snapshot() {
        adb shell am start -n $package/.ConnectionActivity --ez lab_traffic "$2" --ez lab_report true > /dev/null 2>&1 \
            || fail "lab intent: report"
        sleep 3
        date +%s%3N > /out/app-report-$1.time
        report > /out/app-report-$1.txt
    }
    wait_for() {
        for _ in $(seq "$2"); do
            if report | grep -Eq "$1"; then return 0; fi
            sleep 1
        done
        return 1
    }
    traffic_switch() {
        adb shell am start -n $package/.ConnectionActivity --ez lab_traffic "$1" > /dev/null 2>&1 || fail "lab intent: traffic $1"
    }
    standin() { sed -n "s/.*standin_$1=\([0-9]*\).*/\1/p" /out/here/stats.txt; }
    if [ "$SCRIPT" = osmand ]; then
        share() {
            adb shell am start -W -a android.intent.action.VIEW -n $package/.DestinationActivity \
                -d "\"geo:$1?z=16\"" > /out/lab-destination-$2.txt 2>&1 || fail "geo VIEW intent $2"
        }
        settled() { report | grep -cE "route (computed in|failed after)" || true; }
        share $AUSTIN_DEST guadalupe
        wait_for "route (computed in|failed after)" 300 || fail "the trip to Guadalupe Street never finished"
        computed=$(computed)
        [ "$computed" -ge 1 ] || fail "no route to Guadalupe Street: $(report | grep "route failed" | tail -n 1)"
        log "warm-up route: $(report | grep "route computed in" | tail -n 1 | sed "s/.*route computed/route computed/")"
        traffic_switch true
        log "traffic turned on"
        wait_for "traffic fetched" 300 || fail "the app never fetched traffic from the stand-in: $(cat /out/here/stats.txt)"
        wait_for "(^| )traffic_nogos=[1-9]" 120 || { snapshot held true; fail "no traffic no-go points held: $(grep -E "^traffic_" /out/app-report-held.txt | tr "\n" " ")"; }
        snapshot held true
        log "traffic held: $(grep -oE "traffic_(held|nogos)=[^ ]*" /out/app-report-held.txt | tr "\n" " ")"
        before=$(settled)
        share 30.56980,-97.40970 taylor
        log "Taylor shared with traffic held"
        done=
        for _ in $(seq 420); do
            if [ "$(settled)" -gt "$before" ]; then done=1; break; fi
            sleep 1
        done
        [ -n "$done" ] || fail "the trip to Taylor neither came back nor failed in 7 minutes"
        last=$(report | grep -E "route (computed in|failed after)" | tail -n 1 | sed "s/.*route \(computed\|failed\)/route \1/")
        log "Taylor: $last"
        snapshot taylor true
        if [ "$OSMAND_EXPECT" = ok ]; then
            echo "$last" | grep -q "^route computed" || fail "no route to Taylor: $last"
            echo "$last" | grep -qE "traffic|nogo" || fail "the route to Taylor was not priced by traffic: $last"
        else
            echo "$last" | grep -q "^route failed" || fail "the build expected to fail found a route: $last"
        fi
        for marker in 30.5698 97.4097 "30\.2875" "97\.7417" "30\.2660" "97\.7360"; do
            ! grep -q -- "$marker" /out/app-report-taylor.txt || fail "the report carries $marker"
        done
        grep -E "^routing_|^traffic_(held|nogos|requests)" /out/app-report-taylor.txt | while read -r line; do log "$line"; done
    fi
    if [ "$SCRIPT" = focus ]; then
        # The regain taken straight back, from the app side: while the head unit keeps the
        # screen after it, the pipeline must say it is not drawing, and draw nothing. Read
        # twice, three seconds apart, inside the twelve the receiver waits.
        flicker=
        for _ in $(seq 120); do
            if grep -q "receiver_focus=flicker" /out/receiver.txt 2>/dev/null; then flicker=1; break; fi
            sleep 1
        done
        [ -n "$flicker" ] || fail "the receiver never took a regain straight back"
        snapshot flicker-1 false
        snapshot flicker-2 false
        grep -q "receiver_focus=projected" /out/receiver.txt \
            && sed -n "/receiver_focus=flicker/,\$p" /out/receiver.txt | grep -q "receiver_focus=projected" \
            && fail "the receiver handed the screen back before both reports were read"
        for n in 1 2; do
            [ "$(field projection_focused /out/app-report-flicker-$n.txt)" = false ] \
                || fail "drawing was on while the head unit had the screen (report $n after the flicker)"
        done
        d1=$(field projection_dropped_not_streaming /out/app-report-flicker-1.txt)
        d2=$(field projection_dropped_not_streaming /out/app-report-flicker-2.txt)
        [ -n "$d1" ] && [ "$d1" = "$d2" ] \
            || fail "pictures were drawn for nothing after the flicker: dropped not streaming $d1 then $d2"
        log "after the flicker: projection_focused=false twice, dropped_not_streaming held at $d1"
    fi
    if [ "$SCRIPT" = traffic ] && [ "$TRAFFIC_MODE" != off ]; then
        # The plain OsmAnd search, which every search with traffic points takes, needs the
        # large heap of the app on the lab trip (docs/navigation.md): with LARGE_HEAP the
        # Runtime.maxMemory of the app is dalvik.vm.heapsize, without it heapgrowthlimit.
        log "heap: dalvik.vm.heapsize=$(adb shell getprop dalvik.vm.heapsize | tr -d "\r") heapgrowthlimit=$(adb shell getprop dalvik.vm.heapgrowthlimit | tr -d "\r") large_heap=$(adb shell dumpsys package $package | grep -q "LARGE_HEAP" && echo true || echo false)"
        # Off until the receiver has the route and its picture without traffic (the colour
        # before, and the cluster time before), then on: the first fetch is at the next fix.
        sleep 15
        traffic_switch true
        log "traffic turned on"
        wait_for "traffic fetched" 300 || fail "the app never fetched traffic from the stand-in: $(cat /out/here/stats.txt)"
        # Laid on the route, and the time published with the delay in it.
        wait_for "(^| )traffic_delay_s=[1-9]" 120 || fail "the traffic fetched never reached the time to the destination"
        sleep 5
        first=$([ "$TRAFFIC_MODE" = closure ] && echo side || echo a)
        snapshot $first true
        log "traffic $first: $(grep -E "^traffic_(held|matched|nogos)" /out/app-report-$first.txt | tr "\n" " ")"
        log "traffic $first: $(grep -oE "(map_traffic_[a-z]*|dashboard_trip_seconds|dashboard_traffic_delay_min)=[^ ]*" /out/app-report-$first.txt | tr "\n" " ")"
    fi
    if [ "$SCRIPT" = traffic ] && [ "$TRAFFIC_MODE" = render ]; then
        wait_for "traffic offer kept" 1500 || fail "no traffic offer was kept: $(report | grep -E "traffic offer|looked for other routes" | tr "\n" ";")"
        snapshot kept true
        log "offer kept; the render run ends here"
    fi
    if [ "$SCRIPT" = traffic ] && [ "$TRAFFIC_MODE" = offer ]; then
        # Check 3: the receiver presses Keep on the first offer. Then the queue gets slower,
        # fetched at once by turning traffic off and on, and the receiver presses Take on the
        # offer that brings.
        wait_for "traffic offer kept" 1500 || fail "no traffic offer was kept: $(report | grep -E "traffic offer|looked for other routes" | tr "\n" ";")"
        snapshot kept true
        echo a2 > /out/here/scenario
        traffic_switch false
        sleep 6
        traffic_switch true
        log "offer kept; the stand-in now serves a2, fetched by turning traffic off and on"
        wait_for "traffic offer taken" 1500 || fail "no traffic offer was taken: $(report | grep -E "traffic offer|looked for other routes" | tr "\n" ";")"
        routed=
        for _ in $(seq 240); do
            if report | awk "/traffic offer taken/ { t = 1 } t && /route computed/ { f = 1 } END { exit !f }"; then routed=1; break; fi
            sleep 1
        done
        [ -n "$routed" ] || fail "no route came back after Take"
        sleep 3
        snapshot taken true
        log "offer taken and the route through it computed"
    fi
    if [ "$SCRIPT" = traffic ] && [ "$TRAFFIC_MODE" = closure ]; then
        # Check 4: the side-road closure re-routed nothing; now the closure moves onto the
        # route, fetched at once by turning traffic off and on, and the route goes round it.
        sleep 10
        snapshot side true
        echo b > /out/here/scenario
        traffic_switch false
        sleep 6
        traffic_switch true
        log "the stand-in now serves b, the closure on the route"
        wait_for "closure ahead on the route; re-routing round it" 300 || fail "the closure on the route did not re-route"
        routed=
        for _ in $(seq 240); do
            if report | awk "/closure ahead on the route/ { t = 1 } t && /route computed/ { f = 1 } END { exit !f }"; then routed=1; break; fi
            sleep 1
        done
        [ -n "$routed" ] || fail "no route came back round the closure"
        sleep 5
        snapshot b true
        # Traffic switched off mid-drive: what is held drops within 8 s, and nothing more is sent.
        sent=$(standin requests)
        traffic_switch false
        sleep 8
        snapshot off false
        sleep 25
        [ "$(standin requests)" = "$sent" ] || fail "the stand-in heard $(( $(standin requests) - sent )) requests after traffic was turned off"
        log "traffic off: the stand-in heard nothing after it ($sent requests in all)"
    fi
    # P10: the weather runs, beside the receiver, through the two hand-off files. The lab
    # says what it did in weather-lab.txt (a word and epoch milliseconds) and waits for what
    # the receiver says it saw in weather-receiver.txt.
    wtell() { echo "$1 ${2:-$(date +%s%3N)}" >> /out/weather-lab.txt; log "told the receiver: $1"; }
    wwait() {
        for _ in $(seq "$2"); do
            if grep -q "^$1 " /out/weather-receiver.txt 2>/dev/null; then return 0; fi
            sleep 1
        done
        return 1
    }
    wcue() { adb shell am start -n $package/.ConnectionActivity --ez lab_weather_cue true > /dev/null 2>&1 || fail "lab intent: weather cue"; }
    notifier() {
        adb shell am broadcast -a org.breezyweather.ACTION_UPDATE_NOTIFIER -n $package/.WeatherNotifierReceiver > /out/weather-notifier.txt 2>&1 \
            || fail "notifier broadcast: $(cat /out/weather-notifier.txt)"
    }
    if [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = alert ]; then
        wwait shown 150 || fail "the receiver never saw the weather item"
        adb shell am broadcast -n $labplayer/.MessageReceiver -a $labplayer.POST --es tag lab1 \
            --es title "\"Sendermarker 1\"" --es text "\"Bodymarker message 1\"" > /dev/null || fail "post"
        log "a notification posted"
        wwait notification 150 || fail "the receiver never saw the notification"
        breezy_scenario alert
        wcue
        log "the stand-in now serves two severe alerts, read through the lab cue"
    fi
    if [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = tap ]; then
        wwait call 300 || fail "the receiver never asked for the call"
        adb emu gsm call 5551234 > /out/gsm-call.txt 2>&1 || fail "gsm call"
        log "call ringing over the modem"
        wwait tapped 240 || fail "the receiver never pressed the item during the call"
        adb emu gsm cancel 5551234 > /out/gsm-cancel.txt 2>&1 || fail "gsm cancel"
        ended=
        for _ in $(seq 60); do
            if report | grep -q "call none"; then ended=1; break; fi
            sleep 1
        done
        [ -n "$ended" ] || fail "the dashboard never saw the call end"
        log "call cancelled from the modem, and over"
    fi
    if [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = stale ]; then
        # The read at the start may have come before the vehicle fix, which chooses the place.
        sleep 12
        wcue
        sleep 4
        wtell cued
    fi
    if [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = off ]; then
        wwait off-pressed 180 || fail "the receiver never pressed where the item would be"
        notifier
        wcue
        sleep 4
        wtell off-cued
    fi
    if [ "$SCRIPT" = weather ] && [ "$WEATHER_MODE" = notifier ]; then
        wwait shown 150 || fail "the receiver never saw the weather item"
        breezy_scenario notifier
        at=$(date +%s%3N)
        notifier
        wtell notified "$at"
        log "notifier sent: $(tr -d "\r" < /out/weather-notifier.txt | tail -n 1)"
    fi

    # P7.8, P7.9: the calls script. Three notifications from the lab player; once the app
    # has noted the receiver tapping a row, one is removed on the phone; the receiver then
    # presses the pause twice, which takes it about ten seconds; then a call rings, over
    # the modem for the telecom route or as the lab player CallStyle call otherwise, and
    # this waits for the dashboard to have seen it end.
    if [ "$SCRIPT" = calls ]; then
        sleep 5
        for n in 1 2 3; do
            adb shell am broadcast -n $labplayer/.MessageReceiver -a $labplayer.POST --es tag lab$n \
                --es title "\"Sendermarker $n\"" --es text "\"Bodymarker message $n\"" > /dev/null || fail "post $n"
            sleep 1
        done
        log "three notifications posted"
        tapped=
        for _ in $(seq 90); do
            if report | grep -q "notification read aloud"; then tapped=1; break; fi
            sleep 1
        done
        [ -n "$tapped" ] || fail "no notification row was tapped"
        adb shell am broadcast -n $labplayer/.MessageReceiver -a $labplayer.CANCEL --es tag lab2 > /dev/null || fail "cancel"
        log "one notification removed on the phone"
        sleep 16
        if [ "$CALL_ROUTE" = telecom ]; then
            adb emu gsm call 5551234 > /out/gsm-call.txt 2>&1 || fail "gsm call"
        else
            adb shell am broadcast -n $labplayer/.CallReceiver -a $labplayer.RING > /dev/null || fail "ring"
        fi
        log "call ringing over the $CALL_ROUTE route"
        ended=
        for _ in $(seq 150); do
            if report | grep -q "call none"; then ended=1; break; fi
            sleep 1
        done
        [ -n "$ended" ] || fail "the dashboard never saw the call end"
        log "call over"
    fi

    # A clip for the scripts that hear one: files/lab-voice/ as NN-<id>.pcm, which the app
    # plays first by name, so in the order queued.
    clipno=0
    queue() {
        clipno=$((clipno + 1))
        clip=$(printf "%02d-%s.pcm" "$clipno" "$1")
        adb push "/lab-data/voice-clips/$1.pcm" "/data/local/tmp/$clip" > /dev/null 2>&1 || fail "push of clip $1"
        uid=$(adb shell stat -c %u /data/data/$package | tr -d "\r")
        adb shell "mkdir -p /data/data/$package/files/lab-voice \
            && mv /data/local/tmp/$clip /data/data/$package/files/lab-voice/$clip \
            && chown -R $uid:$uid /data/data/$package/files/lab-voice \
            && restorecon -R /data/data/$package/files/lab-voice" || fail "queueing clip $1"
    }
    # The report with the dashboard figures of this moment, not of the last event.
    fresh_report() {
        adb shell am start -n $package/.ConnectionActivity --ez lab_report true > /dev/null 2>&1 || fail "lab intent: report"
        sleep 3
        report
    }

    # The card script, in a file of its own.
    if [ "$SCRIPT" = card ]; then . tools/emulator-lab-card.sh; fi
    if [ "$SCRIPT" = settings ]; then . tools/emulator-lab-settings.sh; fi

    # The assistant script: six scenes, as the header lists them. Each queues its clips in
    # files/lab-voice/ as NN-<id>.pcm (the app plays the first by name, so in order), writes
    # /out/assistant-go-<n> for the receiver to press, and waits for the outcome the app
    # notes after that press ("voice: outcome <key>"). Notes are told apart by their times,
    # not counted, since the event log keeps only its last 200; the report is saved after
    # each scene (app-report-scene-<n>.txt), so no note escapes the checks at the end.
    if [ "$SCRIPT" = assistant ]; then
        # The time of the newest event, whether a note containing $2 came after event time $1,
        # and the last outcome noted after it.
        last_ms() { report | sed -n "s/^+\([0-9]*\)ms .*/\1/p" | tail -n 1; }
        noted_after() { report | awk -v from="$1" -v want="$2" "/^\\+[0-9]+ms / && substr(\$1, 2) + 0 > from && index(\$0, want) { f = 1 } END { exit !f }"; }
        outcome_after() { report | awk -v from="$1" "/^\\+[0-9]+ms voice: outcome / && substr(\$1, 2) + 0 > from { o = \$NF } END { print o }"; }
        # The length of each utterance the stand-in engine was handed, oldest first.
        handed() { sed -n "s/.*speech \([0-9]*\) characters.*/\1/p" /out/lab-player-speech.txt; }
        scene() { # number, the outcome wanted, then the clips to queue
            n=$1
            want=$2
            shift 2
            from=$(last_ms)
            from=${from:-0}
            spoken=$(handed | wc -l)
            for id in "$@"; do queue "$id"; done
            date +%s%3N > /out/assistant-go-$n
            pressed=
            for _ in $(seq 60); do
                if grep -q "^receiver_assistant=press $n " /out/receiver.txt 2>/dev/null; then pressed=1; break; fi
                sleep 1
            done
            [ -n "$pressed" ] || fail "scene $n: the receiver never pressed the voice button"
            got=
            for _ in $(seq 300); do
                got=$(outcome_after "$from")
                [ -z "$got" ] || break
                sleep 1
            done
            [ -n "$got" ] || fail "scene $n: no voice outcome within 300 s of the press, wanted $want; last notes: $(report | grep "voice" | tail -n 6 | tr "\n" ";")"
            [ "$got" = "$want" ] || fail "scene $n: voice outcome $got, wanted $want; last notes: $(report | grep "voice" | tail -n 8 | tr "\n" ";")"
            left=$(adb shell run-as $package ls files/lab-voice 2>/dev/null | tr -d "\r")
            [ -z "$left" ] || fail "scene $n: clips left unplayed: $left"
            sleep 1
            report > /out/app-report-scene-$n.txt
            scene_spoken=$(handed | tail -n +$((spoken + 1)) | tr "\n" " ")
            log "scene $n: $want; the stand-in engine was handed utterances of ${scene_spoken:-no }characters"
        }
        # Every part on, which needs the maps, the contacts and their permissions.
        wait_for "voice_parts=destinations:on,text:on,call:on,reply:off,media:on" 60 \
            || fail "the voice parts are not all usable: $(report | grep "^voice_parts=")"
        # A moment for the map to settle and the speech model the projection preloads.
        sleep 15
        scene 1 routed nav-walmart-rockdale-town ans-yes-plain
        noted_after "$from" "head unit voice request start" || fail "scene 1: the app never noted the VOICE_SESSION_REQUEST"
        scene 2 routed nav-walmart-round-rock ans-second
        noted_after "$from" "voice: step pick_place" || fail "scene 2: no pick list was offered"
        # "I found 5 places, numbered on the map. Say a number, or tap one." is 64 characters.
        if [ "$SPEECH_ENGINE" = lab ]; then
            case " $scene_spoken" in *" 64 "*) ;; *) fail "scene 2: the stand-in engine was never handed the 64-character pick prompt (handed ${scene_spoken:-nothing})" ;; esac
        fi
        # How many pins the dashboard drew at once.
        fresh_report > /out/app-report-pins.txt
        pins=$(field dashboard_voice_pins_max /out/app-report-pins.txt)
        [ "$pins" = 5 ] || fail "scene 2: dashboard_voice_pins_max=${pins:-none}, wanted 5"
        log "scene 2: dashboard_voice_pins_max=$pins"
        scene 3 cancelled unknown-weather cancel
        scene 4 sms_sent text-john ans-yes
        # What was actually sent: exactly one message in the sent box (Android stores a
        # non-default app message there), to John Smith with the read-back text, its full
        # stop dropped.
        adb shell content query --uri content://sms/sent --projection address:body 2>/dev/null | tr -d "\r" > /out/sms-sent.txt
        sent_rows=$(grep -c "^Row:" /out/sms-sent.txt || true)
        [ "$sent_rows" = 1 ] || fail "scene 4: $sent_rows messages in the sent box, wanted 1 (sms-sent.txt)"
        grep -Eq "address=\+?1?5125550100, body=I.m on my way$" /out/sms-sent.txt \
            || fail "scene 4: the sent message is not the read-back to John Smith (sms-sent.txt)"
        log "scene 4: one message sent, to the number and with the text read back"
        scene 5 called call-mom-home
        # "Calling Mom, home." is 18 characters.
        if [ "$SPEECH_ENGINE" = lab ]; then
            case " $scene_spoken" in *" 18 "*) ;; *) fail "scene 5: the stand-in engine was never handed the 18-character call line (handed ${scene_spoken:-nothing})" ;; esac
        fi
        # What the app placed is in the call log: an outgoing call (type 2) to the home number
        # of Mom, the number the spoken "at home" chose. The emulator modem may end the call
        # at once as a remote hang-up (DisconnectCause REMOTE, first assistant run), so the
        # modem is not asked whether it saw it; a call still up there is hung up.
        modem_calls() { adb emu gsm list 2>/dev/null | tr -d "\r" | sed -n "s/.*\(to\|from\)  *\([+0-9][0-9]*\).*/\2/p"; }
        # The emulator is wiped for every run, so any outgoing row to that number is this call;
        # no sort order is asked for (adb shell splits a quoted "date DESC" on the device).
        placed=
        for _ in $(seq 30); do
            adb shell content query --uri content://call_log/calls --projection number:type 2>/dev/null | tr -d "\r" > /out/call-log.txt
            placed=$(grep "5125550122, type=2" /out/call-log.txt | head -n 1)
            [ -n "$placed" ] && break
            sleep 1
        done
        [ -n "$placed" ] || fail "scene 5: the call log shows no outgoing call to the home number ($(wc -l < /out/call-log.txt) rows; call-log.txt)"
        number=$(modem_calls | head -n 1)
        if [ -n "$number" ]; then
            adb emu gsm cancel "$number" > /out/gsm-cancel.txt 2>&1 || fail "gsm cancel: $(cat /out/gsm-cancel.txt)"
        fi
        over=
        for _ in $(seq 60); do
            if [ -z "$(modem_calls)" ] && adb shell dumpsys telephony.registry | grep -q "mCallState=0"; then over=1; break; fi
            sleep 1
        done
        [ -n "$over" ] || fail "scene 5: a call was still up 60 s later"
        log "scene 5: the call log shows the outgoing call to the home number, and no call is up"
        sleep 3
        scene 6 mic_failed
        date +%s%3N > /out/assistant-done
        log "all six scenes done ($clipno clips queued); the receiver ends the session"
    fi

    # P8.1: the speech script. An older short notification, then the one the receiver taps,
    # whose text is far over the 400 characters a read is cut to; then wait for its taps to
    # have been noted: read, stopped, read again; or, with no engine, two reads skipped (a tap
    # on the card then has no read to stop).
    if [ "$SCRIPT" = speech ]; then
        # P8.3, first: the phone Speak turn prompts switch off and on again mid-projection.
        # It is the trip panel toggle, so each flip must be saved, reach Speaker and the
        # dashboard (noted as phone voice guidance), and leave the report on at the end. The
        # receiver waits up to 90 s for the notifications, so this goes before them.
        voice_card || fail "no Voice guidance card on the phone"
        shot maps-voice-session
        [ "$(checked "Speak turn prompts")" = true ] || fail "Speak turn prompts is not on as seeded"
        for state in off on; do
            tap_text "Speak turn prompts" || fail "could not flip Speak turn prompts $state"
            noted=
            for _ in $(seq 20); do
                if report | grep -q "phone voice guidance $state"; then noted=1; break; fi
                sleep 1
            done
            [ -n "$noted" ] || fail "turning Speak turn prompts $state never reached the dashboard"
            if [ "$state" = off ]; then value=false; else value=true; fi
            adb exec-out run-as $package cat shared_prefs/settings.xml > /out/app-settings-phone-$state.xml 2>/dev/null \
                || fail "no saved settings file after the phone switch went $state"
            grep -q "name=\"voice_guidance\" value=\"$value\"" /out/app-settings-phone-$state.xml \
                || fail "voice_guidance was not saved as $value from the phone"
            log "phone switch $state: saved, and noted by the projection"
        done
        sleep 5
        adb shell am broadcast -n $labplayer/.MessageReceiver -a $labplayer.POST --es tag lab1 \
            --es title "\"Sendermarker 1\"" --es text "\"Bodymarker short\"" > /dev/null || fail "post 1"
        sleep 1
        long=$(for n in $(seq 60); do printf "Bodymarker %s " "$n"; done)
        adb shell am broadcast -n $labplayer/.MessageReceiver -a $labplayer.POST --es tag lab2 \
            --es title "\"Sendermarker 2\"" --es text "\"$long\"" > /dev/null || fail "post 2"
        log "two notifications posted, the newer ${#long} characters long"
        tapped=
        if [ "$SPEECH_ENGINE" = none ]; then notes=2; else notes=3; fi
        for _ in $(seq 150); do
            if [ "$(report | grep -c "notification read aloud")" -ge $notes ]; then tapped=1; break; fi
            sleep 1
        done
        [ -n "$tapped" ] || fail "the taps were not all noted: $(report | grep "notification read aloud" | tr "\n" ";")"
        log "$notes notes of the taps"
        # P8.3: Play a sample during the projection, through its engine, once the last read
        # (about 420 characters, some 11 s with the stand-in) is over, so it cuts nothing
        # off; the receiver ends the session 30 s after its last tap.
        noted_at=$(date +%s)
        scroll_to "Play a sample" || fail "no Play a sample button"
        while [ $(( $(date +%s) - noted_at )) -lt 13 ]; do sleep 1; done
        tap_texti "Play a sample" || fail "could not press Play a sample"
        sampled=
        for _ in $(seq 12); do
            if report | grep -q "voice sample"; then sampled=1; break; fi
            sleep 1
        done
        [ -n "$sampled" ] || fail "Play a sample noted nothing during the projection"
        sleep 3
        shot voice-sample-session
        # What the phone says about it, read now: the screens below leave this tab.
        if [ "$SPEECH_ENGINE" = none ]; then want="no text-to-speech engine"; else want="Spoken (lab Bluetooth override"; fi
        on_screen "$want" || fail "the phone did not say $want about the sample"
        # The probe the idle sample below relies on: a bound stand-in is listed.
        if [ "$SPEECH_ENGINE" = lab ]; then
            adb shell dumpsys activity services $labplayer | grep -q LabSpeechEngine \
                || fail "the stand-in engine is not listed while the projection holds it"
        fi
        log "sample during the projection: $(report | grep "voice sample" | sed "s/.*voice sample/voice sample/" | tr "\n" ";")"
    fi

    # The drag handle of a favorite: the first row dragged down one, by its own handle.
    if [ -n "$LAB_REORDER" ]; then
        first=${LAB_FAVORITES%%@*}
        rest=${LAB_FAVORITES#*;}
        second=${rest%%@*}
        # The vertical middle of the node whose text is $1, or nothing.
        middle() {
            dump | grep "text=\"$1\"" | head -n 1 \
                | sed -n "s/.*bounds=\"\[[0-9]*,\([0-9]*\)\]\[[0-9]*,\([0-9]*\)\]\".*/\1 \2/p" \
                | { read -r top bottom && echo $(( (top + bottom) / 2 )); }
        }
        tap_text Home last || true
        scroll_to "$first" || fail "the first favorite is not on the Home tab"
        y1=$(middle "$first")
        y2=$(middle "$second")
        handle=$(dump | grep "content-desc=\"Drag to reorder\"" | head -n 1 \
            | sed -n "s/.*bounds=\"\[\([0-9]*\),[0-9]*\]\[\([0-9]*\),[0-9]*\]\".*/\1 \2/p")
        [ -n "$y1" ] && [ -n "$y2" ] && [ -n "$handle" ] || fail "no two favorites with a drag handle on screen"
        [ "$y1" -lt "$y2" ] || fail "the first favorite is not above the second before the drag"
        set -- $handle
        x=$(( ($1 + $2) / 2 ))
        adb shell input swipe $x $y1 $x $y2 1000
        sleep 2
        shot reordered
        n1=$(middle "$first")
        n2=$(middle "$second")
        [ -n "$n1" ] && [ -n "$n2" ] && [ "$n1" -gt "$n2" ] \
            || fail "the dragged favorite did not change places with the one below (y $y1,$y2 -> ${n1:-?},${n2:-?})"
        report | grep -q "favorite moved" || fail "the app did not say a favorite moved"
        log "favorite dragged down one row: y $y1,$y2 -> $n1,$n2"
    fi

    # P7.7: the phone screens, after every route and destination step so the taps and
    # scrolls never delay one; the session may already have ended by now.
    if [ -n "$LAB_SCREENS" ]; then
        shot home
        swipe_up; swipe_up; shot home-lower
        for tab in Setup Maps Settings; do
            name=$(echo "$tab" | tr "A-Z" "a-z")
            if tap_text "$tab" last; then shot "$name"; swipe_up; swipe_up; shot "$name-lower"; else log "no $tab tab on screen"; fi
        done
        # P8.3: the Voice guidance card on Maps and routing, top and bottom.
        if voice_card; then
            shot maps-voice
            scroll_to "Play a sample" && swipe_up && shot maps-voice-lower
        else
            log "no Voice guidance card on screen"
        fi
        tap_text Settings last || true
        # Still on Settings, scrolled to its end, where the Diagnostics switch is.
        swipe_up; swipe_up
        if tap_text Diagnostics && tap_text Diagnostics last; then
            shot diagnostics; swipe_up; swipe_up; shot diagnostics-lower
        else
            log "could not open the Diagnostics tab"
        fi
        tap_text Home last || true
        # The theme follows the system dark setting; the activity is recreated on the
        # change and keeps its tab.
        adb shell cmd uimode night yes > /dev/null 2>&1 && sleep 3 && shot home-dark
        if tap_text Settings last; then shot settings-dark; fi
        tap_text Home last || true
        adb shell cmd uimode night no > /dev/null 2>&1 || true
        sleep 2
        log "phone screens captured"
    fi

    # Wait for the attempt to end (the receiver stops the session after its script).
    idle=
    for _ in $(seq $((PROJECTION_MS / 1000 + 240))); do
        if report | grep -qx "stage=IDLE"; then idle=1; break; fi
        sleep 1
    done
    # P6.3: the lab route runs on the routing thread whatever the attempt does. A short
    # script can end before an OsmAnd search across town is done in the emulator debug build,
    # and its result still reaches the saved report, so it is waited for here.
    if [ -n "${labroute:-}" ]; then
        for _ in $(seq 180); do
            if report | grep -qE "route (computed in|failed after)"; then break; fi
            sleep 1
        done
    fi
    adb exec-out screencap -p > /out/after.png
    name=$(session_report)
    [ -n "$name" ] || fail "no saved report"
    adb exec-out run-as $package cat "files/reports/$name" > /out/app-report.txt
    [ -n "$idle" ] || fail "the attempt did not finish"
    if [ "$REROUTE_MODE" = fail ]; then
        # The hook ends with its attempt: in the same app process, the attempt over, a lab
        # route ($AFTER_ROUTE) must be computed again.
        adb shell am start -n $package/.ConnectionActivity --es lab_route "\"$AFTER_ROUTE\"" \
            > /out/lab-route-after.txt 2>&1 || fail "lab route intent after the attempt"
        after=
        for _ in $(seq 120); do
            after=$(report | sed -n "/^+[0-9]*ms stage=IDLE final_category=/,\$p" | grep -E "route (computed in|failed after)" | head -n 1)
            [ -z "$after" ] || break
            sleep 1
        done
        report > /out/app-report-after.txt
        echo "$after" | grep -q "route computed in" || fail "no route once the attempt with the hook was over: ${after:-none}"
        log "after the attempt: $after"
    fi

    if [ "$SCRIPT" = osmand ]; then
        # A share with nothing holding the maps open: the projection has ended and Home
        # stops the connection screen, as when OsmAnd shares a place with HeadLink in the
        # background. On the Pixel 0.10.0 failed "no OsmAnd maps open" here: the search
        # raced the listing the share starts. One local file never loses that race, so
        # this shows the route coming back, not the old failure.
        # With no head unit there is no vehicle fix: the phone position, downtown, is the start.
        adb shell pm grant $package android.permission.ACCESS_FINE_LOCATION > /dev/null 2>&1 || fail "location grant"
        adb shell cmd location set-location-enabled true > /dev/null 2>&1 || fail "location on"
        # The emulator GPS ignores geo fix here; a test provider sets it directly.
        fix() { adb shell cmd location providers set-test-provider-location gps --location 30.26720,-97.74310 > /dev/null 2>&1; }
        adb shell cmd location providers add-test-provider gps > /out/location-provider.txt 2>&1 || fail "test location provider"
        adb shell cmd location providers set-test-provider-enabled gps true >> /out/location-provider.txt 2>&1 || fail "test provider on"
        fix || fail "test location"
        # Another app over the connection screen stops it; Home does nothing on this image.
        adb shell am start -W -a android.settings.SETTINGS > /dev/null 2>&1 || fail "settings over the screen"
        sleep 8
        log "in front before the share: $(adb shell dumpsys activity activities | grep -m 1 -E "topResumedActivity|mResumedActivity" | tr -d "\r" | sed "s/^ *//")"
        fix || true
        before=$(report | grep -cE "route (computed in|failed after)" || true)
        # A task of its own, as a share from OsmAnd lands in OsmAnd task: am start would
        # otherwise bring the connection screen forward, and that screen holds the maps.
        adb shell am start -W --activity-multiple-task -a android.intent.action.VIEW -n $package/.DestinationActivity \
            -d "\"geo:$AUSTIN_DEST?z=16\"" > /out/lab-destination-unheld.txt 2>&1 || fail "geo VIEW intent unheld"
        for _ in $(seq 20); do
            fix || true
            sleep 2
        done
        sleep 50
        adb shell dumpsys location > /out/location-unheld.txt 2>&1 || true
        snapshot unheld false
        unheld=$(grep -E "route (computed in|failed after)" /out/app-report-unheld.txt | tail -n +"$((before + 1))" \
            | tail -n 1 | sed "s/.*route \(computed\|failed\)/route \1/")
        [ -n "$unheld" ] || unheld="no route result$(grep -q "waiting for a position" /out/app-report-unheld.txt && echo ", waiting for a position")"
        log "shared with no projection and no screen: $unheld"
        if [ "$OSMAND_EXPECT" = ok ]; then
            echo "$unheld" | grep -q "^route computed" || fail "a share with nothing projecting found no route: $unheld"
        fi
    fi

    transport=lab-socket:openauto-lab
    [ -n "$LAB_WIRELESS_TCP" ] && transport=wireless
    for line in attempt_complete=true stop_after=projection transport=$transport \
        last_completed=projecting; do
        grep -qx "$line" /out/app-report.txt || fail "app report lacks $line"
    done
    # W2: the link report, which must show the TCP connection, the session it started and
    # the link ended by that session ending (WirelessLink, ProjectionService.onReleased).
    if [ -n "$LAB_WIRELESS_TCP" ]; then
        for name in $(adb shell run-as $package ls files/reports | tr -d "\r"); do
            adb exec-out run-as $package cat "files/reports/$name" > /out/candidate.txt
            if grep -qx "\[wireless_connect\]" /out/candidate.txt; then mv /out/candidate.txt /out/wireless-report.txt; fi
        done
        rm -f /out/candidate.txt
        [ -f /out/wireless-report.txt ] || fail "no wireless_connect report"
        for line in tcp_connect=connected outcome=session_started attempt_complete=true; do
            grep -qx "$line" /out/wireless-report.txt || fail "wireless report lacks $line"
        done
        grep -q "^ended=session ended: " /out/wireless-report.txt || fail "the wireless link did not end with the session"
        log "wireless transport: $(grep -E "^(tcp_connect_ms|ended)=" /out/wireless-report.txt | tr "\n" " ")"
        # The keep-awake (spec 5.2): on by default, its socket opened, and echoes sent to the
        # receiver address. Replies depend on ICMP support in the emulator, so are logged only.
        grep -qx "keep_awake=on interval_ms=50" /out/wireless-report.txt || fail "the keep-awake did not run"
        grep -qx "keep_awake_error=none" /out/wireless-report.txt \
            || fail "the keep-awake failed: $(grep "^keep_awake_error=" /out/wireless-report.txt)"
        echoes=0
        for sent in $(sed -n "s/^keep_awake_screen_o[nf]*=sent=\([0-9][0-9]*\) .*/\1/p" /out/wireless-report.txt); do
            echoes=$((echoes + sent))
        done
        [ "$echoes" -ge 20 ] || fail "the keep-awake sent only $echoes echoes"
        log "keep-awake: $(grep -E "^keep_awake_(screen_on|screen_off|send_failures)=" /out/wireless-report.txt | tr "\n" " ")"
    fi
    # P6.1: the source own account of the drive, beside the receiver own picture-side
    # check. Both are needed: the receiver can see that the pane moved but not why, and
    # these counters can say the camera moved but not that anything was drawn with it.
    if [ "$SCRIPT" = track ]; then
        value() { sed -n "s/.* $1=\([0-9][0-9]*\).*/\1/p" /out/app-report.txt | head -n 1; }
        events=$(value dashboard_vehicle_events)
        moved=$(value moved)
        drawn=$(value drawn)
        grep -q "dashboard_position_source=vehicle" /out/app-report.txt \
            || fail "the map did not follow the vehicle position"
        [ "${events:-0}" -ge 50 ] || fail "only ${events:-0} vehicle events arrived"
        [ "${moved:-0}" -ge 20 ] || fail "the map camera moved only ${moved:-0} times"
        [ "${drawn:-0}" -ge 20 ] || fail "the map rasterised only ${drawn:-0} frames"
        log "track: vehicle events=$events camera moves=$moved rasterised=$drawn"
    fi
    # The congestion script: the app own account of what the receiver saw. The timeline must
    # show the slow phase as episodes, and the restarts the receiver counted must be the
    # ones the app made for congestion, not focus changes.
    if [ "$SCRIPT" = congestion ]; then
        value() { grep -oE "(^| )$1=[0-9]+" /out/app-report.txt | head -n 1 | sed "s/.*=//"; }
        timeline=$(grep -oE "video_timeline=[^ ]*" /out/app-report.txt | head -n 1)
        log "congestion: $timeline"
        grep -oE "video_(congestion_[a-z_]+|keyframe_requests[a-z_]*|keyframes_sent|frames_sent|dropped_[a-z_]+|window_full_events)=[0-9]+" \
            /out/app-report.txt | tr "\n" " " | sed "s/^/emulator-lab: congestion: /"; echo
        grep -E "video restarted|video focus" /out/app-report.txt | while read -r line; do log "congestion: $line"; done
        if [ "$CONGESTION_EXPECT" != any ]; then
            [ -n "$timeline" ] && [ "$timeline" != "video_timeline=-" ] || fail "no video timeline in the report"
            [ "$(value video_congestion_events)" -ge 1 ] 2>/dev/null || fail "the slow phase caused no congestion episode"
            [ "$(value video_focus_restarts)" = 0 ] || fail "a focus restart during the congestion run"
            restarts=$(value video_congestion_restarts)
            if [ "$CONGESTION_EXPECT" = restart ]; then
                [ "${restarts:-0}" -ge 1 ] || fail "the app never restarted the stream for congestion"
                grep -q "video restarted: " /out/app-report.txt || fail "no restart note in the events"
                [ "$(value projection_congestion_restarts)" = "$restarts" ] \
                    || fail "the pipeline rebuilt $(value projection_congestion_restarts) times for $restarts restarts"
            else
                [ "${restarts:-0}" = 0 ] || fail "the app restarted the stream with the restart cleared"
            fi
        fi
    fi
    # P11.5: the app own account of the markers the receiver counted in the picture: queries
    # answered, markers handed to the map, and no OBF file or place name in the report.
    if [ -f /out/lab-poi ]; then
        value() { sed -n "s/.*$1=\([0-9][0-9]*\).*/\1/p" /out/app-report.txt | head -n 1; }
        queries=$(value poi_queries)
        markers=$(value poi_markers_max)
        drawn=$(value poi_markers_shown_max)
        [ "${queries:-0}" -ge 1 ] || fail "no POI query was answered"
        [ "${markers:-0}" -ge 1 ] || fail "no POI marker was found"
        [ "${drawn:-0}" -ge 1 ] || fail "no POI marker reached the dashboard"
        grep -q "lab poi buttons on: $(cat /out/lab-poi)" /out/app-report.txt || fail "the lab POI buttons were not lit"
        # The track script taps a marker and then Close on its card (receiver --poi).
        if [ "$SCRIPT" = track ]; then
            grep -q "poi_taps=1 poi_cards=1 " /out/app-report.txt || fail "the marker tap did not open one card"
            grep -q "poi_close_presses=1 " /out/app-report.txt || fail "Close on the card was not pressed"
        fi
        ! grep -qi "\.obf\|lab-obf\|Us_texas" /out/app-report.txt || fail "an OBF file name reached the report"
        grep -E "^poi_|map_poi_" /out/app-report.txt | while read -r line; do log "$line"; done
    fi
    # P11.5a: search ahead by the app own counts: the press, the search, the detours, the
    # announcement and the card, Add stop and a route through it; and no place in the report.
    if [ -n "$POI_AHEAD" ]; then
        value() { grep -oE "(^| )$1=[0-9]+" /out/app-report.txt | head -n 1 | sed "s/.*=//"; }
        for key in poi_ahead_presses poi_ahead_searches poi_ahead_detours_routed poi_ahead_announced poi_ahead_add_stops; do
            [ "$(value $key)" -ge 1 ] 2>/dev/null || fail "$key is $(value $key), wanted at least 1"
        done
        [ "$(value poi_ahead_found)" -ge 1 ] 2>/dev/null || fail "search ahead found no stop to name"
        [ "$(value poi_cards)" -ge 1 ] 2>/dev/null || fail "no search-ahead card was shown"
        [ "$(value voice_prompts_requests)" -ge 1 ] 2>/dev/null || fail "the announcement never reached the speaker"
        if [ "$SPEECH_ENGINE" = lab ] || [ "$SPEECH_ENGINE" = espeak ]; then
            [ "$(value voice_prompts_spoken_poi_ahead)" -ge 1 ] 2>/dev/null || fail "the announcement was not spoken: $(grep -o "voice_prompts_[a-z_]*=[0-9]*" /out/app-report.txt | tr "\n" " ")"
        fi
        grep -q "stop added as the " /out/app-report.txt || fail "Add stop did not set the via point"
        grep -q "^receiver_poi_ahead=card " /out/receiver.txt || fail "the receiver never saw the search-ahead card"
        for marker in Aheadmarker 30.5086 97.6788 "\.obf" lab-obf Us_texas; do
            ! grep -qi "$marker" /out/app-report.txt || fail "the report carries $marker"
        done
        grep -E "^poi_ahead|voice_prompts_requests|routing_via" /out/app-report.txt | while read -r line; do log "$line"; done
        grep -E "search ahead|stop added|passed the chosen|route computed" /out/app-report.txt | while read -r line; do log "$line"; done
        grep -E "^receiver_poi" /out/receiver.txt | while read -r line; do log "$line"; done
    fi
    # P7.6: the source own account of the switches, beside the receiver own picture of
    # them. Three flips, three switches (the first theme, applied at start, is not one),
    # none cut short by the hold limit, the last one to the night theme, and neither theme
    # replaced by the stock fallback because it would not parse.
    if [ "$SCRIPT" = daynight ]; then
        value() { sed -n "s/.*$1=\([0-9-][0-9]*\).*/\1/p" /out/app-report.txt | head -n 1; }
        switches=$(value map_theme_switches)
        timeouts=$(value map_theme_hold_timeouts)
        [ "${switches:-0}" -ge 3 ] || fail "the map switched theme only ${switches:-0} times"
        [ "${timeouts:-1}" = 0 ] || fail "${timeouts:-?} theme switches gave up waiting for their tiles"
        grep -q "map_engine=.* theme=oaa-dark " /out/app-report.txt \
            || fail "the map did not end on the night theme: $(grep "map_engine=" /out/app-report.txt)"
        ! grep -q "vtm-fallback" /out/app-report.txt || fail "a map theme fell back to the stock one"
        grep "^map_theme_" /out/app-report.txt | while read -r line; do log "$line"; done
    fi
    # P7.2, P7.3: the app own account of the presses the receiver made, and the two
    # choices saved where the next session and the settings screen will read them.
    if [ "$SCRIPT" = controls ]; then
        for want in "dashboard_zoom_presses=3 " "zoom=17.0 " "following=true " \
            "dashboard_pause_presses=1 " "dashboard_notifications_paused=true " \
            "dashboard_day_night=day dashboard_night=false dashboard_head_unit_night=true " \
            "dashboard_day_night_presses=1" "notifications_paused=true"; do
            grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
        done
        adb exec-out run-as $package cat shared_prefs/settings.xml > /out/app-settings.xml 2>/dev/null \
            || fail "no saved settings file"
        grep -q "name=\"day_night\">day<" /out/app-settings.xml || fail "day/night was not saved as day"
        grep -q "name=\"notifications_paused\" value=\"true\"" /out/app-settings.xml \
            || fail "the pause was not saved"
        grep -q "name=\"last_resolved_night\" value=\"false\"" /out/app-settings.xml \
            || fail "the palette in use was not remembered as day"
        grep -E "^dashboard_(day_night|marker)|dashboard_zoom_presses|dashboard_map_view" /out/app-report.txt \
            | while read -r line; do log "$line"; done
    fi
    # P6.2: this source own account of the cluster, beside the receiver own decode of
    # it. The two answer different questions - whether the channel was driven, and
    # whether a second reader could make sense of what arrived - and neither substitutes
    # for an operator looking at a vehicle cluster, which is what G9 asks for. (No
    # apostrophes here: this whole block is a single-quoted argument to sh -c.)
    if [ "$NAVIGATION" = 1 ]; then
        # The channel is opened in every case; what happens after it depends on whether
        # the head unit offered a cluster and whether this source was told to care.
        grep -q "navigation_open=true" /out/app-report.txt \
            || fail "the navigation channel was never opened"
        if [ "$NAVIGATION_CLUSTER" = none ] && [ "$NAVIGATION_FORCE" != 1 ]; then
            # The rule in docs/navigation.md ("Instrument cluster turn-by-turn"), end to end
            # through the app: wait for the cluster rather than assuming it, and send nothing
            # at all to one that never announced itself.
            grep -q "navigation_cluster_starts=0" /out/app-report.txt \
                || fail "a cluster was announced by a receiver told not to"
            grep -q "navigation_cluster_timeout=true" /out/app-report.txt \
                || fail "the silent cluster was not recorded as a timeout"
            grep -q "navigation_states_sent=- " /out/app-report.txt \
                || fail "a navigation state went to a cluster that never announced itself"
            grep -q "navigation_notifications_sent=0 navigation_distances_sent=0" /out/app-report.txt \
                || fail "maneuvers went to a cluster that never announced itself"
            log "navigation: nothing was sent to a cluster that never announced itself"
        elif [ "$NAVIGATION_FORCE" = 1 ]; then
            # The point of the switch: it went out without the head unit go-ahead, and
            # the report says so rather than looking like an ordinary session.
            grep -q "navigation_states_sent=NAV_STATE_ACTIVE" /out/app-report.txt \
                || fail "the cluster was never told a navigation state"
            grep -q "navigation_forced=true" /out/app-report.txt \
                || fail "the forced sequence was not recorded as forced"
            log "navigation: the cluster channel was driven without a go-ahead, and says so"
        else
            grep -q "navigation_states_sent=NAV_STATE_ACTIVE" /out/app-report.txt \
                || fail "the cluster was never told a navigation state"
            grep -q "navigation_focus_type=2 " /out/app-report.txt \
                || fail "navigation focus was never granted"
            log "navigation: the cluster channel was opened, focused and driven"
        fi
    fi
    # The focus script: drawing came back for the last regain, after the flicker checked
    # above while it ran.
    if [ "$SCRIPT" = focus ]; then
        grep -q "projection_focused=true" /out/app-report.txt || fail "drawing did not come back after the last regain"
        grep -E "projection_(frames_rendered|rebuild_on_regain)" /out/app-report.txt | while read -r line; do log "$line"; done
    fi
    # P6.5: the app own account of the drive, beside the receiver own decode of what the
    # cluster was told. The app can say it left the route and re-routed; only the receiver
    # can say the cluster heard it.
    if [ "$SCRIPT" = guidance ] || [ "$SCRIPT" = voice ]; then
        grep -q "navigation_source=route " /out/app-report.txt || fail "the cluster was not driven by the route"
        grep -q "NAV_STATE_REROUTING" /out/app-report.txt || fail "the cluster was never told REROUTING"
        grep -Eq "navigation_arrivals=[1-9]" /out/app-report.txt || fail "the cluster was never told the drive arrived"
        if [ "$REROUTE_MODE" = fail ]; then
            # Asked for and failed, never computed; back on the old route by the drive alone.
            # Failed as the lab hook fails them, an ordinary error: no coverage refusal.
            grep -q "re-route failed after [0-9]* ms: lab: routing failed on purpose" /out/app-report.txt \
                || fail "no re-route failed with the lab hook error: $(grep "re-route failed" /out/app-report.txt | tail -n 1)"
            ! grep -q "outside the OsmAnd maps\|its mirror inside" /out/app-report.txt \
                || fail "a re-route was refused for coverage, which stops re-routes"
            grep -Eq "guidance_reroutes=[1-9][0-9]* guidance_reroutes_done=0 guidance_reroute_failures=[1-9]" \
                /out/app-report.txt \
                || fail "re-routes were not asked for and failed: $(grep "^guidance_reroutes" /out/app-report.txt)"
            grep -q "back on the route after a failed re-route" /out/app-report.txt \
                || fail "guidance never said it was back on the route"
            grep -q "guidance_routes=1 " /out/app-report.txt || fail "guidance followed more than the one route"
        else
            grep -Eq "guidance_reroutes=[1-9][0-9]* guidance_reroutes_done=[1-9]" /out/app-report.txt \
                || fail "no re-route was asked for and computed: $(grep "^guidance_reroutes" /out/app-report.txt)"
        fi
        grep -Eq "guidance_arrivals=1 " /out/app-report.txt || fail "guidance did not arrive exactly once"
        # The recent destinations changed when the destination was set and not again: neither the
        # re-routes nor arriving recorded, removed or cleared any.
        [ "$(grep -c "recent destination " /out/app-report.txt)" -le 1 ] \
            || fail "the drive changed the recent destinations: $(grep "recent destination " /out/app-report.txt)"
        grep -q "guidance_fix_source=vehicle " /out/app-report.txt || fail "guidance did not follow the vehicle"
        grep -Eq "guidance_joined=[1-9]" /out/app-report.txt || fail "guidance never joined a route"
        grep -q "routing_origin=reroute " /out/app-report.txt || fail "the last route was not a re-route"
        for marker in Guidemarker 42.4495 71.231; do
            ! grep -q "$marker" /out/app-report.txt || fail "the report carries $marker"
        done
        grep -E "^guidance_|^navigation_(source|states|last)" /out/app-report.txt | while read -r line; do log "$line"; done
        grep -E "route (computed|failed|requested)|left the route|back on the route|arrived" /out/app-report.txt \
            | while read -r line; do log "$line"; done
    fi
    # P7.4, P7.5: the app own account of the End route press the receiver made, and of the
    # Resume press after it. The route was ended by End route (not by arrival, and not from
    # the phone), and no destination, label or app name reached the report. Before it, Routes
    # was opened and closed: one ask for the other routes, and the map framed once.
    if [ "$SCRIPT" = endroute ]; then
        # Two trips and two presses since P7.4a: the second route is the one that shows the
        # cluster is asked for again after being handed back.
        for want in "dashboard_trips=2 " "dashboard_end_route_presses=2" "dashboard_trip=false " \
            "guidance_state=idle " "guidance_arrivals=0 " "dashboard end route pressed" "route cleared" \
            "dashboard_resume_presses=1 " "media_resume_presses=1" "media_resume_recent=1 " \
            "navigation_focus_requests=2 " "navigation_focus_denials=0 " "navigation_focus_handbacks=2 " \
            "dashboard_routes_presses=2 " "dashboard_routes_open=false " "dashboard_routes_fits=1" \
            "dashboard routes opened" "dashboard routes closed" "live_alternatives_asks=1 "; do
            grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
        done
        grep -q "NAV_STATE_INACTIVE" /out/app-report.txt || fail "the cluster was never told INACTIVE"
        for marker in Guidemarker 42.4495 71.231; do
            ! grep -q "$marker" /out/app-report.txt || fail "the report carries $marker"
        done
        grep -E "^dashboard_(trip|media_idle)|^guidance_state|^navigation_(states|focus)|^media_(players|resume)" /out/app-report.txt \
            | while read -r line; do log "$line"; done
        grep -E "end route|route cleared|route computed|dashboard routes|looked for other routes|live_alternatives_|dashboard_routes" \
            /out/app-report.txt | while read -r line; do log "$line"; done
    fi
    # P7.8, P7.9: the app own account of what the receiver pressed on the flex tile, the call
    # card and the keypad, and of the call itself; then that no sender, text, app name,
    # caller, number or keypad digit reached the report.
    if [ "$SCRIPT" = calls ]; then
        for want in "dashboard_notification_taps=1 " "dashboard_notification_cards=1 " "notifications_read_taps=1 " "dashboard_pause_presses=2 " \
            "notification read aloud" "call ringing ($CALL_ROUTE)" "dashboard call answer pressed" \
            "dashboard call hang up pressed" "dashboard_answer_presses=1 " "dashboard_hang_up_presses=1 " \
            "call_answered=1 " "call_hung_up=1 " "call_route=$CALL_ROUTE " "dashboard_notification_rows_max=2 "; do
            grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
        done
        grep -Eq "notifications_removed=[1-9]" /out/app-report.txt || fail "the removed notification was not seen to go"
        grep -Eq "notifications_rereads=([2-9]|[1-9][0-9])" /out/app-report.txt || fail "un-pausing did not re-read the shade"
        grep -Eq "dashboard_calls=[1-9]" /out/app-report.txt || fail "the dashboard never drew a call"
        if [ "$CALL_ROUTE" = telecom ]; then
            for want in "dashboard_mute_presses=1 " "call_mute_toggles=1 " "dashboard_keypad_opens=1 " \
                "dashboard_keypad_closes=1 " "call_keypad_presses=3 "; do
                grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
            done
            grep -Eq "dashboard_keypad_presses=3($| )" /out/app-report.txt || fail "app report lacks three keypad presses"
            grep -Eq "call_companion_bindings=[1-9]" /out/app-report.txt || fail "Telecom never bound the in-call service"
        else
            grep -Eq "call_fallback_calls=[1-9]" /out/app-report.txt || fail "the call notification was never read"
            timeout 20 adb logcat -d -s OaaLabPlayer:I > /out/lab-player-log.txt 2>&1 || true
            for want in "call ring" "call answer" "call hang_up"; do
                grep -q "$want" /out/lab-player-log.txt || fail "the lab player never logged $want"
            done
        fi
        for marker in Sendermarker Bodymarker Labcaller "Lab Player" 5551234 555-1234 "12#"; do
            ! grep -q -- "$marker" /out/app-report.txt || fail "the report carries $marker"
        done
        grep -E "^dashboard_(flex|calls)|^notifications_|^call_" /out/app-report.txt | while read -r line; do log "$line"; done
        grep -E "call (ringing|active|ended|none)|dashboard (call|notification)|notification read aloud" /out/app-report.txt | while read -r line; do log "$line"; done
    fi
    # P8.1: what the taps did, by the report alone. With an engine: read, stopped by the tap
    # on the card, read again; the grant given back as often as it was asked for. With
    # none: both taps on the row counted as no_engine and nothing asked of the audio system. Either
    # way the lab override was in force and nothing said, whose, or which app is there.
    if [ "$SCRIPT" = speech ]; then
        for want in "dashboard_notification_taps=2 " "dashboard_notification_cards=2 " \
            "dashboard_notification_card_backs=2 " "speech_gate=lab" \
            "speech_media=pause " "speech_read_aloud=true " "speech_focus_held=false"; do
            grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
        done
        if grep -q "speech_ready=true" /out/app-report.txt; then
            for want in "notifications_read_taps=3 " "notifications_read_aloud=2 " "notifications_read_stopped_by_tap=1 " \
                "notifications_read_full_text=2 " "notifications_read_truncated=2 " "notifications_read_skipped_no_engine=0 " \
                "notification read aloud stopped"; do
                grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
            done
            requests=$(sed -n "s/.*speech_focus_requests=\([0-9]*\).*/\1/p" /out/app-report.txt | tail -n 1)
            abandons=$(sed -n "s/.*speech_focus_abandons=\([0-9]*\).*/\1/p" /out/app-report.txt | tail -n 1)
            [ -n "$requests" ] && [ "$requests" -ge 1 ] && [ "$requests" = "$abandons" ] \
                || fail "focus asked for $requests times and given back $abandons"
            grep -Eq "notifications_read_(completed|session_end)=1 " /out/app-report.txt \
                || fail "the last read neither completed nor was ended by the session"
            if [ "$SPEECH_ENGINE" = lab ]; then
                # What the engine was handed, by length alone: sender, a cut text and
                # "Message truncated.", so a little over 400 characters and never the 831.
                timeout 20 adb logcat -d -s OaaLabPlayer:I > /out/lab-player-log.txt 2>&1 || true
                spoken=$(sed -n "s/.*speech \([0-9]*\) characters.*/\1/p" /out/lab-player-log.txt | tr "\n" " ")
                log "the stand-in engine was handed utterances of $spoken characters"
                for length in $spoken; do
                    [ "$length" -le 460 ] || fail "an utterance of $length characters: the read was not cut"
                done
                [ "$(echo $spoken | wc -w)" -ge 2 ] || fail "the stand-in engine was handed $spoken"
            fi
            log "speech: an engine read, was stopped by a tap, and read again"
        else
            [ "$SPEECH_ENGINE" = none ] || fail "the $SPEECH_ENGINE engine never became ready"
            for want in "notifications_read_taps=2 " "notifications_read_aloud=0 " "notifications_read_skipped_no_engine=2 " \
                "speech_focus_requests=0 " "notification read aloud skipped (no_engine)"; do
                grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
            done
            log "speech: no engine; every tap counted as skipped_no_engine"
        fi
        for marker in Sendermarker Bodymarker "Lab Player"; do
            ! grep -q -- "$marker" /out/app-report.txt || fail "the report carries $marker"
        done
        # Never the package of the app that posted; the engine package is speech_engine, by design.
        ! grep -v "^speech_engine=" /out/app-report.txt | grep -q labplayer || fail "the report carries labplayer"
        grep -E "^speech_|^notifications_read|^voice_prompts|^dashboard_notification" /out/app-report.txt | while read -r line; do log "$line"; done
        grep -E "notification read aloud|speech engine|lab speech" /out/app-report.txt | while read -r line; do log "$line"; done

        # P8.3: the sample during the projection, and the switch flipped from the phone.
        # Counted as a sample, never as a prompt; the words never in the report.
        for want in "phone voice guidance off" "phone voice guidance on" "voice_prompts_toggle=on " \
            "voice_prompts_requests=0 " "voice_prompts_started=0 " "voice_samples_requests=1 "; do
            grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
        done
        if grep -q "speech_ready=true" /out/app-report.txt; then
            for want in "voice sample spoken" "voice_samples_started=1 " "voice_samples_completed=1 " \
                "voice_samples_skipped_no_bluetooth=0 " "notifications_read_interrupted_by_guidance=0 "; do
                grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
            done
        else
            grep -q "voice_samples_skipped_no_engine=1 " /out/app-report.txt || fail "app report lacks voice_samples_skipped_no_engine=1"
        fi
        for marker in "Main Street" "500 feet" "turn right"; do
            ! grep -q -- "$marker" /out/app-report.txt || fail "the report carries $marker"
        done
        grep -E "^voice_samples|phone voice guidance|voice sample" /out/app-report.txt | while read -r line; do log "$line"; done

        # P8.3: Play a sample with no projection. The engine is bound for the sample alone
        # and released after it; with the stand-in, how many 40-character utterances it was
        # handed shows the sample reached it. Then the lab Bluetooth override is withdrawn,
        # and the phone must say why nothing was spoken.
        voice_card || fail "no Voice guidance card after the session"
        scroll_to "Play a sample" || fail "no Play a sample button after the session"
        handed() { timeout 20 adb logcat -d -s OaaLabPlayer:I 2>/dev/null | grep -c "speech 40 characters" || true; }
        before=$(handed)
        tap_texti "Play a sample" || fail "could not press Play a sample after the session"
        if [ "$SPEECH_ENGINE" = none ]; then
            sleep 3
            on_screen "no text-to-speech engine" || fail "the phone did not say there is no engine"
            shot voice-sample-idle
            log "sample with no projection and no engine: the phone says so"
        else
            spoken=
            for _ in $(seq 20); do
                if [ "$SPEECH_ENGINE" = lab ] && [ "$(handed)" -gt "$before" ]; then spoken=1; break; fi
                [ "$SPEECH_ENGINE" = lab ] || { sleep 8; spoken=1; break; }
                sleep 1
            done
            [ -n "$spoken" ] || fail "the engine was never handed the sample with no projection"
            sleep 3
            on_screen "Spoken (lab Bluetooth override" || fail "the phone did not say the idle sample was spoken"
            shot voice-sample-idle
            # Released after it: with no projection nothing else holds the engine, so the
            # stand-in service is gone once the sample has ended.
            if [ "$SPEECH_ENGINE" = lab ]; then
                released=
                for _ in $(seq 10); do
                    if ! adb shell dumpsys activity services $labplayer | grep -q LabSpeechEngine; then released=1; break; fi
                    sleep 1
                done
                [ -n "$released" ] || fail "the engine bound for the sample was never released"
            fi
            log "sample with no projection: bound, spoken, released ($before then $(handed) samples handed to the engine)"
            adb shell am start -n $package/.ConnectionActivity --ez lab_speech_bluetooth false > /dev/null 2>&1 \
                || fail "lab intent to restore the Bluetooth gate"
            sleep 2
            tap_texti "Play a sample" || fail "could not press Play a sample without the override"
            reason=
            for _ in $(seq 15); do
                if on_screen "no Bluetooth audio connection"; then reason=1; break; fi
                sleep 1
            done
            [ -n "$reason" ] || fail "the phone did not say there is no Bluetooth audio"
            shot voice-sample-no-bluetooth
            log "sample with no Bluetooth: not spoken, and the phone says why"
        fi
    fi
    # P8.2: the voice script. The toggle pressed twice and on at the end; prompts spoken
    # through the lab engine at prepare and at the turn, the re-route and the arrival
    # announced once each, nothing refused for want of an engine or Bluetooth, and no
    # instruction, street or destination anywhere in the report. The per-stage counts are
    # logged so a run can be compared with the route; the bounds are what any pass of this
    # drive must reach, not an expected count.
    if [ "$SCRIPT" = voice ]; then
        for want in "dashboard_voice_toggle_presses=2 " "dashboard_voice_guidance=on" "voice_prompts_toggle=on " \
            "speech_gate=lab" "speech_ready=true" "voice_prompts_skipped_no_engine=0 " "voice_prompts_skipped_no_bluetooth=0 " \
            "voice_prompts_spoken_arrival=1 " "dashboard voice guidance off" "dashboard voice guidance on" \
            "voice prompt (prepare)" "voice prompt (at_turn)" "voice prompt (reroute)" "voice prompt (arrival)" \
            "speech_focus_held=false"; do
            grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
        done
        count() { sed -n "s/.*voice_prompts_$1=\([0-9]*\).*/\1/p" /out/app-report.txt | tail -n 1; }
        [ "$(count spoken_prepare)" -ge 2 ] || fail "only $(count spoken_prepare) prepare prompts"
        [ "$(count spoken_at_turn)" -ge 2 ] || fail "only $(count spoken_at_turn) at-the-turn prompts"
        reroutes=$(sed -n "s/.*guidance_reroutes=\([0-9]*\) .*/\1/p" /out/app-report.txt | tail -n 1)
        [ "$(count spoken_reroute)" -ge 1 ] && [ "$(count spoken_reroute)" -le "${reroutes:-0}" ] \
            || fail "$(count spoken_reroute) re-route announcements for ${reroutes:-0} re-routes"
        [ "$(count started)" -le "$(count requests)" ] || fail "more prompts started than asked for"
        requests=$(sed -n "s/.*speech_focus_requests=\([0-9]*\).*/\1/p" /out/app-report.txt | tail -n 1)
        abandons=$(sed -n "s/.*speech_focus_abandons=\([0-9]*\).*/\1/p" /out/app-report.txt | tail -n 1)
        [ -n "$requests" ] && [ "$requests" -ge 1 ] && [ "$requests" = "$abandons" ] \
            || fail "focus asked for $requests times and given back $abandons"
        # Never what was said: no instruction, no distance in words, no road.
        for marker in Guidemarker 42.4495 71.231 "Turn " "turn left" "turn right" " onto " " feet" " mile" "Rerouting" \
            "You have arrived" "Street" "Road" "Avenue"; do
            ! grep -q -- "$marker" /out/app-report.txt || fail "the report carries $marker"
        done
        if [ "$SPEECH_ENGINE" = lab ]; then
            timeout 20 adb logcat -d -s OaaLabPlayer:I > /out/lab-player-log.txt 2>&1 || true
            log "the stand-in engine was handed $(grep -c "speech [0-9]* characters" /out/lab-player-log.txt || true) utterances"
        fi
        grep -E "^voice_prompts|^speech_|^dashboard_(trip|voice)" /out/app-report.txt | while read -r line; do log "$line"; done
        grep -E "voice (prompt|guidance)|speech engine|lab speech" /out/app-report.txt | while read -r line; do log "$line"; done
    fi
    # The card script, by the saved report: each way out of a card, those dismissed and
    # come back, the read stopped by the tap on its card, and a reply; and nothing of the
    # notifications, their app or the reply in any report.
    if [ "$SCRIPT" = card ]; then
        for want in "dashboard_notification_taps=7 " "dashboard_notification_cards=7 " "dashboard_notification_card_timeouts=1 " \
            "dashboard_notification_card_backs=1 " "dashboard_notification_dismissals=3 " "notifications_dismissed_returned=3" \
            "notifications_read_stopped_by_tap=1 " "voice_conversations=1 "; do
            grep -q -- "$want" /out/app-report.txt || fail "app report lacks $want"
        done
        grep -Eq "dashboard_notification_card_replies=1$" /out/app-report.txt || fail "app report lacks the reply from the card"
        grep -qx "voice_outcomes=replied:1" /out/app-report.txt || fail "app report has $(grep "^voice_outcomes=" /out/app-report.txt), wanted replied:1"
        [ "$(field mic_lab_clips /out/app-report.txt)" = "$clipno" ] || fail "not every clip was played"
        for marker in Sendermarker Bodymarker "Lab Player" lab0 lab1 lab2 lab3 lab4 chats "be there" "ten minutes" "10 minutes"; do
            for f in /out/app-report*.txt; do
                ! grep -qi -- "$marker" "$f" || fail "$(basename "$f") carries $marker"
            done
        done
        ! grep -v "^speech_engine=" /out/app-report.txt | grep -q labplayer || fail "the report carries labplayer"
        grep -E "^dashboard_notification|^notifications_|^voice_(conversations|commands|outcomes)" /out/app-report.txt | while read -r line; do log "$line"; done
    fi
    # The assistant script, by the saved report: the six outcomes, the retry, every clip
    # played, an utterance started for each of the ten turns that speak (scenes 1 to 4 a
    # question and an answer each, 5 and 6 one line), the presses, and nothing said, heard or
    # found in the report, its snapshots or any scene report.
    if [ "$SCRIPT" = assistant ]; then
        final=/out/app-report.txt
        grep -qx "voice_outcomes=called:1,cancelled:1,mic_failed:1,routed:2,sms_sent:1" $final \
            || fail "app report has $(grep "^voice_outcomes=" $final), wanted called:1,cancelled:1,mic_failed:1,routed:2,sms_sent:1"
        retries=$(field voice_retries $final)
        [ "${retries:-0}" -ge 1 ] || fail "voice_retries=${retries:-none}, wanted at least 1"
        clips=$(field mic_lab_clips $final)
        [ "$clips" = "$clipno" ] || fail "mic_lab_clips=${clips:-none}, but $clipno clips were queued"
        started=$(field assistant_started $final)
        [ "${started:-0}" -ge 10 ] || fail "assistant_started=${started:-none}, wanted at least 10, one for each turn that speaks"
        for want in "voice_parts=destinations:on,text:on,call:on,reply:off,media:on" "voice_conversations=6 " \
            "routing_origin=voice " "dashboard_voice_presses=3 "; do
            grep -q -- "$want" $final || fail "app report lacks $want"
        done
        grep -Eq "voice_session_requests=1 .*voice_session_last_body=0801" $final \
            || fail "the VOICE_SESSION_REQUEST did not arrive as sent: $(grep -o "voice_session_[a-z_]*=[^ ]*" $final | tr "\n" " ")"
        # Names as whole words, so that no longer word containing one counts.
        for marker in John Smith Mom; do
            for f in /out/app-report*.txt; do
                ! grep -qw -- "$marker" "$f" || fail "$(basename "$f") carries $marker"
            done
        done
        for marker in 5125550100 5125550111 5125550122 555-01 "on my way" Walmart Supercenter Rockdale "Round Rock" "weather like" \
            30.6423 97.0323 30.6549 97.0058 30.5086 97.6788; do
            for f in /out/app-report*.txt; do
                ! grep -qi -- "$marker" "$f" || fail "$(basename "$f") carries $marker"
            done
        done
        grep -E "^voice_|^mic_|^assistant_|dashboard_voice_|voice_session_" $final | while read -r line; do log "$line"; done
        cat /out/app-report-scene-*.txt | grep -E "voice: |voice mic:|head unit voice request" | sort -u | while read -r line; do log "$line"; done
    fi
    # P6.3: the route came back, on the routing thread rather than the scene thread or the
    # main thread, and nothing in the report says where it went.
    if [ "$DESTINATION" = 1 ]; then
        grep -q "routing_requests=2 routing_origin=send routing_start=vehicle " /out/app-report.txt \
            || fail "the shares did not route from the vehicle: $(grep "^routing_requests" /out/app-report.txt)"
        grep -q "routing_destinations_refused=1 routing_last_refusal=address-only" /out/app-report.txt \
            || fail "the address-only share was not refused: $(grep "routing_destination" /out/app-report.txt)"
        grep -q "^routing_result=ok routing_thread=aap-route " /out/app-report.txt \
            || fail "no route came back from the routing thread: $(grep "^routing_" /out/app-report.txt | tr "\n" " ")"
        grep -Eq "map_engine=.* route_points=[1-9][0-9]* route_changes=[2-9]" /out/app-report.txt \
            || fail "the map engine never drew both routes: $(grep "map_engine=" /out/app-report.txt)"
        # Spec section 10: no label and no coordinate of any
        # destination in the saved report, whose event log is part of it.
        for marker in Labmarker Viewmarker Sendmarker 42.3551 71.0656 42.4495 71.231; do
            ! grep -q "$marker" /out/app-report.txt || fail "the report carries $marker"
        done
        grep "^routing_\|map_engine=" /out/app-report.txt | while read -r line; do log "$line"; done
        grep -E "destination|route (computed|failed|requested)" /out/app-report.txt | while read -r line; do log "$line"; done
    elif [ -n "$ROUTE" ] && [ "$SCRIPT" != guidance ] && [ "$SCRIPT" != endroute ] && [ "$SCRIPT" != voice ] \
        && [ "$SCRIPT" != traffic ] && [ -z "$POI_AHEAD" ]; then
        grep -q "routing_origin=lab" /out/app-report.txt || fail "the lab route was never requested"
        grep -q "^routing_result=ok routing_thread=aap-route " /out/app-report.txt \
            || fail "no route came back from the routing thread: $(grep "^routing_" /out/app-report.txt | tr "\n" " ")"
        grep "^routing_" /out/app-report.txt | while read -r line; do log "$line"; done
        grep -E "route (computed|failed)|stage=IDLE" /out/app-report.txt | while read -r line; do log "$line"; done
    fi
    # Every installed map is drawn: the engine opened every OsmAnd file as one, and no map failed.
    if [ "${OBF_COUNT:-0}" -ge 2 ]; then
        grep -Eq "data=obf:$OBF_COUNT .*error=-" /out/app-report.txt \
            || fail "the map engine did not open all $OBF_COUNT maps: $(grep "map_engine=" /out/app-report.txt)"
        log "maps: all $OBF_COUNT files drawn as one"
    fi
    # P9: the traffic runs, by the app report, its snapshots and the stand-in counts.
    if [ "$SCRIPT" = traffic ]; then
        final=/out/app-report.txt
        expect() { sed -n "s/.*$1=\([0-9]*\).*/\1/p" tools/here-standin/scenarios/expected.txt; }
        need() { grep -Eq -- "(^| )$1( |$)" "$2" || fail "$(basename "$2") lacks $1: $(grep -oE "(^| )${1%%=*}=[^ ]*" "$2" | tr "\n" " ")"; }
        at_least() { v=$(field "$1" "$3"); [ "${v:-0}" -ge "$2" ] || fail "$(basename "$3") has $1=${v:-none}, wanted at least $2"; }
        need "traffic_key=true" $final
        need "traffic_limit=4500" $final
        need "traffic_selection=$TRAFFIC_SELECTION" $final
        # Whose data the app holds: both when combined, the first named alone on failover
        # (HELD_RE is HELD as an extended regular expression, for need).
        case $TRAFFIC_SELECTION:$TRAFFIC_TANDEM in
            here:*) HELD=HERE HELD_RE=HERE ;;
            tomtom:*) HELD=TomTom HELD_RE=TomTom ;;
            here_tomtom:combined|tomtom_here:combined) HELD=HERE+TomTom HELD_RE="HERE[+]TomTom" ;;
            here_tomtom:failover) HELD=HERE HELD_RE=HERE ;;
            tomtom_here:failover) HELD=TomTom HELD_RE=TomTom ;;
        esac
        # The key, the stand-in descriptions and ids, the reason words and the places.
        for marker in "$TRAFFIC_KEY" "$TOMTOM_KEY" "Lab queue" "Lab slow" "Lab closure" "Lab free" "Lab other" lab-side lab-route \
            "Queue on" "Traffic on" "Closed:" "Faster" "bbox" 42.3551 71.0656 42.4246 71.2016 42.4242 71.2121; do
            for f in /out/app-report*.txt; do
                ! grep -q -- "$marker" "$f" || fail "$(basename "$f") carries $marker"
            done
        done
        grep -E "^traffic_|^dashboard_traffic|map_traffic|dashboard_trip_seconds" $final | while read -r line; do log "$line"; done
        grep -E "traffic|closure|offer|looked for other routes|route (computed|requested)|lab offer layout" $final | while read -r line; do log "$line"; done
        log "stand-in: $(cat /out/here/stats.txt)"
        # Each provider asked only when its data is held (off asks none; its own check below).
        if [ "$TRAFFIC_MODE" != off ]; then
            case $HELD in
                *TomTom*)
                    [ "$(standin tomtom_tiles)" -ge 1 ] || fail "the stand-in served no TomTom flow tile: $(cat /out/here/stats.txt)"
                    [ "$(standin tomtom_incidents)" -ge 1 ] || fail "the stand-in served no TomTom incidents: $(cat /out/here/stats.txt)" ;;
                *)
                    [ "$(standin tomtom_tiles)" = 0 ] || fail "TomTom was asked for $(standin tomtom_tiles) flow tiles with $HELD held"
                    [ "$(standin tomtom_incidents)" = 0 ] || fail "TomTom was asked for incidents $(standin tomtom_incidents) times with $HELD held" ;;
            esac
            case $HELD in
                *HERE*) [ "$(standin flow)" -ge 1 ] || fail "the stand-in served no HERE flow: $(cat /out/here/stats.txt)" ;;
                *) [ "$(standin flow)" = 0 ] || fail "HERE was asked for flow $(standin flow) times with $HELD held" ;;
            esac
            log "stand-in: providers held $HELD"
        fi
    fi
    if [ "$SCRIPT" = traffic ] && { [ "$TRAFFIC_MODE" = offer ] || [ "$TRAFFIC_MODE" = render ]; }; then
        a=/out/app-report-a.txt
        need "traffic_enabled=true" $a
        need "traffic_last_error=none" $a
        need "traffic_following=true" $a
        at_least traffic_runs 2 $a
        at_least traffic_jam_runs 2 $a
        at_least traffic_nogos 1 $a
        at_least map_traffic_pieces 2 $a
        need "map_traffic_stale=0" $a
        need "traffic_attributed=true" $a
        need "dashboard_traffic_attributed=true" $a
        need "traffic_providers_held=$HELD_RE" $a
        # Check 2: the delay against what the same code finds on the host, within a minute,
        # and the trip panel labelling that delay.
        delay=$(field traffic_delay_s $a)
        want=$(expect a_delay_s)
        [ $(( delay > want ? delay - want : want - delay )) -le 60 ] || fail "traffic_delay_s=$delay against the stand-in jam of $want s"
        minutes=$(( (delay + 30) / 60 ))
        need "dashboard_traffic_delay_min=$minutes" $a
        need "dashboard_offer_layout=$OFFER_LAYOUT" $final
        log "traffic offer: delay ${delay} s (host ${want} s), +${minutes} min on the trip panel"
        # The first offer against what the same code finds on the host: made on the engine
        # own way round as soon as that one search returns, within a minute of its saving there.
        offer1=$(grep -m 1 -oE "traffic offer: [0-9]+ min faster" $final | grep -oE "[0-9]+" || true)
        want1=$(( ($(expect a_way_round_saving_s) + 30) / 60 ))
        [ -n "$offer1" ] && [ $(( offer1 > want1 ? offer1 - want1 : want1 - offer1 )) -le 1 ] \
            || fail "the first traffic offer was ${offer1:-none} min faster, the host way round $want1 min"
        # And early, whatever its saving: in the event log the offer is followed by the note
        # of the look whose way round made it ("way round ... (look N); offered", nothing of
        # any look in between), and that look had not ended before ("looked for other
        # routes ... (look N)"; render ends the run while look 1 still searches). An offer
        # held back until its look is over fails here.
        awk "
            !offer && /looked for other routes/ { n = \$0; sub(/.*\\(look /, \"\", n); sub(/\\).*/, \"\", n); ended[n] = 1; next }
            !offer && /traffic offer: [0-9]+ min faster/ { offer = NR; next }
            offer && /looked for other routes/ { exit 1 }
            offer && /way round the traffic found in/ {
                if (\$0 !~ /; offered\$/) exit 1
                n = \$0; sub(/.*\\(look /, \"\", n); sub(/\\).*/, \"\", n)
                if (n in ended) exit 1
                early = 1; exit 0
            }
            END { exit !early }
        " $final || fail "the first traffic offer did not come from the way round of a look before that look ended: $(grep -E "traffic offer:|way round the traffic found|looked for other routes" $final | tr "\n" ";")"
        log "traffic offer: first ${offer1} min faster (host ${want1} min), before its look ended; $(grep -oE "way round the traffic found in [0-9]+ ms \(look [0-9]+\)[^;]*|looked for other routes (in|for) [0-9]+ ms \(look [0-9]+\)(: stopped)?" $final | tr "\n" ";")"
    fi
    if [ "$SCRIPT" = traffic ] && [ "$TRAFFIC_MODE" = render ]; then
        for want in "traffic_offers_kept=1" "dashboard_offers_kept=1"; do
            need "$want" $final
        done
        at_least dashboard_offer_fits 1 $final
        at_least dashboard_offer_refollows 1 $final
    fi
    if [ "$SCRIPT" = traffic ] && [ "$TRAFFIC_MODE" = offer ]; then
        # Check 3: two offers on the card, the first kept, the second taken; each framed
        # and each answer back to following; the route then through the offer via point.
        for want in "traffic_offers_kept=1" "traffic_offers_taken=1" "dashboard_offers_kept=1" "dashboard_offers_taken=1" \
            "routing_via=true"; do
            need "$want" $final
        done
        [ "$ALTERNATIVES" = on ] || need "routing_show_alternatives=false" $final
        at_least traffic_offers_made 2 $final
        at_least dashboard_offers_shown 2 $final
        at_least dashboard_offer_fits 2 $final
        at_least dashboard_offer_refollows 2 $final
        at_least live_alternatives_traffic_looks 2 $final
        at_least traffic_fetches 2 $final
        # The offer taken: the engine way round on a2, or the better way the bubbles found
        # (expected.txt has both), within a minute.
        taken=$(grep -m 1 -oE "traffic offer taken: [0-9]+ min faster" $final | grep -oE "[0-9]+" || true)
        low2=$(( ($(expect a2_way_round_saving_s) + 30) / 60 - 1 ))
        high2=$(( ($(expect a2_saving_s) + 30) / 60 + 1 ))
        [ -n "$taken" ] && [ "$taken" -ge "$low2" ] && [ "$taken" -le "$high2" ] \
            || fail "the offer taken was ${taken:-none} min faster, the host ways round on a2 $low2 to $high2 min"
        log "traffic offer: taken ${taken} min faster (host $low2 to $high2 min)"
        report_requests=$(field traffic_requests_session $final)
        [ "$(standin requests)" = "$report_requests" ] || fail "the stand-in answered $(standin requests) requests, the app counted $report_requests"
        [ "$(standin refused)" = 0 ] || fail "the stand-in refused $(standin refused) requests"
    fi
    if [ "$SCRIPT" = traffic ] && [ "$TRAFFIC_MODE" = closure ]; then
        side=/out/app-report-side.txt
        b=/out/app-report-b.txt
        need "traffic_closure_reroutes=0" $side
        need "traffic_closed_runs=0" $side
        at_least traffic_nogos_hard 1 $side
        need "traffic_closure_reroutes=1" $b
        need "guidance_closure_reroutes=1" $b
        need "routing_origin=closure" $b
        need "routing_through_closure=false" $b
        at_least routing_traffic_points 1 $b
        [ "$(grep -c "closure ahead on the route; re-routing round it" $final)" = 1 ] || fail "not exactly one closure re-route"
        need "traffic_held=false" /out/app-report-off.txt
        need "traffic_enabled=false" /out/app-report-off.txt
        log "traffic closure: one re-route round it, then off with nothing held"
    fi
    if [ "$SCRIPT" = traffic ] && [ "$TRAFFIC_MODE" = drive ]; then
        need "map_traffic_stale=0" $final
        at_least map_traffic_rebuilds 3 $final
        at_least traffic_fetches 1 $final
        grep -E "^projection_frames_rendered|^map_engine=" $final | while read -r line; do log "$line"; done
    fi
    if [ "$SCRIPT" = traffic ] && [ "$TRAFFIC_MODE" = off ]; then
        # Check 5: with the switch off, no connection at all, whatever else was saved.
        [ "$(standin connections)" = 0 ] || fail "the stand-in accepted $(standin connections) connections with traffic off"
        for want in "traffic_enabled=false" "traffic_requests_session=0" "traffic_fetches=0" "traffic_held=false" \
            "traffic_attributed=false" "routing_traffic_points=0"; do
            need "$want" $final
        done
        at_least guidance_joined 1 $final
        log "traffic off: no connection to the stand-in, nothing counted"
    fi
    # P10: the weather runs, by the app report, the stand-in query log and the speech engine.
    if [ "$SCRIPT" = weather ]; then
        final=/out/app-report.txt
        wneed() { grep -Eq -- "(^| )$1( |$)" $final || fail "app report lacks $1: $(grep -oE "(^| )${1%%=*}=[^ ]*" $final | tr "\n" " ")"; }
        wfield() { grep -oE "(^| )$1=[^ ]*" $final | tail -n 1 | sed "s/.*=//"; }
        wleast() { v=$(wfield "$1"); [ "${v:-0}" -ge "$2" ] 2>/dev/null || fail "app report has $1=${v:-none}, wanted at least $2"; }
        # Never a place, a coordinate, a condition, a headline or the fixture text.
        for marker in Lexington Goffstown Waco "LAB FIXTURE" "Partly cloudy" "Thunderstorm" "Flash Flood" "Special Weather" \
            "Air Quality" "Tornado" "Weather alert." 42.4495 43.0206 31.5493 97.1467 "°F" Sendermarker Bodymarker; do
            ! grep -q -- "$marker" $final || fail "the report carries $marker"
        done
        queries=$(grep -c "query " /out/breezy-standin-log.txt || true)
        log "stand-in: $queries queries during the attempt: $(grep -oE "query [a-z]+" /out/breezy-standin-log.txt | sort | uniq -c | tr -s " " | tr "\n" ";")"
        if [ "$WEATHER_MODE" = off ]; then
            for want in weather_enabled=false weather_reads=0 weather_shown=false weather_view_opens=0 weather_notifier_cues=0 \
                weather_lab_cues=0 weather_reading=false; do
                wneed "$want"
            done
            [ "$queries" = 0 ] || fail "the stand-in answered $queries queries with Show weather off"
            # The log was listening: a debug capture after the attempt must show up in it.
            adb shell am start -n $package/.ConnectionActivity --ez lab_weather_capture true > /dev/null 2>&1 || fail "lab intent: capture"
            heard=
            for _ in $(seq 20); do
                if grep -q "query version" /out/breezy-standin-log.txt; then heard=1; break; fi
                sleep 1
            done
            [ -n "$heard" ] || fail "the stand-in log heard nothing even from the capture"
            log "weather off: no query during the attempt; the capture after it was logged ($(grep -c "query " /out/breezy-standin-log.txt) queries)"
        else
            for want in weather_enabled=true weather_permission=granted weather_shown=true; do
                wneed "$want"
            done
            [ "$queries" -ge 1 ] || fail "the stand-in answered no query"
        fi
        case $WEATHER_MODE in
            show)
                for want in weather_provider=ok weather_reading=true weather_view_opens=1 weather_view_closes_tap=1 weather_view_open=false; do wneed "$want"; done
                wleast weather_hours 4
                ;;
            tap)
                for want in weather_provider=ok weather_view_opens=4 weather_view_closes_tap=1 weather_view_closes_view=1 \
                    weather_view_closes_timeout=1 weather_view_closes_call=1 weather_taps_in_call=1 weather_view_open=false; do
                    wneed "$want"
                done
                grep -q "call ringing (telecom)" $final || fail "the call never rang the telecom way"
                ;;
            alert)
                for want in weather_provider=ok weather_alerts_qualified=2 weather_alerts_asked=2 weather_alerts_shown=2 \
                    weather_alerts_dismissed=2 weather_speak_alerts=true weather_alert_level=severe speech_gate=lab; do
                    wneed "$want"
                done
                wleast weather_lab_cues 1
                if [ "$WEATHER_VOICE" = on ]; then
                    wleast weather_alerts_started 1
                    wneed weather_alerts_skipped_toggle_off=0
                    grep -q "weather alert spoken" $final || fail "no weather alert was spoken"
                    if [ "$SPEECH_ENGINE" = lab ]; then
                        timeout 20 adb logcat -d -s OaaLabPlayer:I > /out/lab-player-log.txt 2>&1 || true
                        log "the stand-in engine was handed utterances of $(sed -n "s/.*speech \([0-9]*\) characters.*/\1/p" /out/lab-player-log.txt | tr "\n" " ")characters"
                        grep -q "speech [0-9]* characters" /out/lab-player-log.txt || fail "the stand-in engine was handed nothing"
                    fi
                else
                    wneed weather_alerts_started=0
                    wleast weather_alerts_skipped_toggle_off 1
                    grep -q "weather alert not spoken (toggle_off)" $final || fail "no alert was counted toggle_off"
                fi
                ;;
            stale)
                for want in weather_provider=ok weather_far=true weather_reading=true; do wneed "$want"; done
                wleast weather_reading_age_min 230
                wleast weather_lab_cues 1
                ;;
            unsupported)
                for want in weather_provider=unsupported_major weather_reading=false; do wneed "$want"; done
                ;;
            notifier)
                for want in weather_provider=ok weather_notifier_cues=1; do wneed "$want"; done
                wleast weather_reads 2
                [ "$(grep -c "query weather" /out/breezy-standin-log.txt)" -ge 2 ] || fail "the stand-in answered fewer than two weather queries"
                ;;
        esac
        grep -E "^weather_|weather_shown=|^weather_alerts_" $final | while read -r line; do log "$line"; done
        grep -E "weather|call (ringing|none)" $final | grep -v "^weather_" | while read -r line; do log "$line"; done
        [ -n "${breezylog:-}" ] && kill "$breezylog" 2>/dev/null || true
    fi
    grep -q "^projection_encoder=" /out/app-report.txt || fail "app report lacks the encoder line"
    if [ "$SOFTWARE_ENCODER" = true ]; then
        grep -qx "software_encoder=true" /out/app-report.txt || fail "software encoder not requested"
        grep -q "^projection_encoder=.*hardware=false software=true" /out/app-report.txt \
            || fail "software encoder was not selected"
    fi
    ! grep -q "PRIVATE KEY" /out/app-report.txt || fail "key material in the report"

    [ -n "${toplog:-}" ] && kill "$toplog" 2>/dev/null || true
    timeout 60 adb logcat -d > /out/logcat.txt
    if grep -E "JNI DETECTED ERROR|UnsatisfiedLinkError|Process: $package|Fatal signal .*\\($package|>>> $package <<<" /out/logcat.txt; then
        fail "app crash or JNI error in logcat"
    fi
    log "pass"
  ' || status=$?

# The receiver exits after its script; collect its result.
podman wait "$pod-receiver" > "$out/receiver-exit.txt" 2>/dev/null || true
podman rm -f "$pod-receiver" > /dev/null 2>&1 || true
receiver_status=$(cat "$out/receiver-exit.txt" 2>/dev/null || echo "unknown")
echo "emulator-lab: receiver exit=$receiver_status app exit=$status"
echo "emulator-lab: results in $out"
grep -E "receiver_(video_decoded_frames|checks|check_failed|tap_result|track|guidance|daynight|control|endroute|calls|speech|card|voice|traffic|weather|congestion|assistant)" "$out/receiver.txt" 2>/dev/null || true
# The settings script: the head unit saw one stream, never started again.
if [ "$SCRIPT" = settings ] && ! grep -Eq "(^| )receiver_video_configs=1( |\$)" "$out/receiver.txt"; then
    echo "emulator-lab: FAIL the video was not configured exactly once: $(grep -o "receiver_video_configs=[0-9]*" "$out/receiver.txt")" >&2
    status=1
fi
# P6.4: the route line in the picture the head unit decoded, not only in the app's own
# counters. Route colour (MapEngine.ROUTE_COLOR, 34,199,240) is in no part of the owned
# theme or the dashboard chrome, so the first frames, before any route, must have almost
# none of it and the last ones plenty.
if [ "$DESTINATION" = 1 ] && [ "$status" = 0 ]; then
    python3 tools/route-line-pixels.py "$out/frames" || status=1
fi
# P8.1: the row stays lit while it is read, in the picture the head unit
# decoded, with Back pressed on its card: 5 s after the last tap on it, past its 800 ms
# flash, it is still lit when an engine is reading it and dark when there is none; and it
# was dark after the tap on the card that stopped the first read.
if [ "$SCRIPT" = speech ] && [ "$status" = 0 ]; then
    ready=$(grep -q "speech_ready=true" "$out/app-report.txt" && echo 1 || echo 0)
    read_lit=$(sed -n "s/^receiver_speech=lit while-read //p" "$out/receiver.txt")
    stop_lit=$(sed -n "s/^receiver_speech=lit after-stop //p" "$out/receiver.txt")
    python3 -c "import sys
ready, read, stop = sys.argv[1] == \"1\", float(sys.argv[2]), float(sys.argv[3])
ok = (read >= 0.05 and stop < 0.01) if ready else read < 0.01
print(\"emulator-lab: row lit %.3f while read, %.3f after the stop (engine ready: %s): %s\" % (read, stop, ready, \"ok\" if ok else \"FAIL\"))
sys.exit(0 if ok else 1)" "$ready" "${read_lit:-0}" "${stop_lit:-0}" || status=1
fi
# P9.4: the time the cluster was told against the trip panel's, read from
# the report the app saved at the same moment (app-report-a.txt, stamped app-report-a.time),
# and the rise the receiver saw when traffic arrived against the delay the app added.
if [ "$SCRIPT" = traffic ] && { [ "$TRAFFIC_MODE" = offer ] || [ "$TRAFFIC_MODE" = render ]; } && [ "$status" = 0 ]; then
    python3 - "$out" <<'EOF' || status=1
import pathlib
import re
import sys

out = pathlib.Path(sys.argv[1])
report = (out / "app-report-a.txt").read_text()
at = int((out / "app-report-a.time").read_text())


def field(text, name):
    found = re.findall(r"(?:^|\s)%s=(\S+)" % name, text)
    return found[-1] if found else None


trip = int(field(report, "dashboard_trip_seconds"))
delay = int(field(report, "traffic_delay_s"))
routed = int(field(report, "routing_seconds"))
cluster = None
for line in (out / "receiver-eta.txt").read_text().splitlines():
    parts = line.split(" ")
    if int(parts[0]) <= at:
        cluster = int(parts[1])
rise = re.search(r"eta_first_rise=(-?\d+)->(-?\d+)", (out / "receiver.txt").read_text())
before, after = (int(rise.group(1)), int(rise.group(2))) if rise else (-1, -1)
ok = cluster is not None and abs(cluster - trip) <= 2 and abs((after - before) - delay) <= 60 and abs(trip - routed - delay) <= 60
print("emulator-lab: time to the destination: cluster %s s, trip panel %s s, route %s s + traffic %s s; "
      "the cluster rose %s -> %s (+%s s) when traffic arrived: %s"
      % (cluster, trip, routed, delay, before, after, after - before, "ok" if ok else "FAIL"))
sys.exit(0 if ok else 1)
EOF
fi
[ "$status" = 0 ] && [ "$receiver_status" = 0 ]
