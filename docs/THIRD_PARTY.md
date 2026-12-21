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
