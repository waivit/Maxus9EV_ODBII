# 20 — GAC Aion V (from 2024): what public sources say (research note, not tested)

- **Date:** 2026-12-18
- **Hypothesis under test:** H17 (from 00-hypotheses.md)
- **Setup:** desk only. No Aion V was at hand. The car belongs to a friend of the author.

## Why
EV Dash keeps each car in a profile (`docs/car-profiles.md`). The Aion V is the second
car. Two public projects already read it, so the first profile can start from addresses
instead of a blind search.

## Sources
| | Project | What it offers | Licence |
| --- | --- | --- | --- |
| S1 | [OBDb/GAC-Aion-V](https://github.com/OBDb/GAC-Aion-V) | 45 requests with formulas and replies recorded in cars, "two Aion V vehicles from different countries" | CC BY-SA 4.0. Asks to be contacted before a product ships with the data |
| S2 | [fixszigma/aion-v-dashboard](https://github.com/fixszigma/aion-v-dashboard) | a table of ECUs and DIDs for the Aion V 602, marked KNOWN or GUESS. It names aionv.app as its source | none found |

Only facts are used: addresses, formulas, example replies. No code was copied. S1 and S2
may share data, so agreement between them is weaker than two independent measurements.

## The same on both cars
11-bit CAN at 500 kbit/s, service `22`, replies on the request ID + 8. The addresses are
different: on the Aion V the BMS is `7E2`, not `7E5`.

## Values in the profile (all unconfirmed)
| Value | ECU / DID | Formula | Evidence |
| --- | --- | --- | --- |
| Pack voltage | `7E2` `1401` | u16 ÷ 10 V | S1 = S2 |
| Charge on the dash | `7E2` `111A` | u16 % | S1 = S2 |
| Highest / lowest cell | `7E2` `2020` / `2022` | u16 − 5000 mV | S1 = S2 |
| Highest / lowest battery temperature | `7E2` `2024` / `2026` | u8 − 40 °C | S1 = S2 |
| 12 V at the BMS | `7E2` `1000` | u8 ÷ 10 V | S1 = S2 |
| Motor temperature | `7E3` `144D` | u16 − 40 °C | S1 = S2 |
| Speed of one wheel | `7E3` `1477` | u16 ÷ 200 km/h | S1 = S2, position of the wheel open |
| Motor speed | `7E4` `1110` | u16 − 32767 rpm | S2 only, "known" |
| **Pack current** | `7E2` `1404` | (u16 − 8000) ÷ 10 A, + = out | S2 only, a **guess**. S1 calls it a candidate |
| Torque | `7E4` `1408` | u16 − 1100, unit unknown | S2 only, a guess |

Power, energy and kWh/100 km depend on the current, so they are as uncertain as that guess.

## Where the sources disagree
- **State of health.** S1 reads `7E2 111E` (example 93). S2 calls `111E` a charge limit
  (example 100) and takes the health from `1002`, u16 ÷ 100 (example 100.00). The profile
  shows no health. The field kit records both. Test: change the charge limit in the car
  and see whether `111E` follows.
- **Cell numbers** (`1101`, `1103`): S2 counts from 1 to 112. S1 has recorded a 0 and a 111,
  which fits counting from 0.
- **Odometer:** S1 names `7E2 1400` as a candidate. Until it is known, the trip uses the
  wheel speed.

## Verdict
- H17 → open. The unit tests decode the published example replies. That catches a typing
  error in a formula. It says nothing about the friend's car.

## Next
Field kit, A to C (`docs/field-kit.md`), in this order of value:
1. The name of `7E2` (`F197`). The profile expects `UAES_BMS` in it.
2. Charge against the dash, at two different levels.
3. The sign and size of the current: A/C on and off while parked, then while charging.
4. Speed against a GPS speed, and the trip distance against the odometer.
