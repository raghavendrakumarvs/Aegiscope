# Aegiscope IP intelligence datasets
- Destination country: server-country IPv4 numeric ranges, PDDL.
- City/region: DB-IP Lite city IPv4 numeric ranges, CC BY 4.0; attribution is shown in the app.
- ASN/operator: origin-asn IPv4 numeric ranges, PDDL.

Aegiscope requests only public checksums and database files. It never uploads
observed destination IPs, DNS queries, traffic metadata, or device information.
Automatic refresh runs daily on unmetered networks; user-triggered refresh may
use any connected network. Each download is SHA-256 verified and validated
before its dataset is transactionally replaced. Failed updates retain the
last working database.

City mapping is approximate and may be absent or inaccurate for VPNs, proxies,
CDNs, mobile carrier gateways, and networks with incomplete geofeed data.
This release's lookup is IPv4-only.
