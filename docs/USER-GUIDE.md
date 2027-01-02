# CarboGO user guide

[Version française](NOTICE.md)

Version 1.0.9 for Android · 2 January 2027

CarboGO plans your trips in the Paris region (Île-de-France) directly on your phone: metro, RER, Transilien, TER, tram, cable car, bus, walking, cycling and Vélib. The app is free, with no account and no ads. It is independent of Île-de-France Mobilités and the transport operators, and does not sell tickets.

## Choosing the language

The app is in French if your phone is in French, otherwise in English. To choose yourself, open Settings (the icon to the right of the search bar): "Langue · Language" is at the top. Station names stay in French, as do the disruption messages written by Île-de-France Mobilités.

## Getting started

1. Install CarboGO from [GitHub](https://github.com/ChatCarbo/CarboGO/releases/latest), or from Google Play if you are taking part in the test. On GitHub, take the `arm64-v8a` file; `armeabi-v7a` is for old 32-bit phones. Android may ask you to allow installation from your browser. Then open the app. The first time, "Preparing timetables…" may be shown for a few seconds.
2. If the app shows "Download timetables", tap that button (about 12 MB). Trips are then calculated without a connection.
3. Tap "Turn on location" to see nearby departures and start from your location. You can also do without it and type your starting point.
4. At your first "Go", accept notifications: they carry the guidance alerts.

| Phone | Minimum | Recommended |
| --- | --- | --- |
| Android | 10 | 14 or later |
| Memory | 3 GB | 6 GB or more |
| Free space | 300 MB, without the offline map | 1.5 GB, with the offline map |

The app also installs on Android 8 and 9, but it has not been tested there.

## Finding a trip

1. On the home screen, tap "Where are you going?".
2. Type a station, a stop or an address, then choose it from the list. The field turns green when the place is recognised.
3. Check the starting point. "My location" is offered if location is on, and is updated at each search.
4. Tap "Find trips".

You can also press and hold on the home screen map: that point becomes the destination. To start from or arrive at a specific station, tap "Start stations" or "Destination stations" below the fields.

### Choosing the time

- "Leave at" and "Arrive by" say whether the time is for departure or arrival.
- Tap "Today · Now" to change the time and day. The timetables cover about two weeks.
- "−15m" and "+15m" shift the search. The cross goes back to now.

### Choosing a tab

| Tab | What it offers |
| --- | --- |
| Fast | The shortest trips, among departures in the next 20 minutes |
| Comfort | Fewer changes or less walking; absent if the fastest trip is already the most comfortable |
| Green | On foot, by bike, by Vélib, or cycling and walking to public transport |

The "Greenest" leaf marks the public transport trip that emits the least CO₂.

### Avoiding a line, a station or a mode

Tap "Avoid…" on the search screen, then add what you do not want to take. This choice is kept for later searches. In the details of a trip, the "Avoid" button followed by the name of the line only applies to the current search; "Always avoid", in the results, keeps it.

## Reading a trip

Tap a trip to see its steps. For each line, you will find:

- the direction, the number of stops and the next departures;
- the list of stops and their times, which you can expand to follow the ride stop by stop;
- the real-time status: "on time", "delayed" or "cancelled";
- the estimated crowding, from one to four dots, based on usual station entries;
- sometimes advice on where to board the train before a change.

A badge says whether the trip seems to be covered by the Navigo pass or goes through a station outside it. It does not replace the official fares. "Share trip" sends the steps as text.

## Being guided with "Go"

Location is required. Open a trip, then tap "Go".

- **On public transport:** the app counts the remaining stops and alerts you with "Get off at the next stop". Underground, without GPS, it follows the timetable; keep listening to the announcements.
- **On foot:** a green banner gives the next direction and the distance. If you leave the route, the app recalculates it. If you move far away from the trip, it offers "Recalculate".
- **Screen off:** guidance continues, with a permanent notification.
- **On arrival:** guidance stops by itself and the CO₂ saved is added to your summary. To stop earlier, tap "On the way · stop following" or "Stop" in the notification.

If alerts do not arrive with the phone in your pocket, open Settings, then "Stop limiting CarboGO". With the GitHub version, accept the Android request. With the Google Play version, show all apps in the Android list and choose CarboGO.

## Saving favourites

- **A place:** in the search list, tap the star to the right of a station, then name it, for example "Home" or "Work". The first four places are shown on the home screen.
- **A trip to a station, from a station or your location:** open it and tap the star at the top of the screen. It appears in "Favourite trips".

## Following service status

The "Status" line on the home screen opens the current disruptions. It shows the affected lines in two rows, "Suspended" and "Disrupted". An orange "i" marks a disrupted line, a red "i" a suspended line. The app no longer offers the suspended line or section, says why above the trips and shows the official message, in French. Replacement buses announced without timetables are not offered. The app also avoids stations reported as not served for trips on the same day.

## Seeing the CO₂ you saved

Tap "See details" on the home screen to read your total per month or per year, compared with driving. Only trips followed with "Go" to the end are counted. These are estimates, based on ADEME factors.

To change the unit, turn on "Count in litres of cow fart" in Settings. This fun unit also adds achievements to unlock.

## Settings

Open the settings with the icon to the right of the search bar.

| Setting | What it is for |
| --- | --- |
| Langue · Language | Choose French, English or the phone's language |
| Lines, stations and modes to avoid | Change what the app leaves out of all trips |
| Real time | Enter your own PRIM key; optional, the app works without it |
| Guidance | Receive alerts with the phone in your pocket |
| Timetables | See their dates, check them, turn off mobile data |
| Offline map | Download the map (about 105 MB); turning it off deletes it from the phone |
| Backup | Export or import favourites, settings and summary |
| CO₂ | Choose the fun unit |

## Using CarboGO without a connection

Searching between stations and stops, scheduled times and guidance on public transport work without the Internet.

| Feature | Without a connection |
| --- | --- |
| Trips and scheduled times | Yes |
| Map | Yes, if the offline map is downloaded |
| Address search | No |
| Walking route along streets | Only if it was loaded before, otherwise a straight line |
| Real time, up-to-date traffic info, Vélib availability | No |

New timetables are published every week. The app downloads them (about 10 MB) on Wi-Fi or mobile data. To save your data plan, turn off “Also download on mobile data” in Settings → Timetables.

## Changing phones

1. On the old phone, open Settings > Backup and tap "Export".
2. Copy the file to the new phone.
3. Tap "Import" in the same place. The data already there is kept.

Do the same before replacing the GitHub version with the Google Play one: the first has to be uninstalled, which deletes its data.

## Privacy

Favourites, settings and summary stay on the phone, unless you export them, share a trip or transfer your data to a new phone.

Some features send data. To draw a walking route, its start and end points, which may be your precise location, are sent to IGN. The addresses you type are sent there too. The full list is in the [privacy policy](PRIVACY.md).

## Solving a problem

| What you see | What to do |
| --- | --- |
| "Location not found" | Go outdoors or near a window, then tap "Try again". By GPS only, allow one to three minutes. |
| "Location unknown" | Turn on location, or choose a starting station. |
| "Choose from the list" | Tap a place offered below the fields: text alone is not enough. |
| "No more trips at this time" | Tap "Show this trip" if a next departure is offered, or remove an item to avoid. |
| "Real time unavailable" | Check the connection. Scheduled times still apply. |
| "Timetables expired" | Connect to the Internet, then tap the message on the home screen. |
| "Timetables not available after…" | Choose an earlier date, or tap "Check now" in Settings. |
| No alert during guidance | Allow CarboGO notifications in Android, then tap "Stop limiting CarboGO" in Settings. |

## Contact

Open Settings > About > "Contact me / report a problem": this button leads to a public page on GitHub, where a free account is needed. Do not write anything personal there. With the Google Play version, you can also use the e-mail address shown on its page.

Give the version of the app, the phone model, the trip you searched for and the time.
