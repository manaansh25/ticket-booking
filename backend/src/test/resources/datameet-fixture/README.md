# Test fixture

Real rows copied from [datameet/railways](https://github.com/datameet/railways) (commit e0c538a1, CC0 1.0).
Nothing here is invented. The trains were chosen to cover each case the importer handles:

| Train | Case |
|---|---|
| 12951 | Clean: Mumbai Central to New Delhi Rajdhani, 202 rows of which 6 are real halts |
| 52566 | Untimed passing points without a day number, which are dropped (the train is kept) |
| 11061 | A timed stop with no day number: rejected |
| 52547 | Visits a station twice: rejected |
| 40051 | Included for its timing data |
| 14096-Slip | A "Slip" coach number: rejected |

Two placeholder station codes (`XX-…`) are included to check they are rejected.
