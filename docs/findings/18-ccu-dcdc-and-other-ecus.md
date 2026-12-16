# 18 — Live values for testing H12: DC/DC on the CCU, and the other ECUs

- **Date:** 2026-12-16
- **Hypothesis under test:** new **H13** (CCU `7E4` serves the DC/DC values), **H14**
  (`B045` is insulation resistance), **H15** (IMCU `B024` is the 12 V supply), and H7
- **Setup:** offline. Our own full scans of 2026-08-21 and 2026-08-24 (32 ECUs) were
  compared with SAIC's MG4 live-data list [L1] and two public PID sets [P1] [P2].

## What I did
1. Matched every public MG DID against what our car answered.
2. Put our CCU DIDs, in number order, next to [L1]'s CCU parameters, in list order.
   Accepted a match only where the value, the data size or the range also fits.
3. Checked the DC/DC values against physics: volts × amps must equal watts.

## Raw artifacts
### DC/DC, CCU `7E4`, five scans
```
scan                B020 B021 B022 B023 B025 B026
2026-08-21 Low       406  113   28  400   63   77
2026-08-21 Medium    406  113   30  427   68   78
2026-08-21 High      406  114   29  418   66   78
2026-08-24 Low       408  114   24  344   45   80     BMS B042 = 409.75 V
2026-08-24 High      408  113   27  397   52   80     BMS B042 = 409.25 V
```
| DID | Meaning | Formula | Range in [L1] | 08-24 Low | Confidence |
| --- | --- | --- | --- | --- | --- |
| `B020` | DC/DC high-side voltage | raw, V | 0–1023 V | 408 V | high |
| `B021` | **DC/DC output, 12 V side** | raw × 0.125 V | 0–31.875 V = 255 × 0.125 | 14.25 V | high |
| `B022` | **DC/DC output current** | raw, A | 0–255 A | 24 A | high |
| `B023` | **DC/DC output power** | raw, W | 0–4095 W | 344 W | high |
| `B025` | DC/DC load | raw × 0.25 % | 0–127.75 | 11.25 % | high, also [P1] [P2] |
| `B026` | DC/DC coolant temperature | raw − 40 °C | −40–213 °C | 40 °C | high, also [P1] [P2] |
| `B015` | pack voltage seen by the CCU | raw × 0.25 V | 0–1023.75 V | 410.0 V | high, follows `B042` |
| `B017` | DC/DC mode request | enum, 2 = work? | stand by / advance / work / discharge | 2 | medium |
| `B018` | DC/DC status | enum | stand by / work / discharge / invalid | 2 | medium |
| `B019` | DC/DC fault flags | 4 bytes | nine yes/no items | all 0 | medium |

Check: `B021` × `B022` against `B023` gives 395.5/400, 423.8/427, 413.3/418,
342.0/344 and 381.4/397 W. Four are within 1.1 %. The fifth is 4 % off, about what
whole-amp steps and reading the values one after another allow.

### AC charging, CCU `7E4` (not charging during the scans)
These matter for `P1FC1-03`. Order and idle values fit [L1], but **nothing has been
seen while charging**, so all are medium or low confidence.

| DID | Meaning | Formula from [L1]'s range | Idle raw |
| --- | --- | --- | --- |
| `B000` | charger output voltage | uint16. × 0.02 gives 408.8 V and fits our pack; [P1] uses ÷ 97. Open | 20439 |
| `B001` | charger output current | raw × 0.1 − 204.8 A, or × 0.2 − 409.6 in [P1]. Open | 2047 (about 0 A) |
| `B002` / `B003` | AC input voltage / current L1 | raw × 2 V / raw × 0.2 A | 0 / 4 |
| `B038` | control-pilot state | enum: 9 V, 0 V, 9 V PWM, 6 V, 6 V PWM, 12 V … | 1 |
| `B039` | **control-pilot duty** | 0–100 % | 0 |
| `B03A` | charging-gun state | enum, 0 = no connection | 0 |
| `B03C` | fast-charge port temperature | raw − 40 °C | 65 (25 °C) |
| `B03D`–`B041` | locks, S2, fast-charge relay, pile | enums, exact order uncertain | 0 |
| `B042` | wake-up source | enum, 3 = CAN wake-up | 3 |
| `B007`–`B00D` | socket, PFC, LLC and ambient temperatures | raw − 40 °C, exact order uncertain | 25–41 °C, last one 0 °C |

