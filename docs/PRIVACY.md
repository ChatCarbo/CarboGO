# CarboGO privacy policy

[Version française](CONFIDENTIALITE.md)

Android app `io.github.chatcarbo.carbogo`, developed by ChatCarbo.
Last updated: 2 January 2027.

This page describes version 2. Version 1, limited to the Paris region (Île-de-France), sends less data: no weather,
no networks from other regions, no error reports.

CarboGO has no account, no ads, no statistics and no tracking. Trips are calculated on the phone.
Some features need the Internet: this page says what they send, and to whom.

## Your location

Android asks for your permission, and the app also works without it. Your location is used to:

- show departures near you and start trips from where you are, while the app is open;
- guide you during "Go", even with the screen off or the app in the background. A notification stays
  visible. Guidance stops when you arrive or when you tap "Stop".

The calculation is done on the phone. **Your precise location is sent in one case**: when a walking
route starts from where you are, or has to be recalculated on the way, it is sent to IGN (the French
mapping agency) as the starting point. Your location is never sent to the developers of CarboGO.

## What is sent, and to whom

| Feature | Recipient | Data sent |
|---|---|---|
| Walking routes | IGN Géoplateforme | start and end points of the walk, sometimes your location |
| Address search | IGN Géoplateforme | the text you type |
| Next departures | CarboGO relay, hosted by Cloudflare, which queries Île-de-France Mobilités | numbers of the stops in the trip |
| Real time for trains and for networks outside Île-de-France | SNCF, the transport network concerned or transport.data.gouv.fr | name of the network, whose whole public file is downloaded: not the line, the stop or the trip |
| Next departures and traffic info, if you entered your own PRIM key | Île-de-France Mobilités | stop numbers and your key |
| Traffic info | CarboGO relay, hosted by Cloudflare | no data about you |
| Online base map, outside the areas kept on the phone | OpenFreeMap | area of the map displayed |
| Likely rain, for a trip today or tomorrow | Open-Meteo | the areas where you walk or cycle, rounded to about 10 km: see below |
| Vélib, for a trip in and around Paris | Vélib Métropole | no data about you |
| Vélo'v, for a trip in and around Lyon | Métropole de Lyon | no data about you |
| Train timetables | GitHub | no data about you |
| Timetables of a region, including Île-de-France | GitHub | name of the region downloaded |
| "Report an error", if you tap "Open GitHub" | GitHub | the text shown in the window: see below |
| Offline map | GitHub | the pieces of map downloaded, squares of about 6 km or more: see below |
| New version of the app, if you got it from GitHub | GitHub, at most once a day | no data about you |
| New version of the app, if you got it from Google Play | the Play Store on your phone | the name of the app and its version |

The F-Droid version does not look for new versions of the app: F-Droid does it. The Google Play version
contains a Google component for this, which the others do not have.

The timetables of a region are downloaded automatically as soon as a trip, a favourite or your location
leads there, then every week. Through these timetables, GitHub therefore sees, with your IP address, which
region interests you, and nothing more precise: not the town, the trip or the location. The phone itself
recognises the region, using a list of stops it already has.

"Open SNCF Connect" opens the SNCF Connect website or app; for Trenitalia, FlixBus, Corsica Linea and Yeu
Continent, the button opens theirs. CarboGO sends them nothing about your trip.

**Report an error**: the window shows the exact text before anything is sent. It contains the line, the
network, and the versions of the app and of the timetables. The two stops, the date and the time of that line are
only included if you tick the box. Your location and the addresses you typed are never included. "Open GitHub"
passes this text to GitHub in the address of the page. It only becomes a **public** issue if you submit it
on GitHub, with your account. "Copy" sends nothing.

**Offline map**: the app presents it at first launch and downloads nothing before you choose.
GitHub sees which squares are downloaded, never your precise location. Over time, these squares
can indicate the area, to within a few kilometres, where you live, work or often go.
Keeping a whole region only shows the name of that region, through its squares and timetables.
You can turn it off in Settings → Offline map: the map is then displayed online, and
OpenFreeMap sees the area displayed.

**Weather**: Open-Meteo receives, with your IP address, coordinates rounded to about 10 km: never your
precise location, the address or the time of the trip. It states that it may keep these requests in its logs
for up to 90 days. You can turn this feature off in Settings → Weather: nothing is then sent.

As with any Internet access, each service also sees the IP address of the device. All connections are
encrypted (HTTPS). Nothing is sold or used for advertising.

The CarboGO relay keeps the IP address in working memory for as long as needed to limit abuse,
without recording it. The other services apply their own policies.

## What stays on the phone

Favourites, settings, departure reminders (the trip and its time, deleted once past), CO₂ counter, achievements, stations visited (with the date of the first visit) and the
last 200 walking routes stay on the phone. They are not copied to Android's online backup. They only leave it if
you export a backup, share a trip or transfer your data to a new phone.

## Deleting your data

The list of stations visited can be cleared in My CO₂ → Stations visited → "Clear the list".

Uninstall the app, or clear its data in the Android settings. You can also remove access to your
location at any time. CarboGO keeps no data about you online: there is nothing to delete there.

## Contact

Use the e-mail address shown on the CarboGO page on Google Play, or a
[public issue on GitHub](https://github.com/ChatCarbo/CarboGO/issues) (do not write anything personal there).

Any change to this policy is visible in
[the history of this page](https://github.com/ChatCarbo/CarboGO/commits/main/docs/PRIVACY.md).
