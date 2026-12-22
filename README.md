# Helios - a Home Assistant face for the Lenovo Smart Clock 2

Helios turns a Lenovo Smart Clock 2 into a 4×3 dashboard you can edit in
Home Assistant. The clock can play a radio station, show the front door camera,
forward nearby Bluetooth readings and listen for "Okay Nabu". Voice is optional.

![A large clock, two 24-hour graphs and an icon-only lamp on a simulated 800×480 clock](docs/images/helios-024.png)

[Try this layout](ha/helios-clock-024.yaml) with your own five entities. The
example uses simulated readings. A gap in a graph means HA has no statistics
for that hour.

Helios is a sideloaded Android launcher. It works without Google services and
only becomes your default launcher if you choose it. The clock connects to HA,
configured music and image sources, and the media URLs you ask it to play.

## Quick controls and child mode

Hold **HELIOS** at the top left. In **Quick**, tap the microphone or dock light
switch to change it without closing the menu. Drag a slider and release to set
the volume or brightness. Tap the speaker to mute, then tap it again to restore
the previous volume. **Night clock** dims the display until the next touch
or alert, without changing your schedule.

![Helios quick controls on a simulated 800×480 clock with a dock](docs/images/menu-0241.png)

- **Display → Menu & touch** sets the minimum display brightness while you use
  the clock. It defaults to 40% and stays in effect for the entire time the
  menu is open, even after 15 seconds. The dashboard gets the same minimum
  for 15 seconds after a touch. A brighter screen stays bright.
- **Display → Dashboard** leaves brightness on **Auto** at the far left.
  Slide right to set a fixed level for the awake dashboard. This affects
  Helios only. The dim night clock and Android settings stay unchanged.
- Under **Display**, you can also turn on single-tap access to the menu, pick
  a language and adjust the darkness threshold. **Use HA** restores the
  thresholds from Home Assistant. Holding HELIOS still works when unlocked.
- **Display → Child mode** blocks dashboard touches and pauses Helios voice
  control, even after an app restart. Wake a sleeping clock with a tap, then
  **hold the padlock at the top left for five full seconds**. The ring shows
  progress. Lifting your finger or sliding away resets it. Unlocking restores
  the previous microphone setting. HA updates, alerts and playback continue.
  The lock covers Helios only. Android system controls remain available.
- **Connections** shows HA and Bluetooth status. Tap the HA status in the
  menu header to jump there. **System** contains apps, clock tools and updates.

## Upgrading to 0.25.0

