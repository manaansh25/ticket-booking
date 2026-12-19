# Railway reference data

## Source: datameet/railways

| | |
|---|---|
| Repository | https://github.com/datameet/railways |
| Version | commit `e0c538a1e41ae5eace454d2818902e1065608e16` (8 August 2016), pinned by SHA-256 in `fetch-datameet.ps1` and the importer |
| Licence | CC0 1.0 (public domain dedication), stated in the repository README |
| Authors | Gathered by Sanjay Bhangar and Sajjad Anwar |
| Contents | 8,990 stations, 5,208 trains, 417,080 timetable rows |
| Imported (2026-12-09) | 8,958 stations, 4,441 trains with timetables (85%); a full import takes about 10 seconds |

Download with `powershell -ExecutionPolicy Bypass -File data\fetch-datameet.ps1`. Files go to `data/raw/datameet/`, which git ignores.
Then import as an administrator: `POST /api/v1/admin/imports/datameet` (dry run, returns a report) and
`POST /api/v1/admin/imports/{id}/apply`.

## What Berthline does with it, and what it does not claim

- **Not current.** The data is from 2016. Train numbers, names, stops and times have changed since. Berthline shows the source and date wherever timetables appear.
- **Untimed rows.** Intermediate rows with neither arrival nor departure time (22,437 rows, most with no day number) are points passed untimed. They are dropped; the train is kept.
- **Stops.** A timetable row whose arrival equals its departure is a point the train passes without stopping. These were checked against well-known trains (12951, 12002, 12301: the remaining rows are exactly their commercial halts). They are used only to estimate distances, then dropped.
- **Days.** The `day` field is read as the day the train reaches the stop. With that reading 7 trains have times that run backwards, against 74 with the alternative reading. Those trains are rejected.
- **Distances are estimates.** The dataset has each train's total distance but not per-stop distances. Per-stop values are derived from straight-line distances between station coordinates (travel time where coordinates are missing), scaled to the published total. Timetables carry `distances_estimated = true`.
- **Running days are assumed.** The dataset does not say which days trains run, so every imported train is assumed to run daily (`running_days_assumed = true`). Administrators can correct a train by publishing a new timetable version.
- **Rejected, not repaired.** Trains with "Slip" numbers, placeholder station codes (`XX-…`, `YY-…`), timed stops without a day, stations visited twice (circular routes) or missing times are left out. Each import stores a report listing the reasons.
- **Coach compositions, fares and seat inventory are not in this dataset.** They are simulated and configured separately.

## Rejected source: data.gov.in "Indian Railways Train Time Table"

Official, published under the Government Open Data License – India, and it reportedly includes per-stop distances.
It was not used because its pages refuse automated access (HTTP 403 on 2026-12-09), so neither the files nor their
licence terms could be verified or downloaded reproducibly. It can be reconsidered if a stable download is available.