### 12 V seen elsewhere (2026-08-24)
| ECU | DID | Value | Confidence |
| --- | --- | --- | --- |
| IMCU `7E3` | `B024` | 140 × 0.1 = 14.0 V (13.9–14.0 in six scans) | medium (H15). [L1] lists "Battery Voltage", typical 13.8 V |
| IMCU `7E3` | `0112` | whole volts only | known |
| IMCU `7E3` | `B423`, `B439`, `B479` | 14.1, 14.02, 14.02 | low: could be coincidence |
| `716` / `71C` | `B017` / `B013` | 14.0 / 14.3 | low |
| ELM327 | `ATRV` | 0.1 V steps at the OBD plug | needs a check against a meter |

The CCU reads 14.1–14.25 V and the IMCU 13.9–14.0 V. A small drop along the wiring
would look like this. **A growing gap between them would point at a cable or a
terminal rather than at the DC/DC.**

### BMS `7E5`
- **`B045` is the insulation resistance (H14), not a sentinel.** Raw `3FFF` × 0.5 =
  8191.5 kΩ. [L1] lists "High Voltage System Insulation Resistance" between current
  and SOC, where `B045` sits, and gives 8191 kΩ as the typical value on the IMCU
  page. Notes 10 and 12 called it garbage. That was wrong: it is the top of the
  scale, a good sign. [P1] calls the same DID "internal resistance" in its 0.5 scale.
- **Module layout (H7): confirmed by the manufacturer's list.** Per module: minimum
  cell voltage, maximum cell voltage, temperature sensor 2, temperature sensor 1,
  circuit-board temperature. The range 1–5.095 V equals 8190 × 0.0005 + 1. So the
  two temperatures are **sensors, not min/max**, and byte 7 (`A6` = 43 °C) is the
  board. [P1] has the same DIDs and voltage formula but calls the temperatures
  min/max. Our car showed 33.5/33.0, first above second, which fits [L1].
- `B05C`: [L1] lists a "BMS Coolant Temperature", which supports H6. It still needs
  the warm-pack test.
- `B047` = 0: failure state "none".

### Which ECUs are there (from the car's own identification strings)
| Request | Response | Evidence | Reading | Confidence |
| --- | --- | --- | --- | --- |
| `7E3` `7E4` `7E5` | `7EB` `7EC` `7ED` | names itself | IMCU, CCU (charger + DC/DC), BMS | high |
| `704` | `784` | `BDUMFEV707`, three LIN versions | **body domain unit** (IBDU in the MIFA 9 fuse list: lamps, locks), not "battery disconnect unit" as in note 12 | high |
| `723` | `793` | `0290292FVC`, "Eyeq" chip | front camera | high |
| `718` | `788` | `…ADU`, TC397XP chip | driver-assistance controller. Likely the "IPD" of `U1269` and `U1782` | medium |
| `741` | `7B1` | MT2712 and RH850 chips | infotainment | high |
| `744` | `7B4` | `AUDSW`, `ANCSW` | audio amplifier with noise cancelling | high |
| `747` | `7B7` | `AVM…` | around-view cameras | high |
| `715` `724` | `785` `794` | hardware numbers `0265…` in Bosch's form | brake units (ESC, iBooster). Which is which is unknown; a search for the numbers found nothing | medium |
| `775` | `77D` | `EP2B2`, serial format like the IMCU's | electric-drive related? | low |
| `730` | `7A0` | `SCM` | seat or steering-column unit? | low |
| `732` `733` | `7A2` `7A3` | pair | left/right unit? | low |
| `75A`–`75D` | `7CA`–`7CD` | four identical | corner sensors or doors? | low |
| `709` `70F` `716` `717` `71C` `71E` `73A` `73D` `73E` `743` `758` `7F1` | see note 11 | — | unknown | — |

MG's address list does **not** carry over: `710` (gateway), `740` (body), `750`
(climate), `760` (instruments), `781` and `785` do not answer here, and `724` is not
tyre pressure. Nor do the Maxus T90 and eDeliver 3 addresses (`748`, `726`).

**Not scanned yet:** our sweep covered `B0 B3 B4 B7 B9 BA F1 00`. So the DC/DC
values MG keeps on the VCU (`B580`–`B587`: mode, input and output voltage and
current, temperature [P2]) are **untried, not absent**. The same goes for `B1xx`,
`BBxx`, `D0xx`, `D1xx` and `E0xx`.