First update [ha-helios](https://github.com/SychPL/ha-helios/releases/tag/v0.25.0)
to 0.25.0 in HACS and restart Home Assistant. Then install the
[0.25.0 APK](https://github.com/SychPL/helios/releases/tag/v0.25.0) over the
existing app. Pairing, preferences and dashboards stay as they are.

![The night clock over a photo on a simulated 800×480 clock](docs/images/photos-025.png)

- **Photo slideshow.** In a lit room the night clock can show photos from a
  folder or album in Home Assistant. In the dark it stays black.
  [Choose the album in the clock's options](https://github.com/SychPL/ha-helios#photo-slideshow).
- **Tap on the casing.** Tap the clock's body with a finger to silence a
  blinking dock lamp or a banner. In the dark, a tap turns the night clock into
  a warm night light and the next one turns it off. Home Assistant gets single,
  double and triple taps as
  [button events](https://github.com/SychPL/ha-helios#tap-on-the-casing), so
  two taps can switch off the light in the room. Helios has to be on the screen,
  and child mode turns taps off.
- **Microphone switch.** The clock menu and Home Assistant show when the
  switch on the casing has muted the microphone.
- **Fewer false wake-ups.** Helios now has to be surer that it heard "Okay
  Nabu". On 42 hours of recorded Polish speech the old setting woke the clock
  13 times and the new one never did. From across the room you may have to say
  it a little more clearly.
- **Less noise in the HA history.** The short pauses of a charging pad topping
  up a phone no longer end the charge. The light sensor reports a change once
  it reaches a tenth of the last value.
- **Night clock on request.** **Night clock** in the menu now works while a
  warning is on the screen. Only a new one brings the panel back.
- **Release build.** The published APK is no longer debuggable, so ADB can't
  read the clock's Home Assistant token out of the app's files. The signing key
  is the same.

### Added in 0.24

Update all clocks sharing a dashboard before saving a new tile style. Existing
layouts keep their current appearance.

- **Clock and readings.** A large clock uses the available width and follows
  Android's 12/24-hour setting. In the Helios sidebar, select a generic tile
  and choose an icon alone or a 24-hour sensor graph. The graph needs hourly
  statistics in HA. The current reading still works without them.
- **Camera and alerts.** Add an image card for a `camera.*` entity. Tap it to
  open the HA MJPEG stream for up to a minute and tap again to close it. A
  snapshot-only camera shows a labelled still image. Use
  [`helios.show_banner`](https://github.com/SychPL/ha-helios#banner-action)
  for a short message with an optional image, tone or dock light.
- **Clock speaker.** Send a media source or a playable HTTP(S) audio URL from
  Home Assistant using [`media_player.play_media`](https://github.com/SychPL/ha-helios#playing-audio).
  This works independently of Music Assistant.
- **Bluetooth proxy.** With Bluetooth set up in HA, the clock can forward
  nearby BLE advertisements and provide three GATT connection slots.
  Android 10 needs location permission and the location switch for scanning.
  Helios does not read GPS coordinates. The clock menu shows what needs
  attention. **Connections** shows how recently a BLE packet arrived. On
  Android 10, Helios renews the scan after 25 minutes so it keeps receiving
  advertisements. To opt out, turn off **Bluetooth proxy** in that clock's Helios
  options in HA. [Protocol and limitations](docs/SPEC-0.23-bluetooth-proxy.md).
- **Voice controls.** Denying microphone access turns off Helios voice
  features without a persistent prompt. Turn them back on from the clock
  menu. The hardware mute switch applies to the whole device. Helios does
  not control the factory Google Assistant or guarantee simultaneous wake
  word detection.

## Languages

The clock interface supports Polish, English and German. It follows Android's
language by default and falls back to Polish for other system languages. In
**Display**, use the language row to select **Auto**, **Polski**, **English** or **Deutsch**.
The choice is saved on the clock and the menu reopens on the same tab.
Dates and numeric readings use the selected language's formatting.
Names and text supplied by Home Assistant remain as configured there.

The Polish text in the Java source is the fallback. English and German entries
live in `app/src/main/assets/i18n/en.json` and `de.json`. When adding interface
text, wrap the Polish source string with `I18n.t(...)` and add the same key to
both catalogues. Keep protocol identifiers and action keys untranslated.

The English translations were adapted from Mark Graham's
[English interface fork](https://github.com/markgraham924/helios/commit/995ec6b4be6b51629a505d0d94d053f4943786d1).
The application keeps its own update source and package identity.

## What it does

- **Dashboard from Home Assistant.** A 4x3 grid of tiles - a clock, weather, a
  music tile, a generic `tile` for an entity of any domain, and an `entities`
  card with 1-3 readings and their units - described in the
  `helios` section of a Lovelace dashboard. Saving the YAML re-renders the clock;
  no new APK. Tiles can be conditional on any HA entity state, carry any icon
  from the bundled Material Design Icons set, and a document can hold several
  pages. A tap is an *intent* (`toggle`, `close`, `lock`, `activate`, `details`,
  ...), not a service name: the clock picks the service itself from a fixed table
  and always targets the entity written in that same tile, so no YAML can name a
  service, a URL or a foreign target. Unknown fields, a bad icon or a wrong
  domain reject the whole document and the previous layout stays on screen. See
  [docs/ha-dashboard.md](docs/ha-dashboard.md) and
  [docs/SPEC-0.15-dashboard-cards.md](docs/SPEC-0.15-dashboard-cards.md).
- **Extra cards.** `spotify` opens the installed Spotify app, `assistant` starts
  a conversation with Home Assistant Assist, and `predbat` displays the current
  Predbat state and its active `detail` attribute. The last card is read-only.
  All three require clock version 0.20 or newer and dashboard schema 6. Add them
  through the visual editor in `ha-helios` 0.21 or newer, or use the examples in
  [docs/ha-dashboard.md](docs/ha-dashboard.md). These cards were adapted from
  Mark Graham's [shortcut cards](https://github.com/markgraham924/helios/commit/c61dcafc2ee75bdca99914c785a6545a80d60eeb)
  and [Predbat card](https://github.com/markgraham924/helios/commit/20a1b92912bbd3f7c9091f32235ba01edf57361c).
- **Today at a glance.** The read-only `day_plan` card shows the next remaining
  event from a selected HA calendar and up to two open items from an optional
  HA to-do list. It refreshes every five minutes over the existing authenticated
  WebSocket connection. Add it in the companion editor or follow the YAML
  example in [docs/ha-dashboard.md](docs/ha-dashboard.md). The clock needs
  version 0.21 or newer; the editor needs `ha-helios` 0.21 or newer.
- **Screensaver.** After a quiet minute the clock can fall back to a dim clock
  face - always, only in a dark room, or never. The mode, the timings and the
  default light thresholds come from Home Assistant, the darkness from the built-in
  light sensor, and a tile that wants attention keeps the panel awake. In a lit
  room the background can be a slideshow from your own photos (0.25). See
  [docs/SPEC-0.14-wygaszacz-zdjecia.md](docs/SPEC-0.14-wygaszacz-zdjecia.md).
- **Voice.** Optional local wake word detection ("Okay Nabu", microWakeWord
  ARMv7 engine with a pinned model). Nothing is recorded or sent before the
  wake word fires; then the microphone streams to the HA Assist pipeline over
  the same WebSocket. The clock's hardware microphone switch is the mute
  control. Follow-up turns stay in the same conversation for a few seconds.
- **Music Assistant.** The clock registers as a local Sendspin player (48 kHz
  PCM) and can also drive your other players: a library browser with search and
  recent items, a slide-out now-playing panel, and a full-screen player.
  Assist ducks or pauses the music while you talk.
- **A device in Home Assistant.** The companion integration
  [SychPL/ha-helios](https://github.com/SychPL/ha-helios) creates a device with
  sensors (app version, voice state, dock, microphone switch), a light for the
  dock lamp, a volume number, a media player and a button event for a tap on
  the casing. Assigning the device to an area gives your voice
  commands room context.
- **Pairing without tokens.** The clock finds Home Assistant over mDNS (or you
  type the address), Home Assistant shows a six-digit code, and the integration
  mints the clock its own non-admin, local-only user. No long-lived admin token
  ever touches the device. See [docs/SPEC-0.10-onboarding.md](docs/SPEC-0.10-onboarding.md).

## Clock tools

The clock ships with no ADB and no way to grant an app anything, which is why some of the useful things a wall
panel wants (its own microphone permission, system brightness, coming back after a power cut, updating itself
without a dialog) are out of reach. The menu entry **System → Clock tools** talks to
[smartclock2tool](https://github.com/SychPL/smartclock2tool) for exactly those, through a bridge with a closed list
of operations.

Helios never receives root or a shell through this. It asks, the tool shows you what is being asked and by whom,
and after you agree the result is a permission Helios then uses on its own. Without the tool installed the entry
offers to fetch it and nothing else changes. The contract is [SPEC 0.12](docs/SPEC-0.12-tools-bridge.md).

## Hardware and firmware

Built and verified on a **Lenovo Smart Clock 2** (MT8167, Android 10), retail
firmware `LenovoCD-24502F_ROW_1.2.2.627_220105`. The dock lamp and phone
charging detection use the OEM binder service of the Lenovo charging dock, so
those two features need the dock; everything else works without it.

The clock ships with no launcher, no browser and no ADB. Getting an APK onto it
for the first time is the hard part, and it is covered in
**[docs/INSTALL.md](docs/INSTALL.md)** - either with ADB over Wi-Fi via
[smartclock2tool](https://github.com/SychPL/smartclock2tool), or with the
TalkBack trick that needs no cable and no root.

## Install

1. Get an APK onto the clock - [docs/INSTALL.md](docs/INSTALL.md).
2. Install the Home Assistant integration from HACS as a custom repository:
   `https://github.com/SychPL/ha-helios`, then restart Home Assistant.
3. Pair: on the clock pick your Home Assistant, in Home Assistant add the
   **Helios** integration, type the six-digit code on the clock.
4. Optional: publish a dashboard. The `ha/` directory holds example manifests
   and `tools/` holds the publishers. Read
   [docs/ha-dashboard.md](docs/ha-dashboard.md) first - the manifests describe
   one particular home and are meant to be edited, not deployed as they are.

Full walkthrough with screenshots: [docs/ha-integration.md](docs/ha-integration.md)
(Polish; an English summary is in [docs/INSTALL.md](docs/INSTALL.md)).

## Build

For a release, start from a clean checkout. Use separate output directories
for emulator and device builds and finish one build before starting the next.

```bash
export JAVA_HOME="/path/to/jbr"        # the JDK that ships with Android Studio
./gradlew clean testDebugUnitTest lintDebug assembleRelease
```

`local.properties` points at your Android SDK; platform 35 and build-tools
36.0.0 are needed. The result is `app/build/outputs/apk/release/app-release.apk`,
signed with your own Android debug key. Android refuses to install it over the
published APK, which has a different signature, so uninstall that one first.
`assembleRelease` runs `verifyReleaseApk` on the packaged file. It checks the
bundled fonts, icons, wake-word model, native engine and translation files,
then compares every packaged asset with its source. For a build that
`adb shell run-as` can look into, use `assembleDebug`.
Java 8 language level, minSdk 27 and targetSdk 29, no AndroidX - the clock runs
Android 10 and the app is deliberately small and old-fashioned.

The wake-word model, the ARMv7 engine and the fonts are vendored with their
licenses and SHA-256 provenance under `app/src/main/assets/` and
`app/src/main/jniLibs/`.

## Version compatibility

Starting with 0.21, the app and `ha-helios` use the same major and minor number
for a feature release. Helios 0.25.x pairs with `ha-helios` 0.25.x. Patch
numbers can advance independently. The editor shows each paired clock's app
version and the minimum app version required by the dashboard. It refuses to
save if any clock using that dashboard is older or its version is unknown.
Update those clocks first, or give the newer clock its own dashboard. Older
cards can still run on older app versions; the editor checks the actual cards.
The device WebSocket protocol has its own version number.

## Status and scope

The 0.24 release was tested on a Lenovo Smart Clock 2 running Android 10
with Home Assistant 2026.12.2, including BLE advertisements and media-source
playback. The 800×480 Android emulator tests used simulated sensor history,
camera streams and Music Assistant responses. Camera and audio format support
depends on the source and the codecs on the device.

Taps on the casing and the microphone switch of 0.25 were tested on a Smart
Clock 2 as well. The [tap detector](docs/SPEC-0.24-obudowa.md) (Polish) was tuned
on a recording made there. The slideshow ran on the emulator with the
integration's own photo code.

Documentation is mostly in Polish: the specifications under `docs/` (`SPEC-*`)
are the authoritative description of every feature, and `docs/INSTALL.md` plus
this README are the English entry points. Issues and pull requests in English
are welcome.

## Contributors

[@mkaatman](https://github.com/mkaatman) added Android 12/24-hour clock
support in [#9](https://github.com/SychPL/helios/pull/9).

[Mark Graham](https://github.com/markgraham924) created the English interface
translations and the original Spotify, Assist and Predbat cards in his fork.
They were adapted for Helios 0.21; [NOTICE](NOTICE) links the source commits.

## Licensing

Apache License 2.0 - see [LICENSE](LICENSE) and [NOTICE](NOTICE). The app
vendors code and a model from the Home Assistant Android companion app under
the same license; attribution and provenance are in `NOTICE` and in the
`provenance.json` files next to the vendored assets.

## Related repositories

- [SychPL/ha-helios](https://github.com/SychPL/ha-helios) - the Home Assistant
  integration (HACS).
- [SychPL/smartclock2tool](https://github.com/SychPL/smartclock2tool) - root,
  ADB over Wi-Fi and SSH on the Smart Clock 2, and the install trick that needs
  neither.

The Polish README that documented the 0.5 to 0.8 development is kept as
[README.pl.md](README.pl.md).
