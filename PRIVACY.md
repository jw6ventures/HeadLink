# HeadLink privacy policy

Effective 24 December 2026. Applies to the HeadLink Android app
(`com.jw6ventures.headlink`) published by JW6 Ventures.

## The short version

HeadLink has no account, no ads, no analytics, no crash reporting, and no server of its
own. It keeps what it needs on your phone. It sends something over the internet only when
you turn on one of three optional features, and then only what is described under
[Live traffic](#live-traffic-here-tomtom), [Home Assistant button](#home-assistant-button)
and [Dawarich](#dawarich). Dawarich is the one that sends your position: to a server you
choose, and only if you turn it on.

## What stays on your phone

These are stored in the app's private storage. Android backup and device transfer are
turned off for all of it, so none of it is copied to a cloud backup or a new phone.

- **Settings** you choose in the app.
- **The phone's source identity** (a certificate and private key) and **the certificates
  of head units you have trusted**. These are how the car and the phone recognise each
  other.
- **Map, routing and address files** you import. HeadLink never downloads them.
- **Saved places**, until you remove them.
- **Recent destinations:** the name and coordinates of the last five places you set as a
  destination, including ones you did not drive to. A saved place is not kept here as
  well. You can remove one, or clear them all, on the Home screen.
- **Where you parked:** the car's last position when a drive ends, so you can walk back
  to it. Only the latest one is kept, and **Forget** on the Home screen deletes it.
- **Your learned driving pace**, if Learn my pace is on: how your driving time compared
  with the route's estimate, per kind of road and per area about 15 miles across. It
  records which areas you have driven in, but no routes, times of day or positions within
  an area. **Forget learned pace** on the Routing screen deletes it.
- **Diagnostic reports** of each connection attempt. A report records how the connection
  went (timings, counters, what the head unit offered, errors). It does not contain your
  location, destinations, routes, callers, phone numbers, contacts, notification content,
  or anything you said. Device
  serial numbers are redacted and Wi-Fi network names are replaced by a salted hash.
- **Route capture**, only if you turn on Capture routes for replay in Diagnostics (it is
  off until you do). Every route request for your destination writes an entry to its own
  file, including unsuccessful attempts, re-routes and the automatic retries made while
  no route is found, so even a drive where no route was found leaves a record of where
  you went. An entry holds the start position (the car's or your phone's), its heading,
  the destination, any via point, your routing settings, and the route's length, time
  and road names. It is never put in a diagnostic report, holds no traffic data, and
  keeps about the last 2 MB. **Delete route capture** deletes it.
- **Your HERE and TomTom API keys**, if you enter them.
- **Your Home Assistant server address, service, target and access token**, if you set up
  the Home Assistant button. The token is encrypted with a key held in the Android
  Keystore, is never shown again once saved, and is left out of diagnostic reports.
- **Your Dawarich server address, API key, device id and interval**, if you set up
  Dawarich, with the time of the last send and the last error. The key is encrypted in the
  same way, is never shown again once saved, and is left out of diagnostic reports.
- **Drive positions waiting to be sent to Dawarich**, if you turned it on and your server
  could not be reached: where you were and when, with speed, bearing, accuracy and altitude
  where known. At most 10,000 points are kept, and points older than 7 days are deleted the
  next time HeadLink opens the list. Each is deleted once your server has accepted it.
  **Clear waiting points** on the Dawarich card deletes them all, as does removing the
  server address or the key. If the phone's storage refuses, HeadLink says so on the card,
  never sends them, and tries again until they are gone. Turning Dawarich off keeps them. They are not encrypted beyond
  Android's own storage encryption.

Uninstalling HeadLink deletes all of it.

## What HeadLink reads, and only when you turn it on

Each of these is optional and off until you enable it. Android asks you for the matching
permission at that point, and you can withdraw it at any time in Android's settings.

- **Location.** Used only when the car does not report its own position, and to route a
  destination before you plug in. The position stays on the phone, unless you turn on
  [Dawarich](#dawarich), and is never put in a report.
- **Notification access.** Used to show what is playing on the head unit, to show
  notifications on the dashboard if you turn that on, and for call buttons when the call
  controls grant is not set up. Notifications are held in memory for the drive only and
  are never saved or reported. Android does not offer a narrower permission, so while
  access is granted the app is technically able to see all notifications; it reads them
  only for the features you have turned on.
- **Calls.** With Call controls on, HeadLink sees the current call so it can answer,
  decline or hang up from the dashboard. Callers, numbers and keypad digits are never
  saved or reported.
- **Phone state.** Used only for the signal-strength bars on the dashboard.
- **Nearby devices (Bluetooth).** Used to find and link your car for wireless projection.
  Device names and addresses are not put in reports.
- **Weather.** Read from the Breezy Weather app on your phone, if installed and allowed.
  No network is used for it.

## Voice input

All five parts of voice input are available: saying a destination, texting a contact,
calling a contact, replying to messages, and media control. Voice input is off by
default, each part is turned on on its own in Settings > Voice input and is off by
default too, and each part asks for its permission only when you turn that part on.

- **Microphone.** HeadLink listens only after you press the voice button, through your
  car's own microphone, whose sound comes over the same connection as the car's screen;
  it needs no microphone permission and never uses the phone's microphone. Speech is turned into text on the phone,
  with a speech model file you supply. No audio or text is sent anywhere for this. The
  audio is kept in memory only until it is turned into text, and is never saved.
- **Contacts.** Used only to find the person you name when you say "Text John". Names and
  numbers are read on the phone, held in memory while voice input is on, and never saved
  or put in a report.
- **SMS.** Used only to send a text you have confirmed, either by saying yes after
  HeadLink reads it back or by tapping Send. HeadLink cannot read your texts. Android
  keeps a copy of a sent text in your messages, as it does for any text you send.
- **Replies.** With notification access, HeadLink can send a reply you have confirmed
  through a message notification's own reply button, in apps such as QUIK SMS and
  Element. It does not sign in to any messaging service.
- **Calls.** With the Contacts and Phone permissions, HeadLink places one call to the
  contact you name, after saying "Calling" and their name; tapping Cancel on the car's
  screen while it speaks stops the call. Nothing about the call is kept by HeadLink.
- **Media.** Play, pause, next and previous need no permission. Playing something by name
  asks the playing app to search for it, which uses notification access.

What you said, and the text of your messages, is never saved by HeadLink or put in a
diagnostic report.

## Live traffic (HERE, TomTom)

Live traffic is off by default and needs your own HERE or TomTom API key. You choose HERE,
TomTom or both; with both, each refresh asks both (Combined) or the second only when the
first cannot answer (Failover). While it is on and a route is being followed, HeadLink
sends each provider it asks, every 10 minutes (or the interval you set):

- the rectangle around the next 30 km of your route, which shows the provider roughly
  where you are (TomTom receives it as map tile numbers for its flow tiles and as
  rectangles of at most 9,000 km² for its incidents), and
- your API key for that provider.

The card's **Test** button sends each chosen provider with a saved key one request for a
small fixed area of downtown Dallas, with the key; it sends nothing about your location.

Each provider also sees your IP address and the time of each request. HeadLink does not
send your destination or the route itself. HeadLink keeps nothing it receives beyond the
next response. Each provider's handling of this data is governed by its own privacy
policy: HERE's at <https://legal.here.com/us-en/privacy> and TomTom's at
<https://www.tomtom.com/privacy/>.

## Home Assistant button

The Home Assistant button is off by default. You set it up with the address of your own
Home Assistant server, a long-lived access token you create there, and the service and
target to call. HeadLink then connects to that server, over https only, at two moments:

- when you tap the button on the car's screen, it calls that one service on that target
  once, and
- when you tap **Check** in Settings, it reads from the server to confirm the token, that
  the service exists and that each target is a known entity, without calling anything.

Each request carries your token. Nothing is sent in the background, and HeadLink sends
nothing about your location, route or phone. Your Home Assistant server is yours, so what
it records is under your control.

## Dawarich

Dawarich is a location history server you run yourself, or have an account on. Sending to
it is off by default. You set it up with the server's address and an API key from your
account there, and HeadLink shows what will be sent and where before it is turned on.

While it is on, and only while HeadLink is projecting to a car, HeadLink records one point
every 30 seconds (or the interval you set, from 5 seconds to 10 minutes) and sends it to
that server, over https only. A point holds:

- your position and its time: the car's own position when it reports one, otherwise the
  phone's, if you have allowed location,
- the speed, bearing, accuracy and altitude, where known, and
- the device id you set (`headlink` unless you change it).

Each request carries your API key, and the server also sees your IP address. Points that
cannot be sent wait on the phone (see [above](#what-stays-on-your-phone)) and are sent
during the same drive or a later one; nothing is recorded or sent between drives. The
**Check** button reads your account from the server to confirm the key, keeps none of it,
and sends no position. What the server keeps, and for how long, is up to you or whoever
runs it.

With live traffic, the Home Assistant button and Dawarich all off, HeadLink makes no
internet connection, unless you tap **Check** or **Test** on one of their cards.

## Other apps HeadLink works with

- **Text-to-speech.** Spoken turn prompts and alerts are produced by whichever speech
  engine is the system default on your phone. HeadLink may send upcoming turn prompts
  to that engine in advance. The resulting audio is cached temporarily and is not
  kept after projection. If the engine uses the network, its publisher's policy applies.
- **Sharing.** If you export a diagnostic report or a route capture, or share a
  destination into HeadLink, the app you share with or from handles that data under its
  own policy.
- **The car.** Like any Android Auto source, HeadLink sends the car the video it draws,
  media and navigation information, and touch responses, over USB or the car's own
  Wi-Fi. What the car does with it is up to the car's maker.

## Children

HeadLink is not directed at children and collects no personal information from anyone.

## Changes

Changes to this policy are published in this file in the project repository, with the
effective date updated. The history of every change is in the repository's commit log.

## Contact

Questions about this policy: open an issue at
<https://github.com/jw6ventures/headlink/issues>.
