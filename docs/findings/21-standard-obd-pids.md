# 21 — Standard OBD (service 01) in the app

- **Date:** 2026-12-18
- **Hypothesis under test:** H19 (from 00-hypotheses.md)
- **Setup:** desk only. App 0.14.0, field kit run D, pretend cars in `ObdTest.kt`.
  No car has been asked yet.

## What the app does
Run D asks `7DF` (everyone) `01 00`, `01 20` … for the "supported PIDs" bitmaps, as long
as the last bit of a reply says the next group exists. Then it asks each ECU that
answered, on its own address (`7E0` for a reply from `7E8`), for its name (`09 0A`) and
for every PID it listed, once. CAN with 11-bit addresses only (protocol 6).

## Sources of the formulas
- **SAE J1979 / ISO 15031-5**, the OBD standard: service 01, its PIDs, units and
  formulas. A paid standard, copyright SAE and ISO. Not quoted here.
- **"OBD-II PIDs" on Wikipedia**, CC BY-SA 4.0: a public list of the same PIDs and
  formulas, used to check them.

The formulas are facts of the standard. The code in `core/Obd.kt` is written for this app,
nothing was copied. The tests use the standard's own kind of examples (`0C` = 1A F8 →
1726 rpm, `01 00` = BE 1F A8 13).

## Decoded in 0.14.0
`01` warning lamp and code count, `04` load, `05` coolant, `0C` engine or motor speed,
`0D` speed, `0F` intake air, `11` throttle, `1C` OBD standard (number only), `1F` time since
start, `21` distance with the lamp on, `2F` fuel level, `31` distance since codes were
cleared, `33` air pressure, `42` control module voltage, `46` outside air, `49` / `4A`
accelerator pedal, `4D` / `4E` times, `51` fuel type (petrol, diesel, electric, else the
number), `5B` hybrid or EV battery remaining, `5C` oil, `A6` odometer.

Any other PID a car lists is shown and stored as raw bytes, for example `9A` (hybrid/EV
system data), whose layout is left for later.

## Not covered
29-bit addresses and the older protocols (stage 3), several PIDs in one request, and
using a standard PID on the live pages of a profile.

## Verdict
- Nothing is confirmed: a pretend car only. H19 stays open.

## Next
Run D on the MAXUS 9 and on the Aion V, photograph the dash at the same time, and
compare speed, outside air and 12 V.
