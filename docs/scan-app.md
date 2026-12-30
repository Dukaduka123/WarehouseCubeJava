# WarehouseCube Scan: measuring a box with the phone's camera

WarehouseCube Scan is an Android app that measures the length, width and height of a box by
looking at it with the camera. Nothing is typed, nothing is laid beside the box, no size or
distance is assumed. The confirmed size goes to the WarehouseCube desktop program over the local
network, into the field the size is typed into otherwise.

**What has been tested and what has not.** The measuring mathematics, the units and volumes and
the talk with the desktop program are covered by automated tests (below). The app builds into an
installable file. **It has not been run on a phone:** no physical box has been measured with it
yet, so no accuracy is claimed. Half an inch (12.7 mm) is the target the design aims at; whether
a given phone reaches it has to be found out with the procedure in "Physical test" below.

There is no iPhone app. See "Limits".

## What is needed

| | |
|---|---|
| Phone | Android 7.0 (API 24) or newer that supports ARCore: Google's list is at <https://developers.google.com/ar/devices>. The app checks this itself and says so on a phone that cannot measure |
| On the phone | "Google Play Services for AR" (ARCore). The app asks Google Play to install or update it when it is missing |
| Depth | Best: a phone on which ARCore gives a depth image (the Depth API; most ARCore phones, with or without a depth sensor: without one ARCore works depth out from the phone's motion). A phone with a time-of-flight sensor gives the steadiest depth. On a phone without the Depth API the app uses ARCore's feature points, which only find a box with print, labels or tape on it; the corners can always be set by hand |
| Network | For sending a size: the same local network (Wi-Fi) as the computer. Measuring itself needs no network and nothing leaves the phone |
| Desktop | WarehouseCube with *Scan box* (Freight, Pallets) or *Loader's phone* (Loading Mode) |

Libraries in the app: ARCore SDK `com.google.ar:core:1.48.0` (Apache License 2.0; the ARCore
service on the phone is Google's), ZXing `core:3.5.3` (Apache License 2.0, reads the QR code of
the computer's address), the Geist type of the desktop program (SIL Open Font License). No
AndroidX, no OpenCV, no network service, no paid interface.

## Installing it

The app is not in Google Play. It is one file, `WarehouseCube-Scan.apk`:

1. Build it (next section) or take it from whoever builds WarehouseCube for you.
2. Copy it to the phone and open it there. Android asks whether files from this source may be
   installed: allow it for this one installation.
3. Start *WarehouseCube Scan* and allow the camera.

The file the build makes is signed with the debug key of the computer that built it. That is
fine for a warehouse's own phones. A phone refuses an update signed with another key, so build
updates on the same computer, or sign a release build with a key of your own
(`gradlew :app:assembleRelease` after adding a `signingConfig`; keep the key).

## Building it

The app is a build of its own in `mobile/android` (Gradle; the desktop's Maven build knows
nothing of it).

* JDK 17 or newer, the Android SDK with platform 35 (`sdk.dir` in `mobile/android/local.properties`
  or `ANDROID_HOME`).
* `gradlew :measure:test` runs the tests of the measuring. `gradlew :app:scanApk` builds
  `mobile/android/dist/WarehouseCube-Scan.apk`. `gradlew :app:lintDebug` runs Android's checks.

| Module | What it is |
|---|---|
| `measure` | plain Java, no Android: `measure` (the mathematics) and `link` (the talk with the desktop). Tested on the computer |
| `app` | the screen, the camera and the ARCore session: `ScanActivity`, `Scanner` (camera thread), `OverlayView` (the wire frame), `Background` (the camera image) |

## Using it

**Connecting to the computer.** Either open *Scan box* in the Freight table or on a pallet in
the desktop program (or *Loader's phone* in Loading Mode), tap *Computer* in the app and point
the camera at the code on the screen; or open the loader's page in the phone's browser and tap
*Scan Box* there, which opens the app with the address. The app keeps the address until another
is read. The line under the buttons says what a confirmed size is for: the line or pallet the
computer waits for, a pallet of the plan, or a new line of the freight list. Without a computer
the size is only shown (and can be copied).

**Scanning.**

1. Point the camera at the box so that its top and two sides are seen. The app finds the box in
   the middle of the picture; with several boxes in view, tap the one to measure.
2. Follow the line at the top: *Move closer*, *Move farther away*, *Show the top and two sides
   of the box*, *Move slowly around the box*, *Improve lighting*, *Hold steady*. The bar under it
   fills as the scan goes on.
3. The box is drawn as a wire frame with the sizes on its edges: yellow while more is needed,
   green when the measurement is steady (*Measurement complete*), red when it is not to be
   trusted (the phone lost its position, or the looks disagree).
4. *Confirm Measurements* shows the size: length, width, height, volume in cubic feet and cubic
   metres, the scan quality, in inches, feet, centimetres or metres. From there: *Confirm
   Measurements* (send it), *Adjust Measurements* (type other numbers; the size is then marked
   as adjusted by hand), *Scan Again*, *Scan Next Box*, *Cancel*.

*Light* switches the phone's light on. *Rescan* starts again. *Set corners by hand* is for a box
that is not found: aim the mark at three corners of the base, one after the other, and at one
top corner above them, with *Set corner* each time. The size is still worked out from the AR
session; nothing is typed.

**Scan quality** is a word, never a percentage: *High* (steady, seen from several sides, the
surface under the box seen beside it), *Medium* (steady), *Low* (confirmed before it was steady),
*Corners set by hand*, *Adjusted by hand*. The sheet also says how far the single looks of the
scan lay apart. That is how repeatable the scan was; an error all looks share (a depth sensor
that reads 2 % long) does not show in it.

## How it measures

Everything is worked out on the phone, about ten times a second.

1. **Scale and position** come from ARCore: where the phone is (motion tracking from camera and
   motion sensors), the camera's calibration for every frame, and a depth image in metres. The
   world's vertical is gravity. The app uses the raw depth image with its confidence, and the
   camera pose of the moment that depth image was taken.
2. **One look** (`BoxDetector`): the depth image becomes points of the world. The top of the box
   is the highest level surface where the user aims; the points of that level that hang together
   are its top face, which must be flat, level and a rectangle. Each side of the rectangle is
   placed from the outermost samples along it, corrected for how thinly that part of the top is
   sampled, and moved onto the upright face below it where that face is seen. The height runs
   down to the surface the upright faces end on, taken from the surface seen around the box:
   floor, table, or the deck of a pallet larger than the box. Neighbouring boxes of another
   height or with a gap, and the pallet, stay out.
3. **Many looks** (`ScanTracker`): looks of the same box are gathered; a look far from the
   others (a hand over a corner, a frame taken while the phone swung) is left out; each side is
   the median of the rest. The size is final when the looks scatter little (4 mm + 0.6 % of the
   side), there are at least 12, the sides were seen, the camera went a little way around the
   box, and the newest looks say the same as all of them.
4. **The size** is the distance between the corners of the fitted cuboid. Volume is length ×
   width × height.

The tolerances are in `BoxDetector.Params` and `ScanTracker.Params`. They were set on drawn
scenes and will need tuning on real phones.

## Automated tests

`gradlew :measure:test`: 38 tests, all passing on 30 December 2026. They run on drawn scenes: a
floor and boxes of known size, and a depth camera that renders them as a phone's depth sensor
would, with noise that grows with distance, missing pixels and mixed pixels at edges. **A drawn
depth image is not a phone**: these tests show that the mathematics is right and robust to the
noise that was drawn, not what a phone measures.

| Tests | What they cover |
|---|---|
| `BoxDetectorTest` (12) | one look: boxes of several sizes at every turn and from every side, depth images of 160 × 120, noise and holes, a box on a pallet and on a table, neighbouring boxes, a box cut off by the picture, an L-shaped top, the floor alone |
| `ScanEngineTest` (12) | whole scans: 18 scans of six box sizes end within 12.7 mm on every side in the drawn world; too few looks give no size; standing still asks to move; looks with a hidden corner are left out; a tap chooses among boxes; lost tracking gives no size; fast motion is not used; hints; a box on a pallet among other freight; feature points only |
| `ManualBoxTest` (3) | corners set by hand, taps that are a little off, every refusal |
| `UnitsTest` (7) | inches, feet, centimetres, metres, cubic volume, cubic feet, cubic metres, the camera model, hull, rectangle, plane, robust statistics |
| `LinkTest` (4) | the address of the computer (only local addresses of the right form), JSON, the state, every request as it is sent and its answer, a computer that is not reached |

On the desktop side (`mvn test`, 2,579 tests passing): `PhoneServerTest`, `PhoneLinkTest`,
`PhoneStateTest` cover the `scan` action and request, and the stages "Scan box" of the scripted
checks `FreightCheck` and `WhCheck` open the panel, send a scan to it over the network as the app
would, and check what was filled in.

**Not tested by anything automated:** the app's screen, the camera, ARCore, the QR reader on a
real screen, the link from the browser to the app. These need a phone.

## Physical test (still to be done)

What to bring: the phones to be tested, a steel tape measure, and at least eight boxes: small
(under 8 in), medium, large (over 30 in), one flat and one tall, brown and white, one with labels
and tape, one glossy or with clear film.

1. Measure every box with the tape: length, width, height, to the nearest 1/16 in (1 mm), twice.
   Note them in a table. Squash-free boxes with square corners only; note bulges.
2. For each phone note the model, the Android version, the version of Google Play Services for
   AR, and whether the app's bottom line says that the phone gives no depth.
3. Scan each box 5 times in each condition, walking away and coming back between scans:
   * place: on the floor, on a table, on a pallet larger than the box, on a pallet of the box's
     own footprint, among other boxes (touching, and 5 cm apart);
   * distance: about 0.5 m, 1 m, 2 m; camera angle: steeply from above, and at about 45°;
   * light: bright, ordinary warehouse light, dim; with and without the phone's light.
4. For every scan write down the three sizes shown, the scan quality, the seconds from pointing
   to *Measurement complete*, or that it failed and which line the app showed.
5. Work out per phone and condition: the error of each side against the tape (mean, largest),
   the spread of the 5 scans (repeatability), the share of scans that failed or stayed yellow,
   and how often *High* quality went with an error over 0.5 in.
6. Also check by hand: camera permission refused (the app must explain and offer the settings);
   a phone without ARCore; the phone left alone for three minutes (the camera must switch off);
   leaving the app (the camera light of the system must go out); *Scan box* in Freight and on a
   pallet with the QR code; *Scan Box* from the loader's page; a size sent with the computer's
   page switched off (the app must say that nothing was recorded); the phone after ten minutes
   of scanning (warm, not hot).

Record the results in this file under a heading with the date. Until then every statement about
accuracy here is a target.

### Results

None yet.

## Limits

* **Not run on a phone yet.** See above.
* **Android only.** An iPhone app (ARKit, LiDAR) is not part of this: it cannot be built or
  tested on the Windows computer the program is developed on. The mathematics in `measure` is
  plain Java with no Android in it and would be ported to Swift for one.
* **Boxes only**: an upright box with a flat, level top on a level surface. A tilted, crushed or
  open box, a bag, a drum are refused or measured as their outer box at best.
* **A box flush with the edge of its pallet** cannot be told from the pallet under it by shape:
  the height may include the pallet. Check the height, and use *Adjust Measurements* or measure
  the box off the pallet.
* **Boxes pushed together at the same height** with no gap between them look like one top. They
  are refused when the joint top is no rectangle and measured as one when it is.
* **Depth from motion** (phones without a depth sensor) needs the phone to move, is coarser
  (typically 160 × 90 samples) and is weak on plain, glossy or dark surfaces and beyond about
  2.5 m. Clear film and glossy tape can leave holes.
* **Without the Depth API** the automatic finding works only on boxes with enough print for
  ARCore to find feature points; expect to set corners by hand.
* **The sending is plain HTTP in the local network**, to the address with the random token the
  desktop shows; the app accepts only local addresses of that form. Anyone on the network who has
  the address can send sizes until the page for phones is switched off (the desktop says so).
* Weights are not measured. The app is in English and locked to portrait.
