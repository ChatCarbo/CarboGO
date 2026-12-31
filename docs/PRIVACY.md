# CarboGO privacy policy

[Version française](CONFIDENTIALITE.md)

Android app `io.github.chatcarbo.carbogo`, developed by ChatCarbo.
Last updated: 31 December 2026.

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
| Next departures and traffic info, if you entered your own PRIM key | Île-de-France Mobilités | stop numbers and your key |
| Traffic info | CarboGO relay, hosted by Cloudflare | no data about you |
| Online base map | OpenFreeMap | area of the map displayed |
| Vélib | Vélib Métropole | no data about you |
| Timetables and offline map | GitHub | no data about you |

As with any Internet access, each service also sees the IP address of the device. All connections are
encrypted (HTTPS). Nothing is sold or used for advertising.

The CarboGO relay keeps the IP address in working memory for as long as needed to limit abuse,
without recording it. The other services apply their own policies.

## What stays on the phone

Favourites, settings, CO₂ counter, achievements and the last 200 walking routes stay on the phone. They
are not copied to Android's online backup. They only leave it if you export a backup, share a trip or
transfer your data to a new phone.

## Deleting your data

Uninstall the app, or clear its data in the Android settings. You can also remove access to your
location at any time. CarboGO keeps no data about you online: there is nothing to delete there.

## Contact

Use the e-mail address shown on the CarboGO page on Google Play, or a
[public issue on GitHub](https://github.com/ChatCarbo/CarboGO/issues) (do not write anything personal there).

Any change to this policy is visible in
[the history of this page](https://github.com/ChatCarbo/CarboGO/commits/main/docs/PRIVACY.md).
