# MAXUS 9 Dash: what is left to do

Updated 2026-12-16. Basis: findings notes 17 and 18.

## Built in 0.6.0, waiting for the car
Code meanings, `ATRV` with one decimal, stored records (`19 04`, `19 06`) and the
"12 V test" board with CSV recording. How they work: `android-app.md`. What to test:
T1–T3, T6 and T7 in note 18.

## Planned, not built
- **AC-charging page for T5:** `B038`, `B039`, `B03A`, `B002`, `B003` on `7E4`, raw values
  shown, because none has been seen while charging.
- Decode the stored records once real ones have been seen.

## Not agreed yet, to ask about
- **Scan all 32 ECUs for codes (T8).** Needs `ATCRA` and the flow-control commands
  `ATFCSH`, `ATFCSD`, `ATFCSM`, because most of these ECUs do not reply at
  request + 8. They only configure the adapter, but they are not on the allowlist,
  and it is unknown whether this ELM327 clone supports them. The scan would take
  longer, and some ECUs (body, alarm) have never been queried through the app.
- Trying `22 B5 80`–`B5 87` on `7E3` (T10): a read of untested DIDs.

## Standing rule
Do not clear codes before the service centre has seen the list.
