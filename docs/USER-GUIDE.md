# CarboGO V2 user guide

[Version française](NOTICE.md)

Version 2.1.0 for Android · 1 January 2027

CarboGO plans your trips across the whole of France directly on your phone: trains, TGV and OUIGO, metro, RER, tram, cable car, bus, coach, boat, walking, cycling, Vélib and Vélo'v. The app is free, with no account and no ads. It is independent of the transport operators and does not sell tickets.

This guide describes V2. For V1, limited to the Paris region (Île-de-France), read the [V1 guide](https://github.com/ChatCarbo/CarboGO/blob/main/docs/USER-GUIDE.md).

## Choosing the language

The app is in French if your phone is in French, otherwise in English. To choose yourself, open Settings (the icon to the right of the search bar): "Langue · Language" is at the top. Station names stay in French, as do the disruption messages written by Île-de-France Mobilités.

## Getting started

1. Install CarboGO from Google Play or [GitHub](https://github.com/ChatCarbo/CarboGO/releases/latest). On GitHub, take the `arm64-v8a` file; `armeabi-v7a` is for old 32-bit phones. Android may ask you to allow installation from your browser. If you already have V1 from the same source, V2 updates it and keeps your favourites, settings and CO₂ summary. To move from GitHub to Google Play, or the other way round, export your data (Settings > Backup), uninstall, install, then import.
2. At first launch, the app downloads the latest timetables if they are newer than its own (about 15 MB at most). "Continue without waiting" opens the home screen at once, and without a connection the app does without. It then asks which maps to keep ("Maps and real time"). "Keep the map around me" is already on and usually takes 10 to 25 MB. You can also keep a whole region. With a small data plan, turn off "Real time outside the Paris region": in the other regions it often downloads less than 1 MB for 15 minutes of a trip, but up to 15 MB in a few cities. No map or regional real time is downloaded before you choose, and you can change this later in Settings.
3. Tap "Turn on location" to see nearby departures and start from your location. You can also do without it and type your starting point.
4. At your first "Go", accept notifications: they carry the guidance alerts.

| Phone | Minimum | Recommended |
| --- | --- | --- |
| Android | 10 | 14 or later |
| Memory | 3 GB | 6 GB or more |
| Free space | 500 MB | 1 GB, with the offline map |

The app also installs on Android 8 and 9, but it has not been tested there.

**Timetables:** those of the trains and of Île-de-France are already in the app, for about two weeks. Those of another region are downloaded when you need them (5 MB at most). The app then fetches the new ones every week, on Wi-Fi or mobile data. To save your data plan, turn off “Also download on mobile data” in Settings → Timetables.

**New version of the app:** when you open CarboGO, it offers you the new version, on the Google Play screen or in a message that leads to GitHub, depending on where your app came from. You can decline: the offer comes back at a later opening, not before the next day. If the app came from F-Droid, F-Droid takes care of it.

## Travelling across France

The app covers the thirteen regions of mainland France and Corsica, Guadeloupe, Martinique, French Guiana, Réunion, Mayotte and Greater Nouméa. The trains of Corsica are still missing.

- **Trains are always there**, for the whole of France, including TGV and OUIGO.
- **The metros, trams, buses and coaches of a region are added automatically** when a trip, a favourite or your location leads there. In the search, these stops are under "In other regions". A place can also be found through the nearest large city: "aéroport de Bordeaux" gives the Aéroport de Mérignac stop.
- **A message follows this addition**, which takes a few seconds. The trips then update by themselves.
- **Overseas**, times are those of the place of departure. There is no offline map and no real time.

## Finding a trip

1. On the home screen, tap "Where are you going?".
2. Type a station, a stop or an address, then choose it from the list. The field turns green when the place is recognised.
3. Check the starting point. "My location" is offered if location is on.
4. Tap "Find trips".

You can also press and hold on the home screen map: that point becomes the destination. To start from or arrive at a specific station, tap "Start stations" or "Destination stations" below the fields.

### Seeing the timetable of a station

In the search list, tap the clock to the right of a station, a stop or a favourite place. You see the next three departures of each line, in each direction, without location or connection. These are scheduled times, without real time. Departures more than two hours away are under "Show later departures". "Go to this station" starts a trip search.

### Choosing the time

- "Leave at" and "Arrive by" say whether the time is for departure or arrival.
- Tap "Leave now" to change the time and day. The timetables cover about two weeks.
- "− 15" and "+ 15" shift the time by 15 minutes.

### Choosing a tab

| Tab | What it offers |
| --- | --- |
| Fast | The shortest trips, among departures in the next 20 minutes. Without a metro, the next train within the hour is shown too |
| Comfort | Fewer changes or less walking; absent if the fastest trip is already the most comfortable |
| Green | On foot, by bike, by Vélib (Paris) or Vélo'v (Lyon), or cycling or walking to public transport, 30 min at most |

The leaf marks the public transport trip that emits the least CO₂.

### Taking a TGV, or doing without

A trip that must be booked shows "Booking required"; the other trips in the same list then show "No booking". If the fastest trips all need a booking, the app adds up to three trips that do not.

To buy a ticket, open the trip and tap "Open SNCF Connect": you choose your outward and return trips there. For Trenitalia, FlixBus, Corsica Linea and the boat to the island of Yeu, the button opens the company's website. CarboGO knows neither the prices nor the seats left.

### Avoiding a line, a station or a mode

Tap "Avoid…" on the search screen, then add what you do not want to take. This choice is kept for later searches. In the details of a trip, the "Avoid" button (followed by the name of the line, or "Avoid this line") only applies to the current search; "Always avoid", in the results, keeps it.

### Avoiding station stairs

Tap "Avoid…", then "Station stairs". CarboGO then only offers metros and trains taken at a station its network lists as step-free, from street to platform, often by lift. Buses and trams are still offered.

Before you leave, keep three things in mind:

- The app does not know if a lift is out of order: check with the network if you cannot use stairs.
- It does not know about stairs in the streets.
- Outside Île-de-France, access to trains is unknown, so they are not offered. For metros, Lille, Rennes and Toulouse publish it; Marseille lists no step-free station.

In a wheelchair, you may also need staff help to board the train: the app does not say so.

## Reading a trip

Tap a trip to see its steps. For each line, you will find:

- the direction, the number of stops and the next departures;
- the list of stops and their times, which you can expand to follow the ride stop by stop;
- the real-time status, where the network publishes it; outside Île-de-France, a departure announced as cancelled is no longer offered and the app looks for another trip;
- in Île-de-France, the estimated crowding, from one to four dots, based on usual station entries;
- sometimes, in Île-de-France, advice on where to board the train before a change.

Each trip names the passes that match it: Navigo in Île-de-France, the region's pass on its trains (Rémi, Nomad, Aléop…), the network's pass on its buses, trams and coaches. Check the conditions before you buy: on trains, a regional pass is often valid for a single route only. "Share trip" sends the steps as text.

"Tight connection" appears when there is little time to change and missing the vehicle would make you wait a long time. The step says how many minutes you have and when the next one leaves. If a delay is announced, it can become "risky" or "probably missed". There is no warning in the metro if the next one comes right away.

"Rain likely" appears if part of the trip on foot or by bike may be in the rain, today or tomorrow. You can turn this warning off in Settings > Weather.

### Knowing whether a network has been checked

The details of a trip say whether its networks have been checked:

- "Checked on a real trip": someone used this network with the app, on the date shown;
- "Compared with the official planner": trips drawn at random give the same result as the network's own tool, on the date shown;
- "Best effort": the timetables are those the network publishes, not checked yet. This is the case for most networks.

### Reporting an error

In the details of the trip, tap "Report an error", then choose what is wrong: wrong time, misplaced stop, missing line or something else. You see the exact text before anything is sent. "Open GitHub" prepares a public message, to submit with a free account; "Copy" lets you send it another way.

## Being reminded before you leave

In the details of a trip, tap the bell, then choose when to be reminded: when it is time to leave, or from 5 min to 1 h before. The notification says when to leave and what to take. Tap it to see the trip again with its delays: the reminder only knows the scheduled times.

Your upcoming reminders are on the home screen; the cross removes them. If the trip starts directly with a train or a bus, the time is that of its departure: add the time to get to the stop.

If the app offers it, tap "Allow on-time reminders". Without this permission, Android may delay the reminder, sometimes by an hour.

## Being guided with "Go"

Location is required. Open a trip, then tap "Go".

- **On public transport:** the app counts the remaining stops and alerts you with "Get off at the next stop". Underground, without GPS, it follows the timetable; keep listening to the announcements.
- **Connection at risk:** if an announced delay may make you miss it, the app alerts you and gives the time of the next vehicle.
- **Getting off:** in Île-de-France, the app says which exit to take to reach an address, for example "Exit 4, boulevard Voltaire". If the exit is closed, follow the signs.
- **On foot:** a green banner gives the next direction and the distance. If you leave the route, the app recalculates it. If you move far away from the trip, it offers "Recalculate".
- **Screen off:** guidance continues, with a permanent notification.
- **On arrival:** guidance stops by itself and the CO₂ saved is added to your summary. To stop earlier, tap "Stop", in the app or in the notification.

If alerts do not arrive with the phone in your pocket, open Settings, then "Stop limiting CarboGO". Then accept the Android request.

## Saving favourites

- **A place:** in the search list, tap the star to the right of a station, then name it, for example "Home" or "Work". The first four places are shown on the home screen.
- **A trip to a station, from a station or your location:** open it and tap the star at the top of the screen. It appears in "Favourite trips".

## Following service status

- **In Île-de-France:** the "Status" line on the home screen opens the current disruptions, with one row per line: suspended lines first, then disrupted lines, then information. Each row says what is happening and until when. Tap it to read the official messages, in French. An orange "i" marks a disrupted line, a red "i" a suspended line. The app no longer offers the suspended line or section, says why above the trips, and avoids the stations not served.
- **Elsewhere in mainland France:** the app shows the delays and cancellations of the trains and networks it follows live. For the others, it writes "scheduled time".

## Seeing the CO₂ you saved

Tap the "CO₂ saved" line on the home screen to read your total per month or per year, compared with driving. Only trips followed with "Go" to the end are counted. These are estimates, based on ADEME factors.

To change the unit, turn on "Count in litres of cow fart" in Settings. This fun unit also adds achievements to unlock.

## Finding the stations you have been through

In "My CO₂", tap "Stations visited". The train, metro, tram or cable car stations where you board, change or get off during "Go" are ticked there, with the date of your first visit. Bus, coach and boat stops are not included. "Clear the list" empties it.

## Settings

Open the settings with the icon to the right of the search bar.

| Setting | What it is for |
| --- | --- |
| Langue · Language | Choose French, English or the phone's language |
| To avoid | Lines, stations, modes and station stairs the app leaves out of all trips |
| Walking | Choose your pace: slow, normal or fast. Changes take it into account |
| Real time | Turn off real time outside Île-de-France, for a small data plan. Enter your own PRIM key for Île-de-France; optional, the app works without it |
| Weather | Show or hide likely rain |
| Vélib and Vélo'v | Choose mechanical or electric bikes |
| Timetables | See their dates, the regions added and the networks checked; turn off mobile data |
| Offline map | Keep the map around you, add or remove a whole region |
| Guidance | Receive alerts with the phone in your pocket |
| CO₂ | Choose the fun unit |
| Backup | Export or import favourites, settings, summary and stations visited |

## Using CarboGO without a connection

Searching between stations and stops, scheduled times and guidance on public transport work without the Internet.

| Feature | Without a connection |
| --- | --- |
| Trips, scheduled times and station timetables | Yes |
| Map | Yes, around your location, your favourites and the trips you opened, and in the regions kept whole |
| Address search | No |
| Walking route along streets | Only if it was loaded before, otherwise a straight line |
| Real time, up-to-date traffic info, Vélib and Vélo'v availability | No |

The map of a whole region is only downloaded on Wi-Fi.

## Changing phones

1. On the old phone, open Settings > Backup and tap "Export".
2. Copy the file to the new phone.
3. Tap "Import" in the same place. The data already there is kept.

Do the same to bring the favourites and summary of "CarboGO beta" into CarboGO; you can then uninstall the beta.

## Privacy

Favourites, settings, summary and stations visited stay on the phone, unless you export them, share a trip or transfer your data to a new phone.

Some features send data. To draw a walking route, its start and end points, which may be your precise location, are sent to IGN. The addresses you type are sent there too. Downloading a region or a piece of map shows GitHub the area requested, a square of about 6 km at the most precise, never your exact location. The full list is in the [privacy policy](PRIVACY.md).

## Solving a problem

| What you see | What to do |
| --- | --- |
| "Location not found" | Go outdoors or near a window, then tap "Try again". By GPS only, allow one to three minutes. |
| "Location unknown" or "Location not found yet" | Turn on location, wait a moment, or choose a starting station. |
| "Timetables not added yet" | Tap "Add" or "Try again", with the Internet. |
| "Choose from the list" | Tap a place offered below the fields: text alone is not enough. |
| "No more trips at this time" | Tap "Show this trip" if a next departure is offered, or remove an item to avoid. |
| "Real time unavailable" | Check the connection. Scheduled times still apply. |
| "Timetables expired" | Connect to the Internet and reopen the app: it downloads the timetables of the week. |
| Departure reminder missing or late | Open the bell of the trip: it says what to allow. Force-stopping the app clears the alarm until you open it again. |
| No alert during guidance | Allow CarboGO notifications in Android, then tap "Stop limiting CarboGO" in Settings. |

## Contact

Open Settings > About > "Contact me / report a problem": this button leads to a public page on GitHub, where a free account is needed. Do not write anything personal there. For a wrong time, use "Report an error" in the details of the trip instead.

Give the version of the app, the phone model, the trip you searched for and the time.
