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
