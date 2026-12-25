# EVLiveCheck privacy policy

Meritrise last updated this policy on 25 December 2026. It covers EVLiveCheck (`app.maxus9.dash`) distributed through Google Play and GitHub.

## Vehicle data and Bluetooth

EVLiveCheck reads vehicle data through a Bluetooth OBD-II adapter. Live readings, trouble codes, trips, the energy history and field recordings stay on your device unless you choose to share or export a file. From version 0.25.0 the app can keep recording a trip while the screen is off; it shows a notification while it does, and the history it keeps (energy, distance and, when the app was on screen, charge, battery temperature and health per trip) is stored only in the app's private storage and is not backed up to the cloud. Export CSV writes a copy to your Downloads folder only when you press it. You choose the recipient or app in the Android share menu. EVLiveCheck does not upload vehicle data to Meritrise or send it to the advertising SDK.

On Android 11 and earlier, Android requires location permission to scan for Bluetooth adapters. EVLiveCheck uses that permission to find adapters. It does not read GPS coordinates. The advertising SDK can estimate your approximate location from your IP address.

## Advertising and app performance

EVLiveCheck uses Google AdMob for banner ads. When active, the Google Mobile Ads SDK automatically collects and shares the following data with Google for advertising, analytics and fraud prevention.

- **Approximate location.** Google can use your IP address to estimate your general area.
- **App interactions.** These include app launches, taps and video views.
- **Crash logs.** These contain technical details about crashes in the app or the ads SDK.
- **Diagnostics.** These include app launch time, how often the app stops responding and energy use.
- **Device or other IDs.** These can include the Android advertising ID, app set ID and other identifiers available to the SDK.

The SDK encrypts this data in transit using TLS. Read [Google’s Mobile Ads SDK disclosure](https://developers.google.com/admob/android/privacy/play-data-disclosure) and [how Google uses data from partner apps](https://policies.google.com/technologies/partner-sites).

Where consent is required, the app asks for your choice before requesting ads. You can revisit this choice under **Settings → Privacy choices** where available.

## Purchases

Buying Remove ads is optional. Google Play processes the one-time payment. EVLiveCheck checks your purchase history for this item with Google Play at startup and acknowledges the purchase so it can restore or update your access. The app stores only whether ads have been removed. It does not receive your card or bank details. Once the purchase is recognised, the app skips loading ads on subsequent launches.

## Daily count and updates

- **Daily count (GitHub edition only).** The GitHub edition downloads a small file from GitHub over HTTPS once a day to count active devices. The request includes no vehicle data, app version or device ID. The Google Play edition never does this.
- **Updates.** The GitHub edition checks GitHub for releases and downloads the update you select. The Google Play edition asks the Google Play app on your device whether a newer version exists; Google Play downloads and installs it.

GitHub receives your IP address when your device connects to it (GitHub edition only). See the [GitHub Privacy Statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).

## Retention and deletion

EVLiveCheck does not require an account. Meritrise has no server copy of your vehicle records. Clearing app storage or uninstalling the app removes its private local data. Files you exported to Downloads or shared with another app remain there until you delete them separately.

Google and GitHub handle the information they receive under their own retention and deletion policies. Clearing app storage does not erase data already held by those services. See [Google’s data retention policy](https://policies.google.com/technologies/retention) and the GitHub Privacy Statement linked above.

## Children

EVLiveCheck is not intended for children.

## Changes and contact

We publish changes here with a new date. For privacy questions, email [meritrise.apps@gmail.com](mailto:meritrise.apps@gmail.com).
