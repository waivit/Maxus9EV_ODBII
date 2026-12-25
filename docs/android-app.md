# EVLiveCheck on the car screen

Runs on the Carlinkit Android box and talks to the ELM327 directly over
Bluetooth SPP. No ESP32 and no phone are needed. Source: [`../android/`](../android/).

It is a separate product from the ESP32 inspection device. The app is for the
owner's own car. The ESP32 inspects customers' cars and stays read-only
([`inspection-safety.md`](inspection-safety.md)).

| Stage | Work | Status |
| --- | --- | --- |
| 0 | Pair the box with the ELM327 | done at the car (user, PIN 1234) |
| 1 | Live values | at the car 2026-12-16: all 3 boards read (0.5.0). Link stability open (H10) |
| 2 | Diag: read DTCs on request | at the car 2026-12-16 (0.5.0 and 0.6.0): all 3 ECUs read completely (H9) |
| – | Diag as a table (0.6.1) | seen on the box 2026-12-16 |
| – | Compact Diag, large power and SOC on Main (0.6.2) | desk: unit tests pass, APK builds. Never seen on the box yet |
| – | App update from inside the app (0.4.0) | desk: rules unit tested, APK builds. Installing never tried on a device |
| – | 12 V test board, code meanings, stored records (0.6.0) | desk: unit tests pass, APK builds. Car pending (H12–H15) |
| – | Consumption per 5 minutes (0.7.0) | driven 2026-12-17: close to the car's own figure, judged by eye |
| – | New look (0.8.0), fewer requests and steady module bars (0.8.2) | 0.8.0: Overview seen on the box 2026-12-17. 0.8.2: desk only |
| – | Car profiles, renamed EV Dash (0.9.0) | released with 0.10.0 |
| – | BLE adapters (0.10.0) | at the car 2026-12-17: updated inside the app, the old Classic adapter still connects. BLE used in the car with 0.12.0: it reads, but did not come back after the car was off (H16) |
| – | Field kit, trial profile for the Aion V (0.11.0) | desk: pretend cars only (H17) |
| – | Pages by use, 12 V details behind a button, fewer requests, new icon and dashboard look (0.12.0) | desk: pretend car only. Several values per request: test in Quick check (H18) |
| – | Other car, found values on the screen, Watch (0.13.0) | desk: pretend cars only |
| – | Standard OBD: field kit run D, Keep reading (0.14.0) | desk: pretend cars only (H19) |
| – | BLE comes back by itself, Settings, Developer mode, same pages for every car, energy flow, bars of 1, 5 or 10 minutes (0.15.0) | desk: pretend cars only. Coming back over BLE: car pending (H20) |
| – | New Drive page: moving energy flow, pack current, the same four readings for every car (0.16.0) | desk: pretend cars only. How smooth it is on the box: not seen yet |
| – | Drive in two looks: Energy Flow or Gauges, switch in the header in landscape (0.17.0) | desk: pretend cars only. On the box: not seen yet |
| – | New name EVLiveCheck and icon; Android 16 (API 36); separate GitHub and Play builds (0.18.0) | desk: pretend cars only. Back button and screen edges on Android 15/16: phone pending |
| – | Banner ads: large when parked, small while driving, none on Drive while driving (0.19.0) | desk: rule unit-tested, Google test ads only. Phone and car pending |
| – | Paid "Remove ads" in Settings, Google Play Billing (0.20.0) | desk: decision unit-tested. A purchase needs a Play test track: pending |
| – | Landscape: the banner moves into the top bar, pages keep their full height (0.21.0) | Galaxy A37 (Android 17), test ads: top bar banner on Overview and Drive, mode switch and Stop work. Not seen on the box yet |
| – | First start: a setup finds and pairs the adapter inside the app and asks the car its model; problems take you to their fix (0.22.0) | desk: unit tests, traces unchanged. Phone and car pending |
| – | Demo with made-up values for people without a car or adapter; a dialog when a new version is ready, also in the Play build (0.23.0) | desk: unit tests (DemoTest). Phone pending; the Play update only after 0.23.0 is on the test track |
| – | Settings: one Adapter section with one button, version and Play state, no daily-count checkbox; dual adapters BLE first with Classic fallback; one-word status with Connect (0.24.0) | desk: unit tests. Phone: Settings pending; the fallback needs a real dual adapter |
| – | Recording goes on with the screen off (foreground service, notification with Stop); energy history per trip on the phone, History on the Energy cons. page, CSV export, the demo kept apart from it; the status as a dial icon with seven states (0.25.0) | desk: unit tests (EnergyLogTest, HistoryReview, SetupTest for the dial), traces unchanged. Phone (Galaxy A37, test build): demo, empty History, Settings, dial for error and demo. Background in the car pending |
| – | Android Auto, first simple version: one car screen with status, charge, power and this trip, Start and Stop; the charge is read every 30 s while it is shown (0.26.0) | desk: unit tests (CarRowsTest, the 30 s charge read), traces unchanged. Desktop Head Unit with the Galaxy A37: stopped, Start without an adapter, demo. Reading with an adapter and the car pending (needs a Play internal-testing install) |
| – | Updates also from meritrise/EVLiveCheck, the repository's next home (0.20.2) | desk: unit tests only. The move itself has not happened yet |
| – | Ad fixes found on a phone (0.20.1): large banner at most 120 dp and only on screens 600 dp high or more, no ads under 400 dp, "not offered yet" text | 0.20.0 tried on a Galaxy A37, Android 17, test ads: Back, screen edges and the ad rule worked |
| 3 | Diag: clear DTCs, one or all, with guards | desk: unit tests pass, APK builds. Car pending (H11) |

