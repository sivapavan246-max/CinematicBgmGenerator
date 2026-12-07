# Cinematic BGM Note Generator

A web-based multi-track cinematic background music sketch engine powered by the original `CinematicBGMEngine.java` algorithm.

## Tech Stack

- **Backend**: Java 17 + Spring Boot 3.3
- **Database**: MySQL 8+ (Hibernate auto-creates tables)
- **Frontend**: HTML/CSS/JS + Tone.js for audio playback
- **Auth**: JWT (BCrypt passwords, stateless sessions)

## Features

| Feature | Details |
|---------|---------|
| Composition Engine | Multi-phase `CinematicEngineCore` + `MotifSentenceEngine` + `OrchestrationIntelligenceEngine` with Phase 5 legacy parity and Phase 6 semantic intelligence |
| AI Creative Director | Offline deterministic `RuleBasedCreativeDirector` + `SemanticSceneAnalyzer` (clauses, contrast negation, transitions, 13 scale families, custom note pool lock) |
| 5 Instrument Tracks | Piano (Lead + LH Accompaniment), Strings, Cello, Pad, Bass — all configurable |
| Harmonic & Dynamic Arc | Scale-safe diatonic extensions, contextual Bass pedal points, sculpted focal climax apex, second-half motif/orchestration development |
| Comparison & Identity | `CompositionIdentityAnalyzer` near-duplicate filtering, variation labels/descriptions, 5-track side-by-side comparison, key difference highlights |
| Selection & Refinement | Persistent Favourites (`★`), batch-scoped Preferred Selection (`✓`), filterable history, non-destructive Refinement workflow keeping parent scores & exports intact |
| MIDI & MusicXML Exports | Multi-track Type-1 MIDI (all enabled 5 tracks + tempo + CC11/CC1/CC64) and Lead Melody (`P1`) MusicXML |
| On-Demand Audio | Pure-Java SoundFont 2.04 + Schroeder Stereo Hall DSP (**WAV** 44.1 kHz 16-bit stereo & **MP3** 192 kbps via LAME/jump3r), bounded by Phase 4 safeguards |
| Tone.js Audition | Per-track Mute/Solo/Volume mixer, play/pause/resume/stop/loop/scrub, non-overlapping candidate switching |
| Auth & Persistence | JWT (HS256, `>= 32`-byte strict startup check), BCrypt passwords, strict per-user ownership on MySQL / TiDB / H2 |
| Batch Generation | Generate 1–100 unique compositions cleanly without automatic audio rendering |
| Responsive UI | Cinematic dark theme verified at `320px`–`1440px` viewports with zero unintended horizontal overflow |

## Quick Start

### 1. Prerequisites

- **JDK 17+** installed on `PATH` / `JAVA_HOME`
- **Maven 3.9+** installed on `PATH`
- **MySQL 8+** running on `localhost:3306`

> **Note for source archive reviewers:** This source repository/ZIP does **not** include `.tools/` or a prebuilt `target/` JAR. Build the application JAR with Maven before running `bin\start.bat`.

### 2. Database Setup

```sql
CREATE DATABASE IF NOT EXISTS cinematic_bgm;
CREATE USER IF NOT EXISTS '<db-username>'@'localhost' IDENTIFIED BY '<db-password>';
GRANT ALL ON cinematic_bgm.* TO '<db-username>'@'localhost';
```

Hibernate will auto-create all tables on first startup.

### 3. Build & Run

Build and run tests first using an installed JDK 17+ and Maven:

```bat
cd cinematic-bgm-generator
mvn clean package
```

(To build without running tests: `mvn clean package -DskipTests`.)

Then start the built JAR with `bin\start.bat` (or `java -jar target\cinematic-bgm-generator-1.0.0.jar`):

```bat
bin\start.bat
```

### 4. Open Browser

Navigate to **http://localhost:8080**

### 5. Configuration

Override via environment variables:

