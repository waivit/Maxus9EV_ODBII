# 17 — What the 12 trouble codes mean, and what they point to

- **Date:** 2026-12-16
- **Hypothesis under test:** H9 (reading codes), and new **H12** (one low-12 V
  event explains most of them)
- **Setup:** desk research on the codes read at the car the same day with app
  0.5.0 (`19 02 AF`). Nothing in the car was changed or cleared.

## What I did
Searched for all 12 codes by exact code, by make (MAXUS, MG, Roewe, SAIC) and by
module. Then downloaded the manuals that turned up and searched their full text.
Every meaning below is from a manual page, not from a search-engine summary.

## Raw artifacts
Replies photographed at the car, 17:37 (the last `7EB` frame was cut off in the
photo and is completed from the decoded list on the screen):
```
7E5 19 02 AF -> 7ED100B5902FFD56316 7ED21201E480020AAAA
7E3 19 02 AF -> 7EB10275902FF162396 7EB2120D2698720D782 7EB228720D563166C1C
                7EB2373006C3191006C 7EB24316D006C319416 7EB25[6C1DC0006C....]
7E4 19 02 AF -> 7EC100B5902FF1D6501 7EC212E1FC10328AAAA
```

### Meanings
Source **[M1]** = MG4 "Guided Fault Finding: DTC Support" v1.02. "p." is the PDF
page, "(n)" the page number printed on it. Status bits: see `../android-app.md`.

| ECU | Code | Status | Meaning in [M1] | Set when | [M1] page |
| --- | --- | --- | --- | --- | --- |
| CCU | `P1D65-01` | `2E` | B+/B− connection error | DC/DC output below 3 V ±5 % | p. 644, 648 (890, 894) |
| CCU | `P1FC1-03` | `28` | AC charging stops: control-pilot PWM duty abnormal | duty below 8 % or above 97 % for 500 ms | p. 645, 661–662 (907–908) |
| BMS | `P1E48-00` | `20` | 12 V supply circuit failed low | 12 V supply below 9 V for more than 2 s | p. 559, 603 (849) |
| BMS | `U1563-16` | `20` | battery voltage low | supply below 9 V for 1 s (IMCU text) | p. 96 (342) |
| IMCU | `U1563-16` | `6C` | battery voltage low | supply below 9 V for 1 s | p. 45, 96 (342) |
| IMCU | `P3191-00` | `6C` | prefailure warning | power-supply chip self-test error | p. 91 (337) |
| IMCU | `P3194-16` | `6C` | ASW actively triggers a reset | the application software resets the unit | p. 91 (337) |
| IMCU | `P316D-00` | `6C` | power-limit error, limp home level 3 | control performance failure | p. 88 (334) |
| IMCU | `P1DC0-00` | `6C` | rotor angle not plausible | primary and secondary angle differ too much | p. 82 (328) |
| IMCU | `P1C73-00` | `6C` | blocked electric drive | torque above 148 Nm while below 40 rpm | p. 47 (293) |
| IMCU | `P1623-96` | `20` | TM (traction motor) fault | drive motor failure | p. 36, 58 (304) |
| IMCU | `U1269-87` | `20` | lost communication with IPD | no frame for 3 s; disables ASL and ACC | p. 61 (307) |
| IMCU | `U1782-87` | `20` | IPD key message missing | no valid data within 200 ms | p. 95 (341) |

The five CCU codes seen on 2026-11-27 with status `50` (`P1D83-1C`, `P1FEF-87`,
`U2001-42`, `U2002-42`, `U2005-41`) are in the same CCU table (p. 644–645). Status
`50` means "not tested", so they are not faults.

### Severity and what the manual says to do
- `P1D65`: lamp **OFF**, level **IIA** = "slowly drive the vehicle to the nearest
  service station for inspection in a safe situation" (p. 644, legend p. 646).
  The row was read from a table whose columns are offset in the text layer, so
  confirm it by eye on the page. The DC/DC is powered off while the fault is
  present. Check order: CCU-to-battery harness and connector, then the 12 V
  battery, then the CCU.
- `P1FC1`: lamp OFF, level IIB. Check order: harness, charging port, CCU.
- `P1E48`: level IIB. Check order: 12 V battery, then the BMS/EDM harness.
- `P1DC0`: power off, wait about 1 minute, power on. If the fault is gone, the
  manual calls the repair complete. If not, it replaces the PEB (inverter).
- History codes clear themselves after **40 failure-free power cycles**.

## Observations
- All 12 codes, **including the failure-type suffix**, exist in [M1] under the same
  ECU name (BMS, IMCU, CCU) that reported them here.
- Two ECUs recorded a supply below 9 V independently: BMS (two codes) and IMCU.
- The six IMCU codes with status `6C` all have the same status byte.
- `U1563-16` was in the CCU list on 2026-11-27 (`28`) and was gone on 2026-12-16.
- `P1D65-01` was present in all three scans (11-27, 12-16 16:47, 12-16 17:36).
- The 12 V reading was 13–14 V at READY, so the DC/DC was working at that moment.
- No code in the lists concerns a battery cell, and there is no isolation fault.

