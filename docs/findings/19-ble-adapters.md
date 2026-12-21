# 19 — BLE adapters: which service carries the commands (research note)

- **Date:** 2026-12-17
- **Hypothesis under test:** H16 (from 00-hypotheses.md)
- **Setup:** desk only. No BLE adapter was at hand.

## Why
The app spoke to Bluetooth Classic adapters only (SPP, a ready-made serial port). Many
newer adapters are sold as "Bluetooth 4.0", which is BLE. BLE has no serial port, so each
maker builds one from a service of its own, with one characteristic for commands and one
for replies.

## What others report
| Service | Commands / replies | Said to be used by |
| --- | --- | --- |
| `18F0` | `2AF1` / `2AF0`, on some the other way round | Vgate vLinker, iCar |
| `FFF0` | `FFF2` / `FFF1` | OBDLink CX, iCar Pro, clones |
| `FFE0` | `FFE1` for both | adapters with an HM-10 module |
| `E7810A71-73AE-499D-8C15-FAA9AEF0C3F2` | one characteristic for both | Vgate vLinker |

Source: the list of profiles in
[fixszigma/aion-v-dashboard](https://github.com/fixszigma/aion-v-dashboard), read on
2026-12-17. No licence was found there, so **only the numbers are used, none of the
code**. It names more services. Those are left out until an adapter turns up that has them.

Vgate's page for the [vLinker MC+](https://vgatemall.com/products-detail/i-5/) tells
Android users to press the button on the adapter and to pair "vLinker MC-Android" with
1234. iPhone users connect inside the app without pairing. That suggests, but does not
prove, that the BLE side accepts anyone in range.

## What the app does with it
- It looks only for these four services. It tells the two directions apart by what a
  characteristic can do (notify, write), not by its number, so swapped numbers work too.
- **It writes nothing to a device without one of them.** An unknown service could be the
  way to load new firmware. The Settings page then lists the services, so that they can be
  added after a look at that adapter.
- It connects only to a BLE adapter the user picked by hand, never by name.

## In the car (reported 2026-12-21, app 0.12.0)
- The app connects to a BLE adapter and reads the car. Which adapter and which service were
  not noted.
- After the car was off and READY again, the app stayed at "Cannot connect · trying again".
  Pressing **Find BLE adapters** and choosing the adapter again helped.
- Likely cause, **not proven**: the app connected with the saved address only. Android has to
  know whether an address is public or random. It learns that from a scan and can forget it.
  From 0.15.0 the app scans for the chosen adapter before each connection (H20).

## Verdict
- H16 → testing: works with one adapter, service not noted. H20 → open. The unit tests use a pretend radio. They prove the order of the steps, not
  that any real adapter answers.

## Next
With a real adapter, at the car in P and READY:
1. **Settings → Find BLE adapters**, pick it, and note the line `BLE services:` in the log.
2. Compare the values with the same car over Classic, then scan for codes.
3. Drive 20 minutes and look for dropped connections.
4. From a second phone that was never near the adapter, try to connect while the app is
   closed. This answers whether a stranger could.
