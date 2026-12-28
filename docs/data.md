# Setting up maps, routing and the optional extras

[← Back to the README](../README.md)

The APK contains no map or routing data. The app never downloads any either: it reads the
maps you download in OsmAnd, in place and read-only. Connecting to the car and the test scene work
without them, but the dashboard's map pane, routes, address search and favorites do not.
The **Setup** tab lists anything missing.

| What | File | Needed for | Required? |
| --- | --- | --- | --- |
| [OsmAnd maps](#osmand-maps-obf) | OsmAnd `.obf`, read where they are | The map pane, routes and guidance, address search, map places, search ahead | For the map and navigation |
| [Breezy Weather](#weather-breezy-weather) | An app | Weather in the dashboard header | Optional |
| [HERE or TomTom API key](#live-traffic-here-or-tomtom-api-key) | A key | Live traffic | Optional |
| [Phone certificate](#phone-certificate-pem) | A PEM file | Cars that reject the generated certificate | Only if needed |

## OsmAnd maps: `.obf`

The map, routes and turn-by-turn guidance, address search, map places (POIs), search
ahead and highway exit numbers and signs all come from OsmAnd's own map files, read where
OsmAnd keeps them. Nothing is copied, and HeadLink never writes to them.

1. Install OsmAnd (`net.osmand.plus` or `net.osmand`) and use it to download the regions
   you need, for example `Us_texas_austin_northamerica.obf`. Download every region a trip
   passes through.
2. In OsmAnd, go to **Settings → OsmAnd settings → Data storage folder → Manually
   specified** and choose a shared folder, for example `Documents/osmand`. OsmAnd's
   default folder is private to OsmAnd, so other apps can't open it.
3. In HeadLink, go to the **Maps** tab, find **OsmAnd maps** (the first card), tap
   **Choose folder**, and pick that folder. The grant is read-only.

The app reads only `.obf` files directly inside that folder. It skips contour lines
(`.srtm.obf`, `.srtmf.obf`), Wikipedia (`.wiki.obf`), the world basemap, and downloads
that are still in progress. Every map in the folder is drawn and routed across together,
so a trip that crosses regions needs no switching. To add or update a map, do it in
OsmAnd.

A destination that none of the maps covers is refused rather than searched for: the
phone names the reason, and the car's turn card says "No map covers this place"; see
[Navigation](navigation.md#coverage-refusal). Once a map is added in OsmAnd, the next
time HeadLink reads the folder it asks for that trip again.

### Upgrading from 0.11 or earlier

Versions before 0.12 also used Mapsforge `.map` files for the map and BRouter `.rd5`
tiles for routing, imported into the app or swept in from a drop folder. Those are gone.
On startup 0.12 attempts the cleanup: it deletes the imported files from its own storage,
releases the drop-folder permission, and forgets the old map and routing engine
switches. It runs on every start and does nothing once there is nothing left. The files
in your old drop folder, if any are left, are yours to delete. The
OsmAnd maps folder grant is kept.

## Weather: Breezy Weather

Weather is off by default. It comes from Breezy Weather's data on the same phone. HeadLink
itself makes no network connection for it.

1. Install Breezy Weather (`org.breezyweather`), add your location, and let it refresh
   once.
2. In HeadLink's **Settings** tab, turn on **Show weather**. Breezy then asks you to grant its provider
   permission. If you skip that, use **Grant**.

HeadLink can't make Breezy refresh. The weather shown is as recent as Breezy's last
refresh.

## Live traffic: HERE or TomTom API key

Live traffic is off by default. It, the [Home Assistant button](#home-assistant-button) and
[Dawarich](#dawarich) are the only features that use the network. It takes a key from HERE, TomTom or both.

1. For HERE, create a HERE platform account at <https://platform.here.com/> and make an API key.
   The free Base Plan includes 5,000 transactions a month. HeadLink stays well under that.
2. For TomTom, create a key in TomTom's developer portal, <https://developer.tomtom.com/>.
   The free tier includes 2,500 incident requests and 200,000 flow tiles a month. The card's
   TomTom incident limit defaults to 2,250 (you can set 1 to 1,000,000); flow tiles have a
   fixed cap of 180,000 a month that is not on the card.
3. In the **Live traffic** card on HeadLink's **Maps** tab, choose the **Provider**, paste
   each key into **HERE API key** or **TomTom API key** and tap **Save key**; the switch is
   enabled only once a key is saved. Turn traffic on, read the disclosure of what is sent
   with the chosen providers' terms, and tap **Turn on**. With both, **Using both** picks
   Combined (both every refresh) or Failover (the second only when the first cannot answer).

The keys belong to you, and you are responsible for how they're used. They are stored in the
app's private preferences and are left out of backups and diagnostic reports. They are never
in the APK or this repository. Requests go to `data.traffic.hereapi.com` and
`api.tomtom.com` (TomTom's key in a header, never in the URL), and only while a route is
being followed.

## Home Assistant button

An optional button on the car's dashboard that calls one service on your own Home
Assistant server, such as `cover.open_cover` on `cover.garage_door`, `switch.turn_on` on
`switch.gate_opener`, or `automation.trigger` on `automation.im_home`. It is off by default.

1. In Home Assistant, open your profile, then **Security**, and create a long-lived access
   token. A token for a separate, non-admin user is safer.
2. In the **Home Assistant** card on HeadLink's **Settings** tab, enter the server's https
   address (the one that works away from home), the token, the service as
   `domain.service`, and the target entity (or several, separated by commas, or none). Tap
   **Save**, then **Check**. Check only reads from the server: it confirms the token, that
   the service exists and that each target is a known entity, without calling anything.
3. Turn on **Show the Home Assistant button**.

One tap on the button calls the service once; it turns green with a tick or red with a
cross to say how it went. Where it sits is under [the dashboard's header](dashboard.md#header).
The token is stored encrypted with a key held in the Android Keystore, is left out of
backups and diagnostic reports, and is sent only to the address you saved. Plain http is
not supported: Android blocks it in release builds.

## Dawarich

[Dawarich](https://dawarich.app) is a location history server you can run yourself.
HeadLink can send it the position it already has while it is connected to the car. It is off by
default, tracks nothing between drives, and needs no permission of its own.

1. In Dawarich, open your account page and copy the API key.
2. In the **Dawarich** card on HeadLink's **Settings** tab, enter the server's https address
   (the one that works away from home) and the key. **Device id** is the tracker name
   Dawarich files the points under, `headlink` unless you change it; **Seconds between
   points** is 5 to 600, 30 unless you change it. Tap **Save**, then **Check**, which
   confirms that the server answers and takes the key, without sending a point.
3. Turn on **Send my drives to Dawarich**, read what is sent and where, and tap **Turn on**.

The points are the car's own fixes when it reports a position, otherwise the phone's, if
location is allowed. The car sends no time with a fix, so its points carry the time each
one arrived; they also leave out accuracy and altitude, because the units the car sends
those in are not established. No point is recorded while the position has not been updated.

Points that cannot be sent wait on the phone, at most 10,000 and for up to 7 days, and go
once the server answers, on that drive or a later one. The card shows the last send, how
many are waiting and the last problem:

| The server's answer | What HeadLink does |
| --- | --- |
| Accepted (2xx) | The points are deleted from the phone |
| None, 5xx or a redirect | Keeps the points and tries again after 15 seconds, then longer each time, up to 5 minutes. Redirects are never followed |
| 401 | Keeps the points and sends nothing until you save the address or key again. Dawarich also answers 401 for an inactive account |
| Any other 4xx | Drops that request's points (100 at most), so they can't block the rest, and pauses as above |

**Clear waiting points** deletes them, and so does removing the key or the address (empty it
and tap **Save**). If the phone's storage refuses the deletion, HeadLink remembers it across
restarts and keeps trying: the card says so, the points are not sent to any server, and no new
one is kept until it is done. Turning the switch off keeps them. The key is stored encrypted with a key
held in the Android Keystore and is left out of backups and diagnostic reports. Plain http
and self-signed certificates are not supported. If another app on the phone already reports
to the same server, each drive will be there twice, under the two device ids.

## Phone certificate: PEM

The app generates its own phone certificate, and most testing needs nothing more. Some
cars reject it: the 2024 Ford SYNC 4.0 answered with `AUTH_COMPLETE -3` (see the
[protocol notes](protocol.md)). For a car like
that, use **Import certificate** in the **Phone certificate** card on the **Settings** tab. Pick one PEM file that contains the source
certificate, then any intermediate certificates in issuer order, then the matching
unencrypted RSA-2048 private key. A valid import replaces the current certificate and the cars
you have trusted stay trusted. Use only a certificate you are authorized to use. This repository
does not provide one, and importing one does not guarantee that a car will accept
it.

The phone certificate has expired once any certificate in its file is past its end date. HeadLink refuses
to import one, and says when it expired, unless **Allow an expired certificate** is on in the same
card. With that on, it asks you to confirm before replacing the current certificate: some cars
might not accept an expired one, and possibly none will. A certificate that is not valid yet is
always refused.