| Variable | Default | Description |
|----------|---------|-------------|
| `PORT` / `SERVER_PORT` | 8080 | HTTP port (`PORT` takes precedence for cloud hosts such as Render, falling back to `SERVER_PORT` then `8080`) |
| `DB_URL` | `jdbc:mysql://localhost:3306/cinematic_bgm?...` | JDBC URL |
| `DB_USERNAME` | `CHANGE_ME_DB_USER` | MySQL username (must be set locally and in production) |
| `DB_PASSWORD` | `CHANGE_ME_LOCAL_DB_PASSWORD` | MySQL password (must be set locally and in production) |
| `JWT_SECRET` | **Required (no default)** | HMAC-SHA256 signing key; must be set locally and in production with at least **32 UTF-8 bytes** (no blanks or placeholder values) |
| `AI_DIRECTOR_PROVIDER` | rule | Creative Director provider (`rule` or `ollama`) |
| `AUDIO_RENDERING_ENABLED` | true | Enable offline WAV/MP3 audio rendering locally |
| `AUDIO_SOUNDFONT_PATH` | `classpath:soundfonts/cinematic-ensemble.sf2` | SoundFont 2 file path or classpath resource |
| `AUDIO_RENDER_WORKERS` | 1 | Shared max concurrent sync/async render workers |
| `AUDIO_QUEUE_CAPACITY` | 4 | Bounded waiting queue capacity before HTTP 429 |
| `AUDIO_MAX_RENDER_BARS` | 32 | Maximum bar count permitted per audio render job |
| `AUDIO_MAX_RENDER_DURATION_SECONDS` | 270 | Pre-allocation duration safety cap (seconds) |
| `AUDIO_MAX_RETAINED_BYTES` | 52428800 | Total byte budget across retained async job results |
| `AUDIO_MAX_RETAINED_JOBS` | 8 | Maximum retained async job results |
| `AUDIO_JOB_TTL_SECONDS` | 300 | Expiry TTL for completed audio render jobs |

### 6. Production Audio Safety (Low-Memory Render Instances)

Local development keeps audio rendering enabled by default (`AUDIO_RENDERING_ENABLED=true`).

For constrained low-memory production hosts (such as a **512 MB Render Free** instance):
- **Recommended initial state:** Keep `AUDIO_RENDERING_ENABLED=false` initially in production until end-to-end JVM heap and native RSS usage have been measured under realistic production traffic.
- When enabling audio rendering on a low-memory Render instance after testing, configure conservative production bounds:
  - `AUDIO_RENDER_WORKERS=1`
  - `AUDIO_QUEUE_CAPACITY=2`
  - `AUDIO_MAX_RENDER_DURATION_SECONDS=120`
  - `AUDIO_MAX_RETAINED_BYTES=26214400`
  - `AUDIO_MAX_RETAINED_JOBS=4`
- These limits reduce concurrent allocation spikes and retained byte pressure, **not as a guarantee** against out-of-memory conditions if overall host memory headroom is exceeded.

## REST API

