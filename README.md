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
| Composition Engine | Full CinematicBGMEngine algorithm: pitch pools, weighted melody generation, motif development (subtle/moderate/strong), mood-driven velocity, rhythm, and rest probabilities |
| 5 Instrument Tracks | Piano (Lead), Strings, Cello, Pad, Bass — all configurable |
| All Parameters | BPM (30–240), Mood (6 types), Bars (4–32), Motif (length 1–8, variation 0–2), Track toggles |
| MIDI Export | Multi-track Type-1 MIDI with correct tempo, program changes, all 5 tracks |
| MusicXML Export | Lead melody lead sheet (as in original engine) |
| Audio Playback | Tone.js with per-track synth voices, reverb, play/pause/resume/stop/loop/scrub |
| Mixer | Per-track volume, mute, solo controls |
| Piano Roll | Canvas-based 5-track visualization with playhead and tooltip |
| Note Table | Filterable by track and bar, shows pitch, MIDI number, timing, velocity |
| Theory View | Seed motif display, bar chord progressions |
| User Accounts | Register/login with JWT, stored in MySQL |
| Composition History | Full CRUD, all saved in MySQL with arrangement JSON |
| Fingerprint Deduplication | SHA-256 fingerprints persisted across sessions |
| Batch Generation | Generate 1–100 compositions in one request |
| Responsive UI | Cinematic dark theme, works on desktop and mobile |

## Quick Start

### 1. Prerequisites

- **JDK 17+** (portable JDK in `.tools/jdk-17` works automatically)
- **Maven 3.9+** (portable in `.tools/maven`)
- **MySQL 8+** running on `localhost:3306`

### 2. Database Setup

```sql
CREATE DATABASE IF NOT EXISTS cinematic_bgm;
CREATE USER IF NOT EXISTS 'root'@'localhost' IDENTIFIED BY 'root';
GRANT ALL ON cinematic_bgm.* TO 'root'@'localhost';
```

Hibernate will auto-create all tables on first startup.

### 3. Build & Run

```bat
cd cinematic-bgm-generator
bin\start.bat
```

Or manually:

```bat
set JAVA_HOME=.tools\jdk-17
.tools\maven\bin\mvn package -DskipTests
java -jar target\cinematic-bgm-generator-1.0.0.jar
```

### 4. Open Browser

Navigate to **http://localhost:8080**

### 5. Configuration

Override via environment variables:

| Variable | Default | Description |
|----------|---------|-------------|
| `SERVER_PORT` | 8080 | HTTP port |
| `DB_URL` | `jdbc:mysql://localhost:3306/cinematic_bgm?...` | JDBC URL |
| `DB_USERNAME` | root | MySQL username |
| `DB_PASSWORD` | root | MySQL password |
| `JWT_SECRET` | (built-in) | HMAC-SHA256 signing key |

## REST API

| Method | Endpoint | Auth | Description |
|--------|----------|------|-------------|
| GET | `/api/engine/metadata` | No | Engine capabilities, defaults, limits |
| POST | `/api/auth/register` | No | Create account |
| POST | `/api/auth/login` | No | Sign in |
| GET | `/api/auth/me` | Yes | Current user info |
| POST | `/api/compositions/generate` | Yes | Generate & save compositions |
| GET | `/api/compositions` | Yes | List user's history |
| GET | `/api/compositions/{id}` | Yes | Full composition detail |
| GET | `/api/compositions/{id}/midi` | Yes | Download MIDI file |
| GET | `/api/compositions/{id}/musicxml` | Yes | Download MusicXML file |
| DELETE | `/api/compositions/{id}` | Yes | Delete composition |

## Project Structure

```
cinematic-bgm-generator/
├── original/                    # Preserved original CinematicBGMEngine.java
├── database/                    # Reference SQL schema
├── bin/                         # Startup scripts
├── pom.xml
└── src/
    ├── main/
    │   ├── java/com/cinematic/bgm/
    │   │   ├── CinematicBgmApplication.java
    │   │   ├── engine/          # CinematicEngineCore (preserved algorithm)
    │   │   ├── entity/          # JPA entities (User, Composition, Fingerprint)
    │   │   ├── repository/      # Spring Data JPA repos
    │   │   ├── dto/             # Request/response records
    │   │   ├── service/         # Business logic
    │   │   ├── controller/      # REST controllers
    │   │   ├── security/        # JWT auth, filter, config
    │   │   ├── config/          # Spring Security config
    │   │   └── exception/       # Global error handling
    │   └── resources/
    │       ├── application.properties
    │       └── static/          # Frontend (HTML, CSS, JS)
    └── test/                    # JUnit 5 tests (engine + API)
```
