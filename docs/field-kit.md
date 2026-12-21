# Developer mode (field kit)

For a car that is hard to reach: the phone collects raw answers in the car, the work is
done later at a desk. For every car, from 0.11.0.

**How to open it (from 0.15.0).** Tap the version line in **Settings** 5 times within 3 seconds,
then **Open the tools**. The app remembers it until **Turn off**. It also shows the latest
commands and the choice "Other car". It was called Field kit and was open to everyone before.
Hiding it only keeps the screen simple. What may be sent is decided by `SafetyGate.kt`, the
same with and without it.

It sends read requests only (`22`, and `01 00` once if the car is silent) to `7E0` to `7E7`,
through `SafetyGate.kt`. It never asks for the VIN (`F190`) or a serial number (`F18C`), and
VIN-like text in a reply is masked.

## The three runs
| | What it does | When |
| --- | --- | --- |
| **A Quick check** | adapter, protocol, names of the systems, every value of the profile and its uncertain addresses. From 0.12.0 also several values in one request (H18) | first, parked, READY |
| **B Explore** | asks every system for every DID, likely ranges first, and notes which exist. Can be stopped and goes on from there next time | parked, for example while charging |
| **C Drive log** | the live values, plus four uncertain or newly found addresses per round | start it before driving, stop it when parked |
| **D Standard OBD** | which systems answer standard OBD (service `01`), their names, and every value each one lists, once (from 0.14.0) | car switched on, any car |

**Other car (from 0.13.0).** For a model without a profile, choose **Other car** in Settings. Its
pages are the usual ones, with "No data". A runs as usual and ends with "3 of 5": the car answers, the app has no
profile for it. B and C work as for any car, but B cannot see the speed, so it stops every 5
minutes and asks for the tick again. **Forget the found list** empties the list of Other car,
because the next car may be another one.

## Found values and Watch (from 0.13.0)
**Found values** lists what B found, by ECU: the DID, its length and its first 8 bytes (VIN-like
text masked). Tap up to 4 and press **Watch**: the app asks for them once a second, about 240
requests a minute, and shows for each the raw bytes, then the number unsigned, signed and ÷10,
the lowest and highest seen and how often it changed. A value that just changed turns amber.
**Add to the file** writes a note, for example what the dash shows, between the readings.

Only DIDs from the list can be watched, so there is no field to type one, and never `F0xx` to
`FFxx`. The live pages stop reading meanwhile. Leaving the page stops the watch and closes its
file. The ways of reading a number are guesses side by side: which one is right, if any, is
found by comparing with the dash.

## Standard OBD (from 0.14.0)
D asks everyone (`7DF`) which standard PIDs exist (`01 00`, `01 20` …), then each system that
answered on its own address for its name (`09 0A`, never `09 02`, the VIN) and each PID once.
Under a minute, a few dozen requests. **Standard values** shows them by system: the PID, its
name, the value with its unit and the raw bytes. A PID the app cannot read yet shows its bytes
only. The formulas come from the standard, see [note 21](findings/21-standard-obd-pids.md);
none is compared with a dash yet (H19).

**Keep reading** asks up to 8 of the known values again every 2 seconds, about 240 requests a
minute, into an `obdwatch` file. The live pages stop reading meanwhile; leaving the page
stops it. Only CAN with 11-bit addresses: a car on another protocol answers nothing here.

Type a note before each run: what the dash shows and what is switched on. Without it the
numbers cannot be compared later.

B needs the tick "parked, gear P" and stops by itself when the car moves. If the app cannot
read the speed, it stops after 5 minutes and asks for the tick again. `F000` to `FFFF` is
never explored.

## What A concludes
| Result | Meaning | Next |
| --- | --- | --- |
| 1 of 5 | the adapter does not answer | check the plug, Link, Bluetooth or BLE |
| 2 of 5 | the adapter answers, the car does not | READY, again. If another protocol was found, the app has to learn it |
| 3 of 5 | the car answers, but is not the chosen model | send the file, run B, make a profile |
| 4 of 5 | the right car, some values missing | send the file, run B |
| 5 of 5 | every value was read | compare with the dash, then run C |

"Read" means the number is possible, not that it is right. Only a comparison in the car
confirms a value.

**Several values per request (from 0.12.0, H18).** At the end, A asks every system for 2
and then 3 of its values in one request, for example `22 B0 43 B0 42`, and shows
`Several values per request: 7E5 yes (2), no (3)`. "Yes" means every value came back, in
order, as long as when it was asked alone. If a car says yes, a later version can read the
dashboard with fewer requests. 3 is the most: with `22` that makes 7 bytes, all one CAN
frame holds, and an ELM327 cannot send a longer request.

## Files
One per run, in `Download/EVDash`, named `<car>-<run>-<date>-<time>.jsonl`. `<run>` is
`check`, `explore`, `drive`, `watch`, `obd` or `obdwatch`. **Share** sends it.
One JSON object per line, so a file that was cut off is still readable. `t` is the time in ms.

| `type` | Fields |
| --- | --- |
| `start` | `kit` (check, explore, drive, watch, obd, obdwatch), `car`, `app`, `at`, `note` |
| `adapter` | `cmd`, `raw`: AT commands |
| `read` | `ecu`, `cmd`, `raw`: the reply as frames. `7EA 05 62 111A 0057` without spaces = `7E2` answers DID `111A` with `0057` |
| `value` | `name`, `ecu`, `did`, `value`: decoded with the profile, `null` if it failed |
| `several` | `ecu`, `dids`, `n`, `answered`: one request for several values (0.12.0). The reply is the `read` line before it |
| `result` | `verdict`, `ecus` with names, `good`, `missing`, `protocol` |
| `plan`, `block`, `pause` | progress of B. Refusals (`7F 22 31`) are left out and only counted per block. From 0.13.0 `block` has `dids`: `"DID:bytes:hex"` for each DID found, with the first 8 bytes |
| `note` | `text`: a note added during Watch (0.13.0) |
| `obd` | `ecu` (reply address), `pid`, `name`, `value` (`null` if the app cannot read it), `raw`: one standard value of run D (0.14.0) |
| `obdresult` | `ecus`: by reply address its `name`, the `supported` PIDs and how many `answered` (0.14.0) |

**Never commit these files.** The repo is public, and raw replies can hold things nobody
has recognised yet. `captures/` is ignored by Git. Publish only single frames that you have
read through.

## From file to finding
1. Put the file in `captures/`. Read `start` and `result` first.
2. For a value: list its raw replies against the notes, decode them, and compare.
3. For an unknown DID: look for the ones that change with the car. Steady ones are
   settings or names. Compare two files that differ in one thing, such as the A/C.
4. Write a note from `findings/TEMPLATE.md` with the decisive frames.
5. Change the profile. Set `confirmed: true` only after a test in that car.