| Method | Endpoint | Auth | Description |
|--------|----------|------|-------------|
| GET | `/api/engine/metadata` | No | Engine capabilities, defaults, limits |
| GET | `/api/director/status` | Yes | Creative Director provider status |
| POST | `/api/director/plan` | Yes | Generate structured scene interpretations |
| GET | `/api/audio/status` | Yes | Audio renderer capabilities & SoundFont license info |
| POST | `/api/compositions/{id}/audio/jobs` | Yes | Start on-demand WAV/MP3 render job |
| GET | `/api/audio/jobs/{jobId}` | Yes | Poll audio render progress |
| GET | `/api/audio/jobs/{jobId}/download` | Yes | Download completed WAV/MP3 audio |
| POST | `/api/compositions/{id}/audio/export` | Yes | Render & download WAV/MP3 directly |
| POST | `/api/auth/register` | No | Create account |
| POST | `/api/auth/login` | No | Sign in |
| GET | `/api/auth/me` | Yes | Current user info |
| POST | `/api/compositions/generate` | Yes | Generate & save 1–100 unique compositions (`similaritySummary` included) |
| POST | `/api/compositions/generate/stream` | Yes | Streaming NDJSON progress batch generation (1–100) |
| GET | `/api/compositions` | Yes | List owned history (`?filter=ALL\|FAVOURITES\|SELECTED`) |
| GET | `/api/compositions/compare` | Yes | Side-by-side comparison across owned IDs (`?ids=1,2,...`) |
| GET | `/api/compositions/{id}` | Yes | Full composition detail (ownership-verified) |
| PATCH | `/api/compositions/{id}/favourite` | Yes | Toggle/set Favourite without deleting composition |
| PATCH | `/api/compositions/{id}/select` | Yes | Select Preferred candidate cleanly within batch |
| POST | `/api/compositions/{id}/refine` | Yes | Generate new refined variation(s) preserving parent intact |
| GET | `/api/compositions/{id}/midi` | Yes | Download MIDI Type-1 file (all enabled tracks) |
| GET | `/api/compositions/{id}/musicxml` | Yes | Download Lead Melody (`P1`) MusicXML file |
| DELETE | `/api/compositions/{id}` | Yes | Delete owned composition |

## Audio Assets & Third-Party Licenses (Phase 4)

See [`THIRD-PARTY-NOTICES.md`](THIRD-PARTY-NOTICES.md) for complete notices:

- **SoundFont (`src/main/resources/soundfonts/cinematic-ensemble.sf2`, 19.3 MB):** 5-preset General MIDI ensemble subset (`0:000` Yamaha Grand Piano, `0:042` Cello, `0:043` Contrabass, `0:048` Strings, `0:089` Warm Pad) extracted from `FluidR3_GM.sf2` by Frank Wen under the **MIT License** (see [`src/main/resources/soundfonts/LICENSE-FLUIDR3.txt`](src/main/resources/soundfonts/LICENSE-FLUIDR3.txt)).
- **MP3 Encoder (`io.github.raphimc:jump3r:1.0.6`):** Pure-Java port of LAME 3.98.4 under **LGPL v2.1+** (see [`licenses/LGPL-2.1.txt`](licenses/LGPL-2.1.txt)).
- **Synthesizer & DSP:** Custom Pure-Java SoundFont 2.04 parser, Schroeder/Freeverb hall reverb, and master limiter (`com.cinematic.bgm.audio`).

## Project Structure

```
cinematic-bgm-generator/
├── original/                    # Preserved original CinematicBGMEngine.java
├── database/                    # Reference SQL schema
├── bin/                         # Startup scripts
├── pom.xml
└── src/
    ├── main/
        └── java/com/cinematic/bgm/
            ├── audio/           # SoundFont 2.04 wavetable synthesizer, Reverb, LAME MP3 encoder
            ├── config/          # Spring Security configuration
            ├── controller/      # REST API controllers (Auth, Engine, Director, Composition, Audio)
            ├── director/        # RuleBasedCreativeDirector + SemanticSceneAnalyzer + SPI
            ├── dto/             # Backward-compatible request/response records
            ├── engine/          # CinematicEngineCore, MotifSentenceEngine, OrchestrationIntelligenceEngine, CompositionIdentityAnalyzer
            ├── entity/          # JPA entities (User, Composition, UsedFingerprint)
            ├── exception/       # Global API error handler
            ├── repository/      # Spring Data JPA repositories
            ├── security/        # HS256 JWT validation & filter
            └── service/         # Auth, Composition, Comparison/Refinement, AudioRenderJobService
    │   └── resources/
    │       ├── application.properties
    │       └── static/          # Frontend (HTML, CSS, JS)
    └── test/                    # JUnit 5 tests (engine + API)
```