## Interpretation
**H12: a low 12 V supply is the best single explanation**, not a proven cause.
The undervoltage codes say so directly. `P3191` and `P3194` fit a controller that
lost its supply and reset. `P1DC0`, `P316D`, `P1C73` and the lost-communication
codes could be side effects of the same event. `P1D65` is the link to a possible
root cause: the CCU contains the DC/DC that charges the 12 V battery.

An MG5 owner reported `P1E48`, `P1DC0`, `P3191` and `U1563` stored **together**, and
the car came back after clearing the codes and a 12 V boost [F2]. That car also
had `P1B41` active, which a poster called an HV isolation fault. Ours does not.

What this does not settle:
- **[M1] is for the MG4, not the MIFA 9.** The match of 12 codes with suffixes and
  ECU names is strong, but SAIC could have changed a threshold.
- Codes belong to an ECU. In the Maxus EV T90 manual [M3] `U1269-87` is a lost ABS
  message seen by the steering unit, and `P1DC0` in another Maxus list [M4] is a
  BMS temperature sensor. Never look up a code without its ECU.
- The same status byte does not prove the same time. A freeze frame would.
- Weak 12 V battery, loose terminal or B+ cable, and a failing CCU all fit.
- An IMCU or motor fault is not excluded, above all if `P1DC0` or `P316D` returns
  once the 12 V side is known to be good.

## Verdict
- **Meanings: documented** for a sister model by the manufacturer. `U1563-16` is
  also confirmed by a Maxus manual ([M3]: "power supply voltage below 9V").
- **H12: testing.** See note 18 for the live values that can test it.
- **Correction:** `CCU` is the **Combined Charging Unit** (on-board charger and
  DC/DC), not a "central control unit" as note 12 and the app said until then. The MIFA 9
  handbook [M5] uses "CCU (combined charging unit assembly)" in its fuse list.

## Sources
Copies and SHA-256 sums: `captures/references/2026-12-16/` (gitignored: the
manuals are copyrighted and must not be pushed). All read on 2026-12-16.

| Id | Document | Where | SHA-256 (start) |
| --- | --- | --- | --- |
| M1 | MG4 EV UK Guided Fault Finding, DTC Support v1.02 (728 p.) | `http://www.siteguru.co.uk/MG4/Manuals/MG4%20EV%20UK%20Guided%20Fault%20Finding%20DTC%20Support%20v1.02.pdf` | `f08ee38da269` |
| M2 | EH32-X1 EU Service Diagnosis and Measurement Manual, 2022-07-15. Used to cross-check the IMCU rows | same folder, `EH32-X1%20EU%20Service%20Diagnosis%20and%20Measurement%20Manual_EN%2020220715.pdf` | `88c072397a3e` |
| M3 | Maxus EV T90 Error Codes DTC. `U1563-16` in the AVAS section, printed p. 292; `U1269-87` in EPS, p. 686 | linked from `https://www.automotive-manuals.net/maxus/` | `5ba053915d93` |
| M4 | Maxus Fault Codes AVAS DTC (other model) | same index page | `aeaf2e54cdc4` |
| M5 | MIFA 9 (EPX1) owner's handbook, fuse list F43 | same index page | `82387c599801` |
| M6 | VDS diagnostic tool user manual: shows a "Count" and a freeze-frame column for DTCs | siteguru folder, `VDS%20-%20Vehicle%20Diagnostic%20System%20User%20Manual.pdf` | `1f7aca4d585f` |
| F1 | MG4 owner, `P1D65` returning after clearing, no symptoms. A moderator attached the manual page | `https://www.mgevs.com/threads/p1d65-error.22509/` | `e967a7274b20` (image) |
| F2 | MG5 owner, the same group of codes | `https://www.mgevs.com/threads/mg5-charge-failed-then-%E2%80%9Csystem-fault-%E2%80%93-hv-battery-shut-off%E2%80%9D-%E2%80%94-persistent-after-12-v-reset.27482/` | — |
| F3 | MG5 owner, 12 V not charged at READY (11.7 V); the dealer said the CCU needs replacing. No repair reported | `https://www.mgevs.com/threads/dcdc-charge-fault.23461/` | — |

Looked at and **not** used as evidence: `dot.report` (blocks automated reading and
gives `U1563-16` a meaning that contradicts SAIC's manuals), generic code lists,
and repair-cost blogs. The speakev.com MIFA 9 thread could not be read. Searches
in Thai, Chinese and English found no official MIFA 9 code list and no recall or
bulletin on its 12 V system.

## Next
1. Service centre: show the list first, then test the 12 V battery, the B+ cable
   and its terminals, and the CCU output. Do not clear before that.
2. Run the tests in note 18.
