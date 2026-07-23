# Display uniformity test

The optional `display-test` module builds a small, independent Android app. It
does not start the TTS service and does not depend on NeoReader. Its purpose is
to distinguish four possible owners of a visible light band:

1. the pixels written by the application;
2. BOOX per-app contrast, color, or refresh processing;
3. ghosting from a previous frame;
4. physical panel or front-light non-uniformity.

## Build and install

```bash
./gradlew :display-test:lintDebug :display-test:assembleDebug
adb install --no-incremental -r \
  display-test/build/outputs/apk/debug/display-test-debug.apk
```

The package ID is `dev.mateogon.booxdisplaytest`, so it installs beside BOOX
Supertonic TTS and cannot replace the working speech engine.

## Controlled test

1. In BOOX app optimization for **BOOX Display Test**, select **HD** mode,
   disable **High Contrast**, and set **Light Color Filter** to `0`.
2. Apply the same settings to NeoReader before comparing the two apps. BOOX
   settings can be app-specific.
3. Keep room light and front-light level fixed. A second pass with the
   front-light off can separate panel reflectance from front-light uniformity.
4. Open the test app. Tap the right half for the next pattern or the left half
   for the previous one. Volume Down and Volume Up provide the same navigation.
5. Trigger BOOX **Full Refresh** on each solid pattern before judging it. The
   app deliberately does not imitate a full refresh by flashing colors because
   only the device controls the E Ink waveform.
6. Photograph the screen straight on with exposure and focus locked. Also take
   an Android screenshot and inspect that file on another display.
7. Rotate the BOOX and repeat the light-green and medium-gray patterns.

## Reading the result

| Observation | Strongest interpretation |
| --- | --- |
| The band is encoded in the Android screenshot | Application or NeoReader rendering before the display pipeline |
| Screenshot pixels are uniform, but the external photo has a band | BOOX refresh/color processing, front light, or physical panel |
| The band disappears after Full Refresh | Ghosting or partial-refresh residue |
| It appears after the black/white primer and then fades | Transition-dependent ghosting |
| It remains at the same physical edge after rotation, in both apps and several gray levels | Panel or front-light non-uniformity becomes likely |
| It rotates with the content | Software rendering or per-app display processing becomes more likely |
| The display-test fields are uniform but NeoReader highlight is not | NeoReader highlight composition or NeoReader-specific refresh settings |
| Only one narrow range of light greens or grays shows it | Tone-dependent waveform, dithering, or color-filter behavior |
| Alpha and flat-RGB halves differ after Full Refresh | Composition or color-processing path rather than simple panel uniformity |

The alpha-comparison screen draws translucent green over white on the left and
the mathematically matched opaque RGB color on the right. On a conventional
framebuffer they should be equivalent; a visible difference is useful evidence
about the rendering or display-processing path.

## Why Full Refresh and color settings matter

BOOX documents that HD mode prioritizes display quality and reduces ghosting,
that a manual Full Refresh clears accumulated remnants, and that display/color
settings may be configured independently for each app. BOOX also notes that
**Light Color Filter** turns more light highlights white as its value rises.

- [BOOX Refresh Modes](https://help.boox.com/hc/en-us/articles/10701257029780-Refresh-Modes)
- [BOOX Contrast and Color](https://help.boox.com/hc/en-us/articles/10701256390548-Contrast-and-Color)
- [BOOX App Optimization](https://help.boox.com/hc/en-us/articles/8569442137108-App-Optimization)

E Ink's own display documentation describes different electrical waveforms for
fast black/white updates and full grayscale clearing. That is why a stable gray
artifact can behave differently from black text and why an Android color flash
is not equivalent to the device's Full Refresh command.

- [E Ink display waveform manual](https://shopkits.eink.com/en/download/0223013011w2578422/User%20Manual%20-%206%27%27ePaper%20Display%20Kits%20%28ED060KC1%29.pdf)

## Evidence boundary

Build and lint success prove only that the diagnostic APK is valid Android
source. The experiment is not complete until its patterns are photographed on
the affected BOOX under the controlled settings above.
