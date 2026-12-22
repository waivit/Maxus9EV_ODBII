# MAXUS 9 EV: reading an electric car that nobody had documented

[![Latest release](https://img.shields.io/github/v/release/waivit/Maxus9EV_ODBII?include_prereleases&filter=app-v*&label=app)](https://github.com/waivit/Maxus9EV_ODBII/releases)
[![Downloads](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fwaivit%2FMaxus9EV_ODBII%2Fstats%2Fbadge-downloads.json)](https://github.com/waivit/Maxus9EV_ODBII/releases)
[![Devices per day](https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fwaivit%2FMaxus9EV_ODBII%2Fstats%2Fbadge-active.json)](docs/android-app.md#updates-inside-the-app)
[![Licence: GPL v3](https://img.shields.io/badge/licence-GPLv3-blue)](LICENSE)

The MAXUS 9 (also sold as MIFA 9) has no public list of diagnostic data. This
project works it out from a real car with a cheap ELM327 adapter and an ESP32,
writes down the evidence, and turns the result into tools you can use: an Android
app for the car screen, two ESP32 devices and a set of Python scripts.

> **Unofficial.** Not affiliated with SAIC, MAXUS or MG. Tested on one car. You use
> it at your own risk. It does not replace a workshop.

## EVLiveCheck, the Android app
Runs on an Android box or phone and talks to a Bluetooth ELM327. Classic adapters have
been used in the car. A BLE adapter has read the car too, but coming back after
the car was off is new in 0.15.0 and not tested yet. Written in
Kotlin. The only outside libraries are Google's banner ads and consent form (from 0.19.0); nothing about the car is sent. See the [privacy policy](docs/privacy.md). Earlier names were EV Dash and MAXUS 9 Dash.

- **One app, several cars:** everything about a car is in one data file, its
  [profile](docs/car-profiles.md). The MAXUS 9 is the first. A trial profile for the GAC
  Aion V waits for its first test in a car. The app asks the car for its model and shows
  nothing if it is not the chosen one
- **Developer mode:** hidden, collects raw answers in a car that is hard to reach, to work them out at
  a desk ([how](docs/field-kit.md))

- **Live values:** power, charge, cell voltages with cell numbers, 12 battery
  modules, motor, regen level, odometer
- **Fault codes:** read on request, sorted into recent and history, with a meaning
  for each code checked so far
- **Energy flow:** a picture of what the pack feeds or what charges it
- **Trip energy:** kWh/100 km in bars of 1, 5 or 10 minutes, estimated from pack power, motor
  turns and the odometer
- **12 V page:** DC-DC converter, voltage at three places, lowest values, CSV
  recording
- **Clear codes:** one or all, behind the guards described below
- **Updates itself** from this repo's releases, after you press the button

**Install:** download the newest `maxus9-dash-*.apk` from
[Releases](https://github.com/waivit/Maxus9EV_ODBII/releases), pair the ELM327 in the
system settings, set the car to READY. Needs Android 8.0 or later. Manual:
[`docs/android-app.md`](docs/android-app.md).

**Status:** live values, the code scan, the battery modules, trip energy and the 12 V page
have been used in the car. Clearing codes has **not** been used in the car yet.
[`docs/findings/00-hypotheses.md`](docs/findings/00-hypotheses.md) tracks every open claim.

## What was found
| Finding | How | Note |
| --- | --- | --- |
| Where the regen level is stored (`7E3 B480`), and that it cannot be written | scanned about 1,800 values on 33 ECUs at each setting and kept the only one that stepped 0, 1, 2 | [13](docs/findings/13-regen-level-found.md), [14](docs/findings/14-regen-write-attempt.md), [15](docs/findings/15-regen-store-search.md) |
| The pack current sign is the reverse of what the first notes assumed | switched the air conditioning on and off and watched the direction | [04](docs/findings/04-pack-current-sign-reversed.md) |
| Two ECUs looked as if they could not report fault codes | raw replies showed lists of 54 and 265 codes overflowing the adapter. Asking only for real faults fixed it | [00, H9](docs/findings/00-hypotheses.md) |
| What 12 stored codes mean, and that they point to the 12 V supply | matched with the manufacturer's manual for a sister model | [17](docs/findings/17-dtc-meanings.md) |
| The DC-DC converter's voltage, current and power on the charging unit | size, order and range match the manufacturer's list, and volts × amps equals watts in five scans | [18](docs/findings/18-ccu-dcdc-and-other-ecus.md) |

## Safe by design
A diagnostic tool can do harm, so the limits are in code, not in instructions.

- **One gate.** Every command passes an allowlist. Anything not listed is refused,
  including malformed input. Writing, resets and security access are never allowed.
  (One earlier experiment on the ESP32-S3 did try to write the regen level. The car
  refused it, see [note 14](docs/findings/14-regen-write-attempt.md).)
- **Clearing codes** is the app's only write. It needs a one-time permit from a
  fresh, complete scan on the same connection. The car must identify itself as a
  MAXUS 9 and the motor must stand still. The old codes are saved first, and the
  button must be held for two seconds. It is sent once. A new scan decides whether
  it worked, not the car's "yes".
- **No VIN.** It is never requested, and VIN-like data is masked in every reply.
- **Honest screens.** Old values disappear instead of freezing. Unconfirmed values
  say so. A system that did not answer is never shown as healthy.

Details: [`docs/inspection-safety.md`](docs/inspection-safety.md) (ESP32) and
[`docs/android-app.md`](docs/android-app.md) (app).

## How the work is done
Like a lab notebook: **research, hypothesis, test, verdict**. Each round is a numbered
note in [`docs/findings/`](docs/findings/) with the raw bytes, what they might mean, and
what is still unproven. Wrong conclusions stay in place with a dated correction.

Unit tests run on bytes captured from the car. They guard against regressions. They do
not prove anything about the car, so nothing is called confirmed before a test in it.

## How it was built
I set the goals, made the safety decisions, did every test in the car and judged the
results. Code and notes were written together with Claude Code, an AI coding
assistant, and the commit history shows where.

## Values confirmed on the MAXUS 9
UDS service `22`, 11-bit CAN at 500 kbit/s.

| Value | ECU | DID | Formula |
| --- | --- | --- | --- |
| Pack voltage | `7E5` | `B042` | uint16 × 0.25 V |
| Pack current (+ = out) | `7E5` | `B043` | uint16 × 0.025 − 1000 A |
| Raw charge (the dash shows about 4 points more) | `7E5` | `B046` | uint16 ÷ 10 % |
| Highest / lowest cell | `7E5` | `B058` / `B059` | uint16 ÷ 1000 V, third byte = cell number |
| Highest / lowest temperature | `7E5` | `B056` / `B057` | byte ÷ 2 − 40 °C |
| Motor speed | `7E3` | `B402` | uint16 − 32767 rpm |
| Motor temperature | `7E3` | `B405` | byte − 40 °C |
| Regen level | `7E3` | `B480` | 0 low, 1 medium, 2 high |
| Odometer | `7E3` | `E101` | uint24 km |

`7E3` is the motor control unit (IMCU), `7E4` the charger with DC-DC (CCU) and `7E5` the
battery (BMS). They answer on the request ID + 8. Other ECUs use other offsets. The
full record is in [note 01](docs/findings/01-confirmed-pids.md).

## What is in the repo
| Folder | Content |
| --- | --- |
| [`android/`](android/) | The app. Kotlin, plain Android views, JUnit |
| [`firmware/`](firmware/) | ESP-IDF projects in C. `poc6_report` is a standalone inspection device: ELM327 to Wi-Fi dashboard and battery report. Its screen is in Thai, for a Thai used-car marketplace. `poc5_s3_can` scans ECUs over native CAN |
| [`src/`](src/) | Python: reader, scanner, battery dashboard, UDS parser |
| [`tools/`](tools/) | Compare scans, identify ECUs, collect app statistics |
| [`docs/`](docs/) | Findings, safety policy, roadmaps |

```bash
# Android app: JDK 17 and Android SDK platform 36 (flavors github and play)
cd android && ./gradlew testGithubDebugUnitTest assembleGithubDebug

# Python tools
pip install -r requirements.txt
cd src && python reader.py
```

## Privacy
The app has no account, no adverts and no analytics library. It goes online for two
things, both on GitHub: to look for a new version, and to download one tiny file once a
day so that devices in use can be counted. No ID, no VIN and no car data is sent. The
count can be switched off on the Settings page. As with any website, GitHub sees the
IP address.

## Work with me
I am open to working with companies and teams that build aftermarket ECU diagnostic tools:
joining a team, a joint project, or remote freelance work.

What this project shows:
- Finding and checking undocumented UDS identifiers on a real car
- Diagnostics over CAN, ISO-TP and ELM327: live data, reading trouble codes
- An Android app in Kotlin, and ESP32 firmware in C
- Safety by design: a read-only allowlist, and guards around the one write command

Contact: [LinkedIn](https://www.linkedin.com/in/waivit-panishussadon-85887516a/)

## Support
If this project helped you, you can [sponsor it on GitHub](https://github.com/sponsors/waivit).
It pays for adapters, boards and test time. A star or a report from your own car helps too.

## Credits
The trial profile of the Aion V starts from
[OBDb/GAC-Aion-V](https://github.com/OBDb/GAC-Aion-V) (CC BY-SA 4.0) and
[fixszigma/aion-v-dashboard](https://github.com/fixszigma/aion-v-dashboard). Which value
comes from where: [note 20](docs/findings/20-aion-v-sources.md).

- [Open Vehicle Monitoring System](https://github.com/openvehicles/Open-Vehicle-Monitoring-System-3):
  its MG module was the starting point for many identifiers
- [OBDb](https://github.com/OBDb): its MG data sets (CC BY-SA 4.0) were used to cross-check
  identifiers and formulas
- The MG EV owners' forum, where fault codes are discussed openly

## Licence
[GPL-3.0](LICENSE). You may use, change and share it. If you distribute a changed version,
publish its source under the same licence.