Versions 0.1.0 and 0.2.0 send **read requests only**. From 0.3.0 the app can also
clear trouble codes, its only write. `SafetyGate.kt`, a port of `safety.c`, still
refuses `04` and `14`. It allows two reads that `safety.c` does not: `19 04` and
`19 06` for one given code. A VIN in any raw reply is masked, also when the frames
cut it into pieces. From 0.13.0 it also refuses `22 F18C`, the serial number, alone or
among other DIDs, as it refuses `22 F190`. See the exception below.

## Use
**First start (from 0.22.0).** A new user gets a setup dialog with one step at a time:
plug in, allow Bluetooth, turn it on, choose the adapter, connect, find the car.
- One search finds both kinds, Classic and BLE, so nobody has to know which ELM327 version
  they have. Likely adapters come first by name. A device seen both ways is used as BLE
  first (from 0.24.0; Classic before). If BLE does not answer like an ELM327, the setup
  pairs and tries the same adapter's Classic side by itself.
- An unpaired Classic adapter is paired inside the app. The app offers the PIN 1234, then
  0000. If Android shows its own PIN box, the step says which PIN to type.
- The car is found by itself: each profile's own identify read (MAXUS 9: 7E3 F194,
  Aion V: 7E2 F197), service 22 only, nothing new for `SafetyGate.kt`. If no profile knows
  the car, it is chosen from the list. This runs only in the setup and with **Find my car**
  on Settings, never on every connection.
- Someone with a saved adapter, or the one paired device that looks like one, never sees
  the setup by itself. **Settings → Choose the adapter** opens its list any time (from
  0.24.0 the only adapter control on Settings; 0.22.0 and 0.23.0 also had the old lists).
