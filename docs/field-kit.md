# Field kit

For a car that is hard to reach: the phone collects raw answers in the car, the work is
done later at a desk. **Link → Field kit** (from 0.11.0), for every car.

It sends read requests only (`22`, and `01 00` once if the car is silent) to `7E0` to `7E7`,
through `SafetyGate.kt`. It never asks for the VIN (`F190`) or a serial number (`F18C`), and
VIN-like text in a reply is masked.

## The three runs
| | What it does | When |
| --- | --- | --- |
| **A Quick check** | adapter, protocol, names of the systems, every value of the profile and its uncertain addresses. From 0.12.0 also several values in one request (H18) | first, parked, READY |
| **B Explore** | asks every system for every DID, likely ranges first, and notes which exist. Can be stopped and goes on from there next time | parked, for example while charging |
| **C Drive log** | the live values, plus four uncertain or newly found addresses per round | start it before driving, stop it when parked |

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
One per run, in `Download/EVDash`, named `<car>-<run>-<date>-<time>.jsonl`. **Share** sends it.
One JSON object per line, so a file that was cut off is still readable. `t` is the time in ms.

| `type` | Fields |
| --- | --- |
| `start` | `kit` (check, explore, drive), `car`, `app`, `at`, `note` |
| `adapter` | `cmd`, `raw`: AT commands |
| `read` | `ecu`, `cmd`, `raw`: the reply as frames. `7EA 05 62 111A 0057` without spaces = `7E2` answers DID `111A` with `0057` |
| `value` | `name`, `ecu`, `did`, `value`: decoded with the profile, `null` if it failed |
| `several` | `ecu`, `dids`, `n`, `answered`: one request for several values (0.12.0). The reply is the `read` line before it |
| `result` | `verdict`, `ecus` with names, `good`, `missing`, `protocol` |
| `plan`, `block`, `pause` | progress of B. Refusals (`7F 22 31`) are left out and only counted per block |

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
