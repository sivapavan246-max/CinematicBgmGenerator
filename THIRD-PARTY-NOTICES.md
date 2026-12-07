# Third-Party Notices

This project includes or depends on the following third-party software components and audio assets.
All original copyrights and license terms remain in full force.

---

## 1. jump3r (Java Unofficial MP3 EncodeR)

- **Maven Coordinate:** `io.github.raphimc:jump3r:1.0.6`
- **Project URL:** https://codeberg.org/RaphiMC/jump3r
- **License:** GNU Lesser General Public License, Version 2.1 or later (**LGPL v2.1+**)
- **Full License Text:** [`licenses/LGPL-2.1.txt`](licenses/LGPL-2.1.txt)
- **Authors / Upstream Contributors:**
  - The L.A.M.E. project (http://lame.sourceforge.net/)
  - Ken Händel (jsidplay2 Java port of LAME 3.98.4)
  - Vadym Vikulin
  - Hanns Holger Rutz (`de.sciss`)
  - RK_01 / `io.github.raphimc`
- **Notes:** `jump3r` is used unmodified as a Maven dependency for server-side PCM-to-MP3 encoding. Users and redistributors of compiled binaries should comply with the obligations of GNU LGPL v2.1+ (including preserving this notice, providing the LGPL v2.1 license text, and allowing relinking/replacement of the unmodified LGPL library).

---

## 2. Fluid (R3) General MIDI SoundFont Subset (`cinematic-ensemble.sf2`)

- **Asset Path:** [`src/main/resources/soundfonts/cinematic-ensemble.sf2`](src/main/resources/soundfonts/cinematic-ensemble.sf2)
- **Derived From:** `FluidR3_GM.sf2` (Fluid Release 3 General MIDI SoundFont)
- **Copyright:** Copyright (c) 2000-2002, 2008 Frank Wen `<getfrank@gmail.com>`
- **License:** **MIT License**
- **Full License Text:** [`src/main/resources/soundfonts/LICENSE-FLUIDR3.txt`](src/main/resources/soundfonts/LICENSE-FLUIDR3.txt)
- **Included Presets (Bank 0):**
  - `000`: Yamaha Grand Piano
  - `042`: Cello
  - `043`: Contrabass
  - `048`: Strings
  - `089`: Warm Pad

---

## 3. Browser Audio Engine (Frontend CDN Reference)

- **Tone.js (`14.8.49`):** MIT License (loaded via CDN in `src/main/resources/static/index.html` for interactive browser preview).


---

### Darkwood Orchestral Curated SoundFont (`src/main/resources/soundfonts/darkwood-orchestral.sf2`)
- **Upstream Source:** `fluid-soundfont_3.1.orig.tar.gz` (`FluidR3_GM.sf2`) from official Debian archive (`https://deb.debian.org/debian/pool/main/f/fluid-soundfont/`), GPG-verified via `fluid-soundfont_3.1-6.dsc` (`SHA-256: 2621acaa1c78e4abdb24bdd163230cc577e61276936d6aa6e3180582142f0343`)
- **Upstream FluidR3_GM.sf2 SHA-256:** `74594e8f4250680adf590507a306655a299935343583256f3b722c48a1bc1cb0`
- **Curated File Size & SHA-256:** `43,910,412` bytes (`2ef92dbcfb34cd396c1f63f32f57407a0bf6d626b85e01620eb1a7263bd7d87f`)
- **License:** MIT License (`Copyright (c) 2000-2002, 2008 Frank Wen`, see `src/main/resources/soundfonts/LICENSE-FLUIDR3.txt`)
- **Curated Presets (18 presets, 24 instruments, 362 samples):** `000:000` Grand Piano, `000:040` Violin, `000:041` Viola, `000:042` Cello, `000:043` Contrabass, `000:044` Tremolo Strings, `000:045` Pizzicato Section, `000:047` Timpani, `000:048` Strings, `000:049` Slow Strings, `000:056` Trumpet, `000:057` Trombone, `000:058` Tuba, `000:059` Muted Trumpet, `000:060` French Horns, `000:061` Brass Section, `000:089` Warm Pad, `128:048` Orchestra Kit.

---

### SpessaSynth Browser Synthesizer (`src/main/resources/static/js/vendor/spessasynth/`)
- **`spessasynth_lib` v4.4.12:** Author: Spessasus (`https://github.com/spessasus/spessasynth_lib`) — **Apache License 2.0**
- **`spessasynth_core` v4.4.15:** Author: Spessasus (`https://github.com/spessasus/spessasynth_core`) — **Apache License 2.0**
- **Transitive Bundled Browser Dependencies:**
  - **`stb-vorbis` v0.0.8:** Author: Spessasus (`https://github.com/spessasus/stb-vorbis`) — **Apache License 2.0**
  - **`fflate` v0.8.3:** Copyright (c) 2026 Arjun Barrett (`https://github.com/101arrowz/fflate`) — **MIT License**
- **Full License Texts:**
  - Apache License 2.0 (`spessasynth_lib`, `spessasynth_core`, `stb-vorbis`): [`licenses/Apache-2.0.txt`](licenses/Apache-2.0.txt)
  - MIT License (`fflate`): [`licenses/MIT-fflate.txt`](licenses/MIT-fflate.txt)
- **Vendored Assets:** [`spessasynth.min.js`](src/main/resources/static/js/vendor/spessasynth/spessasynth.min.js) (`335,073` bytes) and [`spessasynth_processor.min.js`](src/main/resources/static/js/vendor/spessasynth/spessasynth_processor.min.js) (`845,298` bytes), loaded lazily in the browser only when `SYMPHONIC_ORCHESTRA` playback is requested (no source maps, `node_modules`, or build tools such as `esbuild` are redistributed).