- **Status and Connect (from 0.24.0; a dial icon from 0.25.0).** The top bar shows one icon,
  a dial, with no words (owner's choice). The shape differs per state, so it reads without
  colour:

  | State | Colour | Dial |
  |---|---|---|
  | Live: values are coming | mint | pulse in a ring, beats like a heart |
  | Uncertain: the car did not say its model, or no profile yet | amber | exclamation in an open ring |
  | Connecting to the ELM327 | amber | segmented ring, turns |
  | Stopped by the user | grey | pause in a ring |
  | Car silent: the adapter answers, the car does not | amber | crescent in a ring |
  | Error: cannot connect (also while waiting to try again), Bluetooth off or not allowed, no adapter, not an ELM327, another car | red | cross in an octagon |
  | Demo | blue | play in a ring |

  Only Live and Connecting move, and only while the icon is on screen; with animations off
  on the phone they stand still. The full text shows on a tap, in the tooltip, for screen
  readers and on Settings under the adapter name. Beside it: **Stop** while live, uncertain
  or connecting (and while recording), **Stop demo** in the demo, **Connect** otherwise.
  Connect (or a tap on the icon when stopped, silent or in error) starts reading after Stop,
  else goes straight to the fix: Android's own question for Bluetooth permission and for
  Bluetooth off, otherwise the setup at the right step; while it is still connecting or the
  car is silent, the setup's Connect step with what to check and *Stop connecting*.
  (0.24.0 said one word, LIVE, DEMO or DISCONNECTED; 0.22.0 and 0.23.0 showed the full text
  with "tap to fix" and Read/Stop.) A reconnect while driving never changes the page.

**Background recording and history (from 0.25.0).** Once the adapter answers, a foreground
service keeps the link while the screen is off or another app is in front. A notification
("recording this trip", km and kWh/100 km) has Open and Stop; it stops by itself 5 minutes
after the car stops answering, and never looks for the adapter in the background (no BLE
search either: the known address is tried as it is). Android 13+ asks for notifications once,
the first time recording starts; refusing only hides the notification, and **Settings →
Recording notifications** turns them on later. Settings adds "recording in the background"
to the adapter line only while the car answers, and "waiting for the car" until it does.
- **What is read without a screen (owner's rule, 2026-12-25): only what the history needs.**

| Value | Background | Why |
|---|---|---|
| Current, pack voltage | every 2 s | kW = V × A; energy out and back |
| Road speed (cars that have it, e.g. Aion V) | every 2 s | distance, motion |
| Motor rpm (cars without road speed, e.g. MAXUS 9) | every 2 s | motion, turns → km |
| Odometer | every 4 s, only while turns per km is still learned | calibration |
| Charge, temperatures, health, everything else | not read | not needed for consumption |

  MAXUS 9: 7E5 B043 + B042, 7E3 B402 (+ E101 while learning). Aion V: 7E2 1404 + 1401,
  7E3 1477. "Other car": nothing in the background, and choosing it ends a recording. With the
  app on the screen the pages read exactly as before.
- **History:** one row per trip in `history.db` (app storage only; backups are off): energy
  out, recovered (regen while moving), net, km (or motor turns while the scale is learned),
  kWh/100 km. Distance and energy follow the same rules as *This trip*. Charge, temperatures
  and health only as the screen saw them, with the time they were read, otherwise empty. A
  trip ends with Stop or after a 30-minute break; trips under 0.3 km do not count in averages,
  which are weighted by distance. A copy is saved every minute: when Android ends the app
  during a trip, that copy becomes the trip the next time the app opens, unless it is under a
  minute with under 0.01 kWh. The demo never records.
- **Energy cons. → History:** 14 days of bars, this month, battery health with its date, the
  trips (tap for details; 30 at a time with *Show more*; the list keeps its place when the
  phone turns; trips of an earlier year show the year). It refreshes when a trip is saved.
  Export CSV writes all trips, with `soc_end_at`, the time the last charge was seen, to
  Download/EVDash (the app's own folder before Android 10); the page says where. In the demo,
  History shows no real trips and Export is off.

**Android Auto (from 0.26.0, first simple version).** EVLiveCheck appears in the car's app
list. One screen: **Status**, **Charge**, **Power** and **This trip** (distance, energy,
kWh/100 km), with **Start** or **Stop**.
- **Start** connects to the saved adapter and car, as Connect in the app; the phone app need
  not be open. Without an adapter, Bluetooth permission or Bluetooth, the status says what to
  do on the phone. **Stop** is the same as Stop in the app.
- What it reads (owner, 2026-12-25): the history set of the table above, plus the **charge
  every 30 s while the car screen is shown**. Nothing else is asked of the car. A charge that is
  not fresh shows with its time ("77 % at 08:12").
- The screen is refreshed at most every 5 s, at once when the state changes. During the demo
  it only says that the demo runs on the phone.
- A real car shows the app only when it was installed from Google Play (an internal test
  track is enough); a sideloaded build runs only on the Desktop Head Unit. It is declared as
  an IoT app, the only category that fits, so Play's review may still refuse it later.
- The look is a first draft from the data the app has; a designed version follows.

**Demo (from 0.23.0).** *No adapter yet? Try the demo* in the setup, or *Try the demo* on
Settings, fills every page with made-up values: a 10 minute loop of parked, city with
stops, highway, slowing down with regen, parked. It is computed in `core/Demo.kt` for the
chosen car, inside that profile's ranges; nothing comes from a car or a file.
- The status icon is the demo dial (play in a blue ring); a tap shows "DEMO · sample data,
  not from a car" (from 0.25.0; the word "DEMO" before).
- Nothing is sent to any adapter. Scan, recording and the field kit do not run, and the
  demo trip and its distance are never stored or learned. History shows no real trips.
- Ads follow the parked rule: the demo's motion is not the phone's.
- *Stop demo* in the top bar, choosing an adapter, or closing the app ends it.

The way before 0.22.0 still works:
1. Turn the ESP32 off. The ELM327 accepts one client at a time.
2. Pair the ELM327 in the box's Bluetooth settings (PIN 1234).
3. Open the app and allow Bluetooth. It picks the paired device whose name
   looks like an OBD adapter. Otherwise choose it under **Settings**.
4. Set the car to READY.

**BLE adapters (from 0.10.0).** An adapter that cannot be paired in the system settings is
probably BLE only: **Settings → Find BLE adapters**, then tap it. If it can do both, pair it as
in step 2.
- The search runs for 10 seconds and only when the button is pressed. Android 12 and later
  ask for "nearby devices". Android 11 and older call it location, and it must be switched
  on. The app never reads the position.
- A BLE adapter is never used before it was tapped. Its name alone is not enough.
- **Coming back (from 0.15.0).** Before each connection the app looks up to 8 seconds for the
  adapter you tapped, then tries again every 5 to 10 seconds. Earlier versions used only its
  saved address, and after the car had been off they could not find it until the search
  button was pressed. If only another device with the same name is near, the app does not
  use it and asks you to choose again.
- If the app says it does not know the adapter, the Settings page lists its services. Nothing
  was sent to it. See [note 19](findings/19-ble-adapters.md).
- **The app cannot keep others off the adapter.** Anyone with an OBD app may be able to
  connect while yours is closed. Unplug the adapter when you leave the car.

Close other OBD apps first (Settings → Apps → **Force stop**). Car Scanner was
used before the app on 2026-12-16, when the link kept dropping. It is a suspect,
not a proven cause.

**Pages.** Tap a name at the bottom. Swiping left or right changes between the first
four. The names changed in 0.8.0: Main is now Overview, Consumption is Energy, 12 V
test is 12 V, Diag is Scan and Connection is Link. From 0.12.0 the 12 V page is no tab:
it opens with **12 V details** on Overview. From 0.15.0 Energy is Energy cons. ("Cons." on
a narrow screen) and Link is Settings. A dot on the gear means there is an update.

| Page | Shows |
| --- | --- |
| Overview | for a parked car: SOC and SOH large; odometer, HV insulation, battery temperature, cell spread, pack voltage, 12 V; the energy flow, see below |
| Battery | highest and lowest cell with their cell numbers, spread, and the 12 modules, see below |
| Drive | net pack power and current, SOC inside the energy flow diagram, motor speed dial, road speed, battery and motor temperatures, regen level |
| Energy cons. | kWh/100 km in bars of 1, 5 or 10 minutes, see below |
| 12 V details | opens from Overview, see below |
| Scan | trouble codes, see below |
| Settings | choice of the ELM327 and the car, updates, and the hidden [Developer mode](field-kit.md) |

**The car (from 0.9.0).** What the app knows about a car is in one file, see
[`car-profiles.md`](car-profiles.md). The car is chosen in **Settings**, and the MAXUS 9 is the
first choice. A car nobody has checked yet says **trial** in amber on every page: the Aion V
(from 0.11.0, [note 20](findings/20-aion-v-sources.md)). Every
car has the same pages (from 0.15.0): **No data** means that the profile does not
say where to read the value, `--` that the car gives no answer right now. After connecting, the app asks the car for its model once:
- **Same model:** it reads as usual.
- **Another model:** it reads and shows nothing, because the same address can mean
  something else there. Scan asks only the standard OBD questions.
- **No name, but other answers:** it asks three times, then shows the values with a
  warning.

Choosing another car connects again and clears the values and the scan. The trip and the
learned distance are kept per car, see Energy cons.

A `*` marks a value that was not confirmed in a car (from 0.12.0). A trial car does
not get it, because none of its values are confirmed.

**Look.** The app icon and top bar show a blue car outline with a mint pulse that
ends in a check mark. Themed icons use the same silhouette in one colour.
Values on Overview and Drive have a
small symbol and short names. The motor speed dial is full at 10,000 rpm: a display
scale, not the motor's limit. The number keeps its sign.

**Energy flow (from 0.15.0).** Overview and Drive show as a picture where the power of the
pack goes. Overview uses fixed arrows. From 0.16.0 Drive has its own picture: it also
moves dots along the active lines, about 16 times per second. Only the connecting strip
animates. It stops when hidden, when system animations are disabled, or when pack power is
missing or near zero. Motion never triggers a diagnostic request.

| State | Condition | Shown |
| --- | --- | --- |
| Driving | power out, motor turns | pack → wheel and fan, one number **Drive + HVAC**; pack → 12 V |
| Standing | power out, motor still | pack → fan, **HVAC + other**; pack → 12 V |
| Regen | power in, motor turns | motor → pack in green, with a possible 12 V branch on Drive |
| Charging | power in, motor still | plug → pack, green |

- **12 V** is what the DC/DC gives the 12 V side (`7E4 B023`, unconfirmed, H13):
  lights, fans, pumps, screens and the ECUs.
- On Drive, negative kW and A show net input at the high-voltage battery. During
  regen the green line runs from the motor to the battery. A dashed blue branch
  at the junction illustrates a possible path to 12 V when the latest valid DC/DC
  reading is at least 0.05 kW. The reading is sampled separately and cannot tell
  how much came from the motor. It is never subtracted from net input. The branch
  is absent during charging and when the source or DC/DC output is unknown.
- On Overview the 12 V side has an arrow only while power leaves the pack (from 0.16.0).
  While power comes in it shows just its number: that source may feed it, not the pack.
- **The motor and the A/C are one number while driving.** The A/C compressor and the
  heater run on high voltage, not through the DC/DC, and the car gives no value for them
  yet, so the app does not guess a split. With regen and charging the number is what
  reaches the pack.
- Without a DC/DC power channel, Drive labels total outgoing power "All loads"
  and keeps the 12 V slot visible with "No data". Overview labels the total
  "Drive + HVAC + 12 V". Amber notes identify unverified readings.

**Drive** opens in Energy Flow by default. In landscape, use the header to switch
between Energy Flow and Gauges. Portrait always shows Energy Flow and hides the
switch. Returning to landscape restores the last landscape choice.

- **Energy Flow** keeps Speed, Batt. temp, Motor temp and Regen in one row
  in landscape. In portrait on a phone, Speed and Regen sit above the temperatures.
- **Gauges** (from 0.17.0) shows motor rpm on the right. A profile with road speed uses the
  left dial for speed (0–240 km/h) and shows net pack power in the center.
  A profile without speed uses the left dial for pack power (−60 to 180 kW)
  and keeps the Speed field in the center. The scale is a display range.
  Values outside it retain their full signed numbers. The same flow diagram,
  current, temperatures and regen setting remain visible.

"No data" means the profile lacks the channel. "--" means a supported channel
is waiting for a fresh reading. Missing readings hide the corresponding needle.
Zero is a valid reading. Both layouts use the same snapshot and polling schedule.

In Energy Flow the power bar goes right for power out and left, in green, for regen or
charging (from 0.6.2). Its scale is fixed at −60 to 180 kW. Beyond that the bar is
full, but the number stays right.

The charge is shown as on the dash (from 0.6.3). It is an **estimate** from the raw
SOC, `1.033 × raw + 2.0`, rounded, fitted to four readings on one car (note 08). The
raw value is in the title of the tile. A `~` marks raw values below 45 or above 76,
which were never compared with a dash.

**Energy cons. (from 0.7.0)** shows the consumption in bars and the totals of the trip.
- **1m, 5m, 10m** (from 0.15.0) choose the minutes per bar. The app keeps every minute and
  adds them up, so changing it asks the car for nothing and works for the past too. Bars of
  1 minute vary more.
- Only full bars are shown, the first one on the left: 0–5, 5–10 and so on, the newest 8, or
  12 on a wide screen. The totals include the minutes that do not fill a bar yet.
- The time counts minutes with readings. A break with the app closed leaves no hole, but
  what was driven meanwhile is missing from energy and distance alike.
- **Auto reset when the app opens** is on at first: each start of the app is a new trip.
  Without it the trip goes on until **Reset trip**, for a journey of several days. Each car
  has its own. It is kept in the app's private storage, written once a minute: energy,
  motor turns (or metres) and time, nothing else. Single minutes are kept for 24 hours of
  reading, the totals for the whole trip.
- Energy is pack voltage × current over time. It includes heating and A/C, and regen
  is subtracted. Power into a standing car is charging and is not counted.
- The odometer (`E101`) counts whole km, too coarse for 5 minutes. Distance comes from
  the motor turns (`B402`). The app learns how many turns make a km by watching the
  odometer move on, needs 5 such km once, and keeps only that scale. Until then it
  says "learning distance", and the bars so far are worked out afterwards.
- A bar with less than 0.3 km shows its kWh instead. The chart ends at −30 and 60:
  a bar beyond that is cut off, its number is not.
- Readings more than 12 s apart are left out (5 s before 0.12.0, when no page waited
  longer than 2 s). So nothing is counted during a code scan or while another app is
  on the screen.

**Battery modules.** Each module sends its lowest and highest cell voltage in one
reply (note 18). The bar shows the difference between the two on a fixed scale of 0 to
50 mV (from 0.8.2). Before, it showed where the voltages of a module lay among all
modules. The modules are read one after another while the load moves the voltage of
the whole pack, so those bars moved without saying anything about a module. The
difference can still grow under load. The values use the MG formulas, are **not
confirmed on this car** (H7), and the screen says so.

**How often the car is asked (from 0.8.2, changed in 0.12.0).** Every page reads what
the trip needs: current, voltage and motor speed. The rest is read only as often as it
changes, and the app waits between rounds. A page that opens reads its missing or old
values at once. A value that was missed is asked again after about 3 s.

| Page | Trip values | Others |
| --- | --- | --- |
| Overview | 5 s, 2 s while the motor turns | DC/DC power 5 s; SOC, cells, battery temperature and 12 V 30 s; insulation 60 s; SOH 5 min |
| Battery | 2 s | highest and lowest cell 6 s, modules 30 s |
| Drive | 1 s | regen level 2 s, DC/DC power 5 s, motor temperature 10 s, SOC and battery temperature 30 s |
| Energy cons., Scan, Settings | 2 s | |
| 12 V details | 2 s | 12 V values without a pause, to catch short dips |

The odometer is read every 3 s on Drive and 12 V details, every 60 s on Overview while
the car stands (4 s while the motor turns), and every 4 s elsewhere. Torque is no longer
read (0.12.0): its unit is unknown, and the drive log can still record it.

In each round the app reads one ECU after the other, starting with the one the ELM327
is already set to, so it changes the address less often (0.12.0). A value counts as
missing after 2.5 of its reads did not come, so SOH may be 12 minutes old.

Requests per minute on the pretend car, 0.11.0 → 0.12.0 (measured with the same
simulation, not in a car):

| Page | 0.11.0 | 0.12.0 |
| --- | --- | --- |
| Overview, car parked | 127 | 62 |
| Overview, motor turning | 127 | 128 |
| Drive | 296 | 254 |
| Battery, Energy | 149, 105 | 149, 105 |

Address changes (`ATSH`) fell from 60 to 24 per minute on Overview and from 120 to 72
on Drive. Before 0.8.2 the app asked without a pause, as fast as the ELM327 answered.

**12 V details (from 0.6.0, behind a button from 0.12.0)** is for testing the findings
in notes 17 and 18. It reads only while it is open. Back or **‹ Overview** returns.
Every value except the OBD one is **unconfirmed on this car** (H13–H15).
- DC/DC output voltage, current, power, load, temperature and fault flags from the
  CCU. If volts × amps does not match the watts, the tile says so.
- 12 V at three places: CCU, IMCU and the OBD plug (`ATRV`, measured by the ELM327),
  each with the lowest value since **Reset lows**, and the CCU − IMCU difference.
- Red below 9 V or above 16 V, amber below 12 V (limits from the MG4 manuals).
- The OBD voltage is read several times per round and also while the car is
  silent. A dip shorter than about a second can still be missed.
- **Record CSV** writes one row per round to `Download/EVDash/` on the box (`Download/MAXUS9/` before 0.9.0). Leaving
  the page or the app stops it. The file holds no VIN.

**Stop / Read** stops or starts reading (the button was called Start before 0.6.3). Stopping closes the Bluetooth link,
so another app can use the ELM327, and lets the screen sleep. The choice is kept
the next time the app opens. Codes cannot be scanned or cleared while stopped.

The app reads only while it is on the screen. Leaving it closes the Bluetooth
link. A value that is too old turns into `--`.
[Developer mode](field-kit.md) also lists the latest commands and replies. The demo mode was removed in 0.6.1: every
value on the screen comes from the car.

Gear and vehicle speed are not shown: `B900`, `BA00` and `000D` return nothing
on this car. Motor speed (`B402`) is shown instead.

## Diag: reading trouble codes
**Scan → Scan codes** runs once per press and pauses live reading. It sends
`19 02 AF` to the BMS `7E5`, IMCU `7E3` and CCU `7E4`, then `03`, `07` and `0A`
on `7DF`.
- Mask `AF` asks only for codes with at least one failure bit.
  Versions before 0.3.1 sent `FF`, which also returns every
  code not tested yet: 54 from the BMS and 265 from the IMCU on 2026-12-16. The
  ELM327 cannot hold that much (`BUFFER FULL`), so both looked unreadable.
- Codes are shown in one table (from 0.6.1): No., Code, ECU, Description, Exist and
  Mileage. The same code from two ECUs makes two lines. Tap a line to pick it. The
  buttons above the table then act on that line. On a screen narrower than 1000 dp
  they are below it.
- **Mileage is always `–` for now.** `19 02` does not return it. The car may keep it
  in the stored data, whose layout is unknown. The current odometer is not shown
  instead, because it is not where the fault happened. On a screen narrower than
  700 dp the column is left out.
- The table has two groups (from 0.5.1). Neither says how serious a fault is.
  - **Recent:** failing now, failed in this or the previous cycle, or
    asking for the warning lamp (any bit of `87`).
  - **History:** only "confirmed" (`08`) or "failed since last clear" (`20`).
    It does not mean the fault was repaired.
- **Exist** answers "is it there now?": `Yes` = the latest test failed (bit `01`),
  `Unknown` = not tested in this cycle (bit `40`), otherwise `No`.
- From 0.6.0 each known code shows a meaning, looked up by **ECU and code**. It
  comes from SAIC's MG4 manual, not from a MAXUS 9 manual (note 17).
- **Stored data** reads what the ECU stored with one code: `19 04 <code> FF` and
  `19 06 <code> FF`. The layout is undocumented, so the bytes are shown and saved
  without decoding. It is not known yet whether this car answers.
- `03`, `07` and `0A` get no answer on this car. That is normal here.
- Should an ECU ignore the mask, its untested codes are listed apart as
  **Not tested yet** (status `50` or `40`).
- After a reply that is cut short the scan waits 3 s, because the ECU may still
  be sending and would spoil the next reply.
- An ECU that does not answer shows **no answer**. The summary then says
  that nothing can be concluded about it.
- The scan uses fixed, longest timing (`ATAT0`, `ATST FF`), because the live
  settings may give up too early.
- **Details** explains the groups and shows the status bytes, the outcome per system
  and the raw replies. The last 50 scans are kept in the app's private storage.
  Systems that could not be read are named above the table, not only in Details.

## Diag: clearing trouble codes
**This erases data in the car and cannot be undone.** It is not a repair: a code
whose cause remains will come back. Photograph the codes first.

- **Clear this code** sends `14 <3 code bytes>` to the ECU that reported the code.
- **Clear all codes** sends `14 FF FF FF` to each ECU that recorded a problem, one at a
  time. It also removes that ECU's "not tested yet" codes.

### The exception to the allowlist
`Elm327.clear()` is the only way to send `14`. It takes a `ClearPermit`, not text:

0. The chosen car must be the MAXUS 9 (from 0.9.0, fixed in the code, no profile can
   change it) and the car must identify itself as one (from 0.6.0). The motor controller's
   software name, DID `F194`, has to contain `MIFA`. The app is public, and the
   same request on another model would be untested.
1. A permit needs a complete scan of that ECU, at most 5 minutes old, on the
   same connection. A single code must be in that scan and record a problem.
2. It works once and expires after 30 seconds.
3. Motor speed (`B402`) is read just before each send and must be within
   ±5 rpm, because the parked car was seen at -1. No answer means nothing is sent. Gear and road speed cannot be read on this car, so the
   user also ticks "The car is parked, gear P" and holds the button for 2 seconds.
4. The codes are saved to `filesDir/clear` first. If saving fails, nothing is sent.
5. The header is set again right before the write, so an adapter that reset
   itself cannot broadcast it. `04` and `7DF` are never used.
6. Nothing is retried. If the link drops, the request is dropped and the app says
   the result is unknown. Clearing several ECUs stops at the first failure.
7. A refusal is shown and left alone: no session change (`10`), no security
   access (`27`), and no switch from one code to all codes.

The app then scans again. **gone** means the new scan no longer records the
problem. The ECU's "yes" (`54`) alone is not enough.

### First test at the car
Gear P, READY, ESP32 off. Stop at the first step that fails.
1. Scan, pick a line, press **Clear this code**, then **Cancel**, to check the buttons.
   Nothing is sent before the box is ticked and the button is held for 2 seconds.
2. Check the live values (H10), then scan and compare with 2026-11-27 (H9).
3. Clear **one** historical code: `P1FC1-03` or `U1563-16`.
4. Switch the car off and on, scan again, and look for new warnings on the dash.
5. Only then consider clearing all.

## Updates inside the app

**A dialog when a version is ready (from 0.23.0).** Once per version, and never while a car
is read and may be moving: *Update* or *Later*. *Later* keeps the line on Settings and the
mark on its tab. The GitHub build then downloads as below. The Play build asks Play on the
device (In-App Updates, flexible): Play downloads in the background, then *Restart now*
installs it. Play reports nothing for a build that was not installed from Play.
Only the **GitHub build** does this (see Two builds). From 0.4.0 the app checks this repo's GitHub releases when it opens, at most once
every 6 hours, or with **Settings → Check for updates**. Nothing is downloaded or
installed until **Update to …** is pressed. Scanning and clearing are locked
while an update runs, and an update cannot start during a scan or a clear.

- It accepts only a higher `app-vX.Y.Z` with an asset named `maxus9-dash-X.Y.Z.apk`
  from this repo, and checks size, SHA-256, package name and version code.
  Android then refuses an APK signed with a different key.
- The first time, Android asks to allow installs from this app and to confirm.
  Android 12 and later may skip the dialog for later updates. The box decides.
- The app closes when it is replaced. Open it again by hand.
- No car data is sent. GitHub sees the box's IP address, as with a browser.
- **Counting (from 0.6.0).** Once a day the app downloads the small file `checkin.txt`
  from the release `app-checkin`. GitHub counts downloads, so the daily increase is
  about the number of devices in use. No ID, version or car data is sent. From 0.24.0
  there is no switch (who turned it off before keeps it off), and the Play build never
  counts: Play has its own statistics. It counts devices per day. It cannot tell how many
  different people use the app in a month. Never upload `checkin.txt` again: the
  count would start from zero.
- `tools/app_stats.py` prints the numbers. The workflow `app-stats.yml` saves them
  daily to the `stats` branch, which feeds the README badges. GitHub pauses
  scheduled workflows after 60 days without activity in the repo.
- GitHub allows 60 checks per hour per IP address. On a shared mobile IP the app
  may say the limit is reached. Try later, or use the browser.

To publish: raise `versionCode` **and** `versionName`, then create the release
with exactly that tag and file name. Otherwise the app does not see it.

**Moving the repository (from 0.20.2).** The repository will move from
`waivit/Maxus9EV_ODBII` to `meritrise/EVLiveCheck`. Versions up to 0.20.1 accept a
download only under the old path, which GitHub stops reporting after a move, so
they would never find an update again. 0.20.2 accepts both paths and still asks for
the list under the old name, which GitHub redirects.
1. Release 0.20.2 and wait until most devices run it (release download counts).
2. Move and rename the repository on GitHub.
3. In the next version, switch to the new name: `CheckIn.kt`, `LIST_URL` in
   `core/Release.kt`, `tools/app_stats.py`, the README badges, `docs/privacy.md`
   and the website links. Devices older than 0.20.2 need the APK installed by hand.

## Two builds (from 0.18.0)
The app is built in two flavors from the same code:

| | `github` | `play` |
|---|---|---|
| Where | APK on GitHub releases | AAB for Google Play (not published yet) |
| Updates | Checks GitHub and installs, see above | Google Play updates it. From 0.23.0 Play tells the app, which offers Update |
| Install permissions | `REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION` | none |
| Daily count (`checkin.txt`) | yes | no (from 0.24.0) |

Both have the same package name and are signed with the same key, so either one
installs over the other. Everything else, including what is read from the car, is
the same. The flavor-only files are in `app/src/github/` and `app/src/play/`.

From 0.18.0 the app targets Android 16 (API 36). On Android 13 and later, Back
inside the app goes to the previous page; on Live it leaves the app.

## Ads (from 0.19.0)
Both builds show one Google AdMob banner between the page and the tabs. Its size
follows what the app knows about the car (`core/AdRule.kt`):

| Situation | Banner |
|---|---|
| Stop pressed (not reading) | large |
| The car stands still (motor speed, else road speed) for 10 s | large |
| Moving, or not known: no link, a stale or missing value, still for less than 10 s | small (320×50) on every page except **Drive**, none on Drive |
| A clear confirmation or a field kit run is on screen | none |
| The screen is less than 400 dp high, for example a phone in landscape (from 0.20.1) | none |
| The screen is less than 600 dp high, for example the car box or a split screen (from 0.20.1) | small instead of large |

**Landscape (from 0.21.0).** The banner moves into the top bar, between the title
(and on Drive the Energy Flow / Gauges switch) and the status with Connect/Stop. The top
bar grows and the tabs shrink to 48 dp, so the page keeps the height it has without
an ad. Rules there:
- Always the small 320×50 banner, and only when the bar is wide enough after the
  system bars (a phone in landscape and the full car box are). Narrower windows,
  such as split screens on the box, show **no** banner.
- On Drive it also shows when the adapter link is down (no live reading), not only
  after Stop. While reading and moving, or when motion is not known on a live link,
  Drive shows none.
- It refreshes like any banner, also while the car moves (the user's choice).
- The status in the top bar is the same dial icon as in portrait (from 0.25.0; a short
  text before); the full text is in the tooltip and on a tap.
- Portrait keeps the banner row above the tabs as in 0.20.1.

- The large banner is an inline adaptive banner, at most 120 dp and a quarter of
  the screen high (250 dp in 0.20.0 squeezed the pages on a phone). The small
  banner is paused once it has loaded, so it does not change while moving. The banner stays the same across page changes.
- Ad content is limited to PG. Where required (EEA/UK) a consent form shows first;
  **Settings → Privacy choices** changes it.
- **IDs.** Debug builds always use Google's test IDs. A release build reads
  `android/ads.properties` (not in git): `appId=`, `parkedUnit=` and `movingUnit=`.
  Without it, the release build also uses the test IDs and earns nothing.
- **Owner's AdMob steps:** one app, two banner units ("parked", "moving"). Allow only
  text and image on the moving unit, no video. Publish `app-ads.txt` on the website
  of the Play listing.
- Privacy policy: [`privacy.md`](privacy.md).

**Remove ads (from 0.20.0).** A one-time Google Play purchase, product `remove_ads`,
offered only on the Settings page ("Remove ads · price"), never next to the banner.
- After the purchase the banner is gone at once. From the next start the ads SDK and
  the consent form are not started at all.
- The app keeps only "ads removed: yes/no" on the device. Each start asks Play again:
  a refund brings the ads back. Without an answer (offline, no Play on the box) the
  saved value stays, so a buyer stays ad-free in the car.
- Pending payments do not unlock. On a device without Google Play, Settings says the
  purchase needs one. When Play has no product `remove_ads` yet, it says
  "Remove ads is not offered yet" (from 0.20.1).
- No server checks the purchase. A rooted device could fake it; accepted for now.
- **Owner's steps:** a payments profile in Play Console; an in-app product
  `remove_ads` (one-time, not consumable) with its price; license testers; the app
  in an internal test track before the first test purchase.

**Data safety (Play Console), as far as the app itself goes:** no data about the
car, location, contacts or files is collected or shared. Declared because of the ads
SDK: device or other IDs (advertising ID), app interactions and diagnostics,
collected and shared with Google for advertising and fraud prevention, encrypted in
transit. From 0.20.0 also purchase history (Google Play Billing), for app functionality. Check Google's current list for the Mobile Ads SDK before submitting.

## Build
JDK 17, Android command-line tools, platform 36, build-tools 36.0.0.
```
cd android
./gradlew testGithubDebugUnitTest lintGithubDebug lintPlayDebug
./gradlew assembleGithubRelease      # APK for GitHub releases
./gradlew bundlePlayRelease          # AAB for Google Play
```
- `local.properties` holds `sdk.dir`. `keystore.properties` holds `storeFile`,
  `keyAlias` and `storePassword`. Neither is in git.
- **Back up the keystore and its password.** Without them a new version cannot
  be installed over the old one.
- The APK is `app/build/outputs/apk/github/release/app-github-release.apk`, the AAB
  `app/build/outputs/bundle/playRelease/app-play-release.aab`.

The unit tests are a **regression guard** on captured and synthetic bytes. They
do not verify anything about the car or the box.
