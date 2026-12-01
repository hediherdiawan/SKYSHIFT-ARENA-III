# SKYSHIFT ARENA III
Realistic 2D Top-Down Multiplayer Air Combat for Android (Kotlin + Jetpack Compose + Firebase + WebSocket).

## Key Implemented Features
- **6 Authentic Top-Down Aircraft**: `GUNDAM STRIKER`, `ICE PHANTOM`, `MBG FLYING CAFETERIA`, `PINK CAT`, `ROMULAN NIGHTMARE`, `SKY PIRATE` (using original transparent PNG sprites in `app/src/main/res/drawable/aircraft_*.png`).
- **7 Procedural Normal-Shaded 2D Top-Down Arenas**: Mountain Warfare, Tropical Island, Neon Megacity, Volcanic Hell, Arctic Storm, Desert Warzone, Gravity Anomaly (multi-octave ridged heightmap, surface normals, directional sun shadows, parallax fog, bloom/glare, pooled particles).
- **Controls**: Dual virtual joysticks (360° move & aim), `FIRE`, `MISSILE`, `BOOST`, `SHIELD`, `SPECIAL`, `TRANSFORM`, `BARREL ROLL`, plus full keyboard support (`WASD`/Arrows, `Space`/`J`, `K`, `Shift`/`L`, `E`, `Q`, `R`, `B`).
- **Priority-Ordered Auto Controls**: `DIVINE (3,000ms) > AUTO EVADE (no weapons, still takes damage) > AUTO ROAM > AUTO AIM (0-100%) + AUTO SHOOT (0-100%) > MANUAL`.
- **14 Weapons & 3-Stage Damage**: Machine Gun, Laser, Plasma Cannon, Gatling, Rocket, Guided/Homing/Cluster Missiles, EMP, Nuclear Missile, Mega Laser, Orbital Strike, Black Hole, Lightning; Healthy/Damaged/Critical/Destroyed states + respawn.
- **Item Drops & Legendary 3,000ms Events**: 10 Regular, 8 Rare, 9 Anomaly Transformations, human-only `DIVINE DROP` (3,000ms super-AI) and human-only `EVIL DROP` (3,000ms Cosmic Boss targeted by all players & bots).
- **Dual-Locale Voice Director & Procedural Audio**: Native `en-US` and `id-ID` TTS announcements with per-aircraft profiles + synthesized offline SFX and dynamic music.
- **Firebase + Authoritative WebSocket Multiplayer**: Google Sign-In via Credential Manager, Cloud Firestore (`users`, `missions`, `matches`, `leaderboard`, `rooms`), hardened `firestore.rules`, and `backend/server.js` WebSocket server.

## Build Android APK
1. Ensure Java 11+ and Android SDK are configured.
2. Build debug APK:
   ```bash
   gradle :app:assembleDebug
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`.
3. Run unit & Robolectric tests:
   ```bash
   gradle :app:testDebugUnitTest
   ```

## Deploy Authoritative Multiplayer WebSocket Backend (Cloud Run)
```bash
cd backend
node --test server.test.js
gcloud run deploy skyshift-ws --source . --port 8080 --allow-unauthenticated
```
Enter the resulting `wss://<service-url>/ws` endpoint in **Settings** or **Multiplayer Room** setup.
