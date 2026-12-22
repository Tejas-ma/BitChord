# Third-party data and dependencies

This file records the source and licence of third-party data and dependencies
bundled with BitChord. BitChord itself is licensed under GPL-3.0; every entry
below is compatible with that licence.

## AutoEQ headphone equalisation profiles

- **Data**: parametric equaliser results (`* ParametricEQ.txt`, Equalizer APO
  format) from the AutoEQ project.
- **Source**: https://github.com/jaakkopasanen/AutoEq
- **Revision bundled**: commit `7ae0f56d53074872b028649617a22bbb4232feb7` (master, fetched 2026-12-21).
- **Bundled asset**: `app/src/main/assets/autoeq/autoeq_profiles.txt.gz`
  (gzip-compressed index of profile name, source path and Equalizer APO filter
  text). The compression container is plain gzip; no code is bundled.
- **Licence**: MIT License, Copyright (c) 2018-2022 Jaakko Pasanen.
  AutoEQ is MIT-licensed and compatible with GPL-3.0. The underlying
  frequency-response measurements originate from the sources named in each
  profile's path (for example oratory1990, crinacle, Rtings, Innerfidelity,
  Headphone.com); the AutoEQ project publishes derived equalisation results
  under the MIT licence above. Attribution is carried in each profile's source
  field and in this file.

### AutoEQ MIT licence text

```
MIT License

Copyright (c) 2018-2022 Jaakko Pasanen

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Signalsmith Linear

- **Code**: FFT and linear-algebra headers from Signalsmith Linear.
- **Source**: https://github.com/Signalsmith-Audio/linear
- **Version**: 0.6.6
- **Vendored path**: `native/third_party/signalsmith-linear/`
  (`LICENSE.txt`, `fft.h`, `linear.h`, `stft.h`, `approx.h`, `platform/*`).
- **Used by**: `native/loopmix/` (Signalsmith Stretch's STFT dependency) and
  `native/convolver/impulse_convolver.cpp` (the `SimpleFFT` partitioned
  convolver). `native/third_party/signalsmith-stretch/` is a separate
  MIT-licensed dependency listed in `native/third_party/README.md`.
- **Licence**: MIT License, Copyright (c) 2025 Signalsmith Audio. Compatible
  with GPL-3.0. The optional `platform/` wrappers for Apple Accelerate, Intel
  IPP, PFFFT and CMSIS-DSP are only compiled when their corresponding macro is
  defined; BitChord compiles none of them, so those external libraries are not
  bundled. The vendored tree is copied verbatim from upstream and all files are
  covered by the same `LICENSE.txt`.

### Signalsmith Linear MIT licence text

```
MIT License

Copyright (c) 2025 Signalsmith Audio

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Impulse-response convolver data

No HRIR/HRTF dataset is bundled. The convolver stage only loads WAV impulse
responses supplied by the user, so no third-party impulse-response data or
licence is involved. Binaural HRIR mode is intentionally absent until a
clearly licensed HRIR set is added.

## DSP algorithm references

No third-party source code or data files from these references are bundled;
they document the algorithms and constants used by BitChord's own Kotlin
implementations.

- **BS2B / Meier crossfeed**: libbs2b by Boris Mikhaylov,
  https://bs2b.sourceforge.net/ (source `bs2b.h`, `bs2b.c`). The preset cutoff
  and level constants (Default 700 Hz/4.5 dB, Chu Moy 700 Hz/6 dB, Jan Meier
  650 Hz/9.5 dB) and the low-frequency feed relation `GB_lo = -level*5/6 - 3`
  dB follow the published libbs2b description. libbs2b is MIT-licensed and
  compatible with GPL-3.0.
- **Equal-loudness contours**: ISO 226:2003, *Acoustics — Normal equal-loudness-level
  contours* (International Organization for Standardization). Used only as the
  qualitative contour reference for the relative low/high shelf approximation;
  no ISO table is bundled and absolute SPL is not derived.
- **Biquad shelving formulas**: Robert Bristow-Johnson, "Audio EQ Cookbook"
  (public domain formulas for RBJ low/high shelf biquads).
- **Polyphase interpolation window**: 4-term Blackman-Harris window and
  windowed-sinc FIR design (standard public DSP formulas; coefficients are
  computed by BitChord's own code, no table copied).