## Interpretation
The three ECUs we already read hold everything needed to test H12. The other 29
help in one way: **each has its own undervoltage code.** If several of them also
stored `U1563-16`, the low-voltage event was real and hit the whole car. If only
the IMCU and BMS did, a local supply or ground is more likely.

## Verdict
- **H13: strongly supported** (value ranges, order, two public sets, and V × A = W in
  five scans). A live look at READY would settle it.
- **H14, H15: supported**, open until seen changing. **H7 (b):** layout confirmed by
  the manufacturer's list.
- Corrections to note 12: CCU, `704`, `B045`.

## Test plan for the car
Reading only. "Good" values marked [L1] or [M1] come from the manuals. The resting
voltage is general knowledge about lead-acid batteries, not from a SAIC source.

| # | Finding | Test | Points to a fault | Looks fine |
| --- | --- | --- | --- | --- |
| T1 | `P1D65` | READY, 5 min: watch `B021`, `B022`, `B023`, `B019` | below 12 V, drops to 0, or any flag set | 12–16 V, typically 14.1–14.25 V [L1] [M1] |
| T2 | B+ cable | `B021` minus `B024` and minus `ATRV`, with lights and fan off, then on | the gap grows clearly with load | small and steady |
| T3 | `P1E48`, `U1563` | record the **lowest** 12 V from opening the car to READY | below 9 V [M1] | stays well above 9 V |
| T4 | 12 V battery | multimeter, car locked for some hours | about 12.2 V or less | about 12.4–12.8 V |
| T5 | `P1FC1` | AC charging: `B038`, `B039`, `B03A`, `B002`, `B003` | duty below 8 % or above 97 % [M1], or it drops out | steady duty |
| T6 | HV insulation | `B045` at READY, also after rain or washing | falls far below 7000 kΩ | 7000–9000 kΩ [L1] |
| T7 | one event or many? | freeze frames `19 04` and `19 06` of `P1D65-01`, `U1563-16`, `P1DC0-00` | different mileage or time | same moment |
| T8 | whole car or local? | `19 02 AF` on all 32 ECUs, count `U1563-16` | see Interpretation | — |
| T10 | second opinion on the DC/DC | `22 B5 80` … `22 B5 87` on `7E3` | differs from the CCU values | agrees, or not supported |
| T9 | IMCU codes | after the 12 V side is repaired and the codes cleared by agreement with the service centre: drive, rescan | `P1DC0` or `P316D` returns | they stay away |

Limits: over Bluetooth a value is read at best a few times per second, so a short
dip can be missed. The app cannot measure with the car asleep, hence T4.

## Sources
Copies and sums as in note 17.

| Id | Document | Where | Version |
| --- | --- | --- | --- |
| L1 | MG4 EV UK Guided Fault Finding, Live Data v1.02. CCU: PDF p. 56–60 (printed 1027–1031). BMS: p. 46–55 (1017–1026). IMCU: p. 6–12 (977–983). Insulation resistance: p. 8 and 51 | `http://www.siteguru.co.uk/MG4/Manuals/MG4%20EV%20UK%20Guided%20Fault%20Finding%20Live%20Data%20v1.02.pdf` | SHA-256 `d989bbb1fa31…` |
| M1 | see note 17 (`P1D83`: default output 14.25 V, PDF p. 651) | | |
| P1 | OBDb signal sets: MG-MG4 `368bc6a475`, MG-ZS-EV `f6aed3f3c8`, MG-HS `5a1412f74c` | `https://github.com/OBDb/MG-MG4`, `/MG-ZS-EV`, `/MG-HS` (`signalsets/v3/default.json`) | commits of 2026-12-14 and 2026-12-16 |
| P2 | OVMS `vehicle_mgev`, `mg_obd_pids.h`, `mg_poll_vcu.cpp`, `mg_poll_dcdc.cpp`. Also looked at `vehicle_maxus_edeliver3`, `_euniq56`, `_euniq6`, `_t90` | `https://github.com/openvehicles/Open-Vehicle-Monitoring-System-3` | `230e2de995` |
| — | Our scans | `captures/regen_low_scan.txt`, `regen_med_scan.txt`, `regen_high_scan.txt`, `captures/regen_hunt/01…03` | 2026-08-21, 2026-08-24 |

Public sets exist for Maxus and eDeliver 3 in OBDb, but they are empty. No public
PID list for the MIFA 9 was found.
