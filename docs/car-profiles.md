# Car profiles

EV Dash keeps everything about one car in one data file:
`android/app/src/main/assets/cars/<id>.json`. The screens, the timing, the trip and the
safety rules are shared by all cars. There are three: `maxus9.json`; `aionv.json`, which is
a trial; and `other.json`, "Other car", for a car without a profile (from 0.13.0).

## What a profile can and cannot do
It can make the app **read**. It names DIDs for service `22`, nothing else.

- ECUs must be `7E0` to `7E7`. They answer on their number + 8, which is the only form the
  app understands. Other ECUs need other reply addresses and flow control.
- The VIN (`F190`) and the serial number (`F18C`) are refused, and every request still passes `SafetyGate.kt`.
- **It cannot allow clearing codes.** The list of cars is in `Clear.kt`, and the car must
  also name itself there. Other cars do not get the buttons.
- A file that breaks any rule is refused as a whole, with the reason.

## Fields
| Field | Meaning |
| --- | --- |
| `format` | 1 |
| `id` | small letters and digits. Never change it: the choice and the learned distance are stored under it |
| `trial` | optional. True as long as nothing was checked in that car. Every page says so |
| `credit` | optional. Where the data comes from. Not shown, but required by some licences |
| `name`, `also` | shown on the screen, and another name of the same car |
| `identify` | `ecu` and `did` with the name of the model as text, and what it must contain |
| `ecus` | asked for trouble codes, in this order. The part of `name` in brackets is used in the table |
| `values` | see below |
| `modules` | optional. One DID per battery module: two voltages of 2 bytes, then two temperatures of 1 byte |
| `dashSoc` | optional. `scale` × raw + `offset` gives the charge on the dash, compared `from` … `to`. Without it the raw value is shown |
| `extras` | optional. `ecu`, `did` and `about`: uncertain addresses that the [field kit](field-kit.md) records. Not shown |
| `codes` | optional. Meanings by ECU **and** code, and one sentence on where they come from |

Each entry in `values` has one of the names in `Pid` (`core/Live.kt`):

| Field | Meaning |
| --- | --- |
| `ecu`, `did`, `bytes` | where it is, and how many bytes from the start of the data (1 to 4, unsigned, high byte first) |
| `scale`, `offset` | raw × `scale` + `offset` |
| `min`, `max` | what is physically possible. Anything else is not shown |
| `cellNumber` | true if the next byte is the cell number |
| `labels` | names for 0, 1, 2 … Needed for `REGEN` |
| `confirmed` | true only after a test in that car |
| `source` | the note with the evidence |

With `SPEED` (km/h) the trip gets its distance from it. Without, from `MOTOR_RPM` and
`ODOMETER`.

`CURRENT` (+ = the pack supplies power), `PACK_V` and `SOC` are required. Everything else is
optional: a tile without a value says "No data" (from 0.15.0; it was left out before).

## Other car (from 0.13.0)
A profile with `"generic": true` describes no car. It has only `format`, `id`, `name`,
`also` and `ecus` (`7E0` to `7E7`). Anything else (`values`, `identify`, `modules`,
`dashSoc`, `codes`, `extras`) makes the file refused, so it can never be mistaken for a
known car. With it the live pages say "No data", and the app does not ask for the model: Scan reads
codes from every ECU in the list, and the [field kit](field-kit.md) finds and watches
values. Choose it in **Settings → Car**, in [Developer mode](field-kit.md).

## Adding a car
1. Write a note in [`findings/`](findings/) first: where each address and formula comes
   from, with the licence of the source. Other projects are evidence, their code is not
   copied.
2. Write the profile with `confirmed: false` everywhere.
3. Add a test that pins its table, as `CarProfileTest.kt` does for the MAXUS 9.
4. Read it in the car, compare with the dash, and only then set `confirmed: true`.

Not covered yet: signed values, values in the middle of a reply, ECUs outside `7E0` to `7E7`,
single cell voltages, loading a profile without an app update.
