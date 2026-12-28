# Offline destination-country data

Aegiscope packages the IPv4 server-country range database from
[sapics/ip-location-db](https://github.com/sapics/ip-location-db).

The selected `server-country` dataset is distributed under the Open Data Commons
Public Domain Dedication and License (PDDL). It is downloaded and checksum-verified
on the CI build host, then bundled into the APK as a compressed local asset.
Aegiscope performs country matching locally; it does not transmit observed IP
addresses, DNS queries, traffic metadata, or device information to the database
publisher.

Country mapping is an estimate based on public routing and geofeed information.
It may not match the physical location of a server, CDN edge, proxy, or VPN exit,
and some addresses may have no country result. Private/reserved addresses and
IPv6 are intentionally reported as unavailable by this IPv4-only implementation.

Source and methodology: https://github.com/sapics/ip-location-db
