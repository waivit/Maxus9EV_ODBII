# Car profiles

EV Dash keeps everything about one car in one data file:
`android/app/src/main/assets/cars/<id>.json`. The screens, the timing, the trip and the
safety rules are shared by all cars. `maxus9.json` is the only profile so far.

## What a profile can and cannot do
It can make the app **read**. It names DIDs for service `22`, nothing else.

- ECUs must be `7E0` to `7E7`. They answer on their number + 8, which is the only form the
  app understands. Other ECUs need other reply addresses and flow control.
- The VIN (`F190`) is refused, and every request still passes `SafetyGate.kt`.
- **It cannot allow clearing codes.** The list of cars is in `Clear.kt`, and the car must
  also name itself there. Other cars do not get the buttons.
- A file that breaks any rule is refused as a whole, with the reason.

## Fields
| Field | Meaning |
| --- | --- |
| `format` | 1 |
| `id` | small letters and digits. Never change it: the choice and the learned distance are stored under it |
| `name`, `also` | shown on the screen, and another name of the same car |
| `identify` | `ecu` and `did` with the name of the model as text, and what it must contain |
| `ecus` | asked for trouble codes, in this order. The part of `name` in brackets is used in the table |
| `values` | see below |
| `modules` | optional. One DID per battery module: two voltages of 2 bytes, then two temperatures of 1 byte |
| `dashSoc` | optional. `scale` × raw + `offset` gives the charge on the dash, compared `from` … `to`. Without it the raw value is shown |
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

`CURRENT` (+ = the pack supplies power), `PACK_V` and `SOC` are required. Everything else is
optional: a page or tile without values is left out.

## Adding a car
1. Write a note in [`findings/`](findings/) first: where each address and formula comes
   from, with the licence of the source. Other projects are evidence, their code is not
   copied.
2. Write the profile with `confirmed: false` everywhere.
3. Add a test that pins its table, as `CarProfileTest.kt` does for the MAXUS 9.
4. Read it in the car, compare with the dash, and only then set `confirmed: true`.

Not covered yet: signed values, values in the middle of a reply, ECUs outside `7E0` to `7E7`,
single cell voltages, distance from road speed, loading a profile without an app update.
