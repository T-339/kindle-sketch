# kindle-sketch
Turns an old Android tablet into a sketchpad, both stand-alone and for live drawing on Windows 11.

* `android/`: the tablet app. Native Java, minimum Android 4.4 (API 19).
* `companion/`: the Windows program. Python 3.9 or newer, no extra packages.
* `docs/PROTOCOL.md`: how the two talk.
* `tools/`: development helpers.

## Android packages (`com.terry.sketchpad`)

| Package | Job |
|---|---|
| `engine` | Document, layers, brushes, stroke smoothing, undo, filling gaps in pictures |
| `input` | Touch events to strokes, touchscreen measurements |
| `storage` | Sketchbooks and pages, `.sketch` files, picture import and export |
| `net` | Connection to the PC |
| `ui` | Page, toolbar, panels |

The application ID is `com.terry.sketchpad.v2`, so it installs beside the
original prototype.

## Building and testing

    cd android     && gradlew assembleRelease lintRelease testDebugUnitTest
    cd companion   && python -m unittest discover -t . -s tests

Release builds are signed with the key in `signing/`, which is not in version
control. Without that folder the build uses the local debug key, and Android
then refuses to install it over an existing copy.
