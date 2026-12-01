const http = require("node:http");
const https = require("node:https");
const crypto = require("node:crypto");

const PORT = parseInt(process.env.PORT || "8080", 10);
const FIREBASE_PROJECT_ID = process.env.FIREBASE_PROJECT_ID || "gen-lang-client-0865435377";
const ALLOW_TEST_AUTH = process.env.ALLOW_TEST_AUTH === "true" && process.env.NODE_ENV !== "production";
const DIVINE_DURATION_MS = 3000;
const EVIL_DURATION_MS = 3000;
const NAMPAN_MBG_DURATION_MS = 2000;
const RESPAWN_DELAY_MS = 2500;
const MAX_SAFE_SCORE = Number.MAX_SAFE_INTEGER;
const MAX_FRAME_BYTES = 65536;
const MAX_PLAYERS_PER_ROOM = 16;
const MAX_BOTS_PER_ROOM = 20;
const TEAM_BASED_MODES = new Set(["TEAM_BATTLE", "COOP_SURVIVAL", "BOSS_RAID", "CAPTURE_THE_CORE"]);

const GOOGLE_CERTS_URL =
  "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com";

let cachedCerts = {};
let certsExpiresAt = 0;

function fetchGoogleCerts() {
  const now = Date.now();
  if (now < certsExpiresAt && Object.keys(cachedCerts).length > 0) {
    return Promise.resolve(cachedCerts);
  }
  return new Promise((resolve, reject) => {
    https
      .get(GOOGLE_CERTS_URL, (res) => {
        if (res.statusCode !== 200) {
          res.resume();
          reject(new Error(`Google certs HTTP ${res.statusCode}`));
          return;
        }
        let body = "";
        res.on("data", (chunk) => {
          body += chunk;
        });
        res.on("end", () => {
          try {
            const parsed = JSON.parse(body);
            const cacheControl = String(res.headers["cache-control"] || "");
            const match = cacheControl.match(/max-age=(\d+)/);
            const maxAgeSec = match ? parseInt(match[1], 10) : 3600;
            cachedCerts = parsed;
            certsExpiresAt = Date.now() + maxAgeSec * 1000;
            resolve(cachedCerts);
          } catch (err) {
            reject(err);
          }
        });
      })
      .on("error", reject);
  });
}

function decodeBase64Url(str) {
  const padded = str.replace(/-/g, "+").replace(/_/g, "/");
  const padLen = (4 - (padded.length % 4)) % 4;
  return Buffer.from(padded + "=".repeat(padLen), "base64");
}

/**
 * Cryptographically verifies a Firebase Auth ID Token (RS256 JWT) against Google's X.509 certs.
 * Only when ALLOW_TEST_AUTH=true (outside Cloud Run) may unit/integration tests pass "TEST_TOKEN:<uid>".
 */
async function verifyFirebaseIdToken(idToken, expectedUid = "") {
  if (!idToken || typeof idToken !== "string") {
    return { valid: false, reason: "MISSING_TOKEN" };
  }

  if (ALLOW_TEST_AUTH && idToken.startsWith("TEST_TOKEN:")) {
    const testUid = idToken.slice("TEST_TOKEN:".length).trim();
    if (!testUid) return { valid: false, reason: "INVALID_TEST_UID" };
    if (expectedUid && expectedUid !== testUid) return { valid: false, reason: "UID_MISMATCH" };
    return { valid: true, uid: testUid };
  }

  const parts = idToken.split(".");
  if (parts.length !== 3) {
    return { valid: false, reason: "MALFORMED_JWT" };
  }

  try {
    const header = JSON.parse(decodeBase64Url(parts[0]).toString("utf8"));
    const payload = JSON.parse(decodeBase64Url(parts[1]).toString("utf8"));
    const signature = decodeBase64Url(parts[2]);

    if (header.alg !== "RS256" || !header.kid) {
      return { valid: false, reason: "INVALID_JWT_HEADER" };
    }

    const nowSec = Math.floor(Date.now() / 1000);
    if (typeof payload.exp !== "number" || payload.exp <= nowSec) {
      return { valid: false, reason: "TOKEN_EXPIRED" };
    }
    if (typeof payload.iat !== "number" || payload.iat > nowSec + 300) {
      return { valid: false, reason: "TOKEN_FUTURE_IAT" };
    }
    if (payload.aud !== FIREBASE_PROJECT_ID) {
      return { valid: false, reason: "INVALID_AUDIENCE" };
    }
    if (payload.iss !== `https://securetoken.google.com/${FIREBASE_PROJECT_ID}`) {
      return { valid: false, reason: "INVALID_ISSUER" };
    }
    if (!payload.sub || typeof payload.sub !== "string" || payload.sub.length > 128) {
      return { valid: false, reason: "INVALID_SUBJECT" };
    }
    if (expectedUid && expectedUid !== payload.sub) {
      return { valid: false, reason: "UID_MISMATCH" };
    }

    const certs = await fetchGoogleCerts();
    const certPem = certs[header.kid];
    if (!certPem) {
      return { valid: false, reason: "UNKNOWN_KEY_ID" };
    }

    const verifier = crypto.createVerify("RSA-SHA256");
    verifier.update(`${parts[0]}.${parts[1]}`);
    verifier.end();
    const ok = verifier.verify(certPem, signature);
    if (!ok) {
      return { valid: false, reason: "INVALID_SIGNATURE" };
    }

    return {
      valid: true,
      uid: payload.sub,
      name: typeof payload.name === "string" ? payload.name : "",
    };
  } catch {
    return { valid: false, reason: "JWT_VERIFICATION_ERROR" };
  }
}

function finiteNum(value, fallback, min = -100000, max = 100000) {
  const n = Number(value);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, n));
}

/**
 * Authoritative room state map: roomCode -> RoomState
 */
const rooms = new Map();

function getOrCreateRoom(roomCode) {
  const safeCode = String(roomCode || "DEFAULT")
    .trim()
    .toUpperCase()
    .replace(/[^A-Z0-9_-]/g, "")
    .slice(0, 12) || "DEFAULT";

  let room = rooms.get(safeCode);
  if (!room) {
    room = {
      roomCode: safeCode,
      hostUserId: null,
      modeId: "DEATHMATCH",
      teamBased: false,
      maxPlayers: 8,
      teamAssignments: new Map(), // uid -> server-assigned or player-selected team (0..4)
      players: new Map(), // verified human uid -> PlayerState (isHuman: true)
      bots: new Map(), // botId -> BotState (isHuman: false)
      activeEvilBossId: null,
      evilExpiresAt: 0,
      collectedItemIds: new Set(),
      sockets: new Set(),
      createdAt: Date.now(),
    };
    rooms.set(safeCode, room);
  }
  return room;
}

function evictRandomBotFromRoom(room) {
  if (!room || room.bots.size === 0) return null;
  const botIds = Array.from(room.bots.keys());
  const randomBotId = botIds[Math.floor(Math.random() * botIds.length)];
  room.bots.delete(randomBotId);
  return randomBotId;
}

function resolvePlayerTeam(room, uid, msg = {}, existing = null) {
  if (room.teamAssignments && room.teamAssignments.has(uid)) {
    return { team: room.teamAssignments.get(uid), source: "SERVER" };
  }
  if (msg.serverTeam !== undefined && msg.serverTeam !== null && Number.isInteger(Number(msg.serverTeam))) {
    const t = finiteNum(msg.serverTeam, 0, 0, 4);
    if (room.teamAssignments) room.teamAssignments.set(uid, t);
    return { team: t, source: "SERVER" };
  }
  const explicitTeam =
    msg.preferredTeam !== undefined && msg.preferredTeam !== null && Number.isInteger(Number(msg.preferredTeam))
      ? Number(msg.preferredTeam)
      : msg.team !== undefined && msg.team !== null && Number.isInteger(Number(msg.team))
        ? Number(msg.team)
        : null;
  if (explicitTeam !== null && explicitTeam >= 0) {
    const t = finiteNum(explicitTeam, 0, 0, 4);
    if (room.teamAssignments) room.teamAssignments.set(uid, t);
    return { team: t, source: "PLAYER" };
  }
  if (existing && Number.isInteger(existing.team)) {
    return { team: existing.team, source: "SERVER" };
  }
  if (room.teamBased) {
    if (room.modeId === "COOP_SURVIVAL" || room.modeId === "BOSS_RAID") {
      return { team: 1, source: "SERVER" };
    }
    let team1Count = 0;
    let team2Count = 0;
    for (const p of room.players.values()) {
      if (p.team === 1) team1Count++;
      else if (p.team === 2) team2Count++;
    }
    const balancedTeam = team1Count <= team2Count ? 1 : 2;
    return { team: balancedTeam, source: "SERVER" };
  }
  return { team: 0, source: "DEFAULT" };
}

function findEntity(room, entityId) {
  return room.players.get(entityId) || room.bots.get(entityId) || null;
}

function validatePickupRequest(room, msg, now = Date.now(), authenticatedUserId = null) {
  const requestedId = String(msg.userId || "");
  const effectiveUid = authenticatedUserId || requestedId;

  // Reject any attempt by a bot or an impersonated bot ID to claim legendary drops
  const targetIsBotId = requestedId.startsWith("bot_") || requestedId.startsWith("wave_bot_") || room.bots.has(requestedId);
  const player = room.players.get(effectiveUid);
  const isHuman = !targetIsBotId && Boolean(player && player.isHuman) && Boolean(msg.isHuman !== false);
  const itemType = String(msg.itemType || "");

  if (!isHuman && (itemType === "DIVINE_DROP" || itemType === "EVIL_DROP")) {
    return { allowed: false, reason: "BOT_FORBIDDEN_LEGENDARY_DROP" };
  }

  if (targetIsBotId) {
    // Bots can collect regular items & Nampan MBG (turns into Badak Target for 2s), never Divine/Evil
    const bot = room.bots.get(requestedId);
    if (!bot) return { allowed: false, reason: "UNKNOWN_BOT" };
    if (itemType === "NAMPAN_MBG") {
      bot.badakExpiresAt = now + NAMPAN_MBG_DURATION_MS;
      return {
        allowed: true,
        event: {
          type: "nampan_mbg_activated",
          userId: bot.userId,
          isHuman: false,
          durationMs: NAMPAN_MBG_DURATION_MS,
        },
      };
    }
    return { allowed: true, event: null };
  }

  if (!player) {
    return { allowed: false, reason: "UNKNOWN_PLAYER" };
  }

  if (authenticatedUserId && requestedId && requestedId !== authenticatedUserId) {
    return { allowed: false, reason: "IMPERSONATION_REJECTED" };
  }

  const itemId = Number(msg.itemId);
  if (Number.isFinite(itemId) && itemId > 0) {
    if (room.collectedItemIds.has(itemId)) {
      return { allowed: false, reason: "ITEM_ALREADY_COLLECTED" };
    }
    room.collectedItemIds.add(itemId);
    if (room.collectedItemIds.size > 500) {
      const oldest = room.collectedItemIds.values().next().value;
      room.collectedItemIds.delete(oldest);
    }
  }

  if (itemType === "NAMPAN_MBG") {
    player.nampanExpiresAt = now + NAMPAN_MBG_DURATION_MS;
    return {
      allowed: true,
      event: {
        type: "nampan_mbg_activated",
        userId: player.userId,
        isHuman: true,
        durationMs: NAMPAN_MBG_DURATION_MS,
      },
    };
  }

  if (itemType === "DIVINE_DROP") {
    player.divineExpiresAt = now + DIVINE_DURATION_MS;
    return {
      allowed: true,
      event: {
        type: "divine_granted",
        userId: player.userId,
        callsign: player.callsign,
        itemId: Number.isFinite(itemId) ? itemId : 0,
        durationMs: DIVINE_DURATION_MS,
        expiresAt: player.divineExpiresAt,
      },
    };
  }

  if (itemType === "EVIL_DROP") {
    player.evilBossExpiresAt = now + EVIL_DURATION_MS;
    player.savedPreBossHp = player.hp;
    player.savedPreBossArmor = player.armor;
    player.maxHp = Math.round(player.baseMaxHp * 2.5);
    player.hp = player.maxHp;
    player.maxArmor = Math.round(player.baseMaxArmor * 2.5);
    player.armor = player.maxArmor;
    room.activeEvilBossId = player.userId;
    room.evilExpiresAt = player.evilBossExpiresAt;
    return {
      allowed: true,
      event: {
        type: "evil_boss_started",
        bossUserId: player.userId,
        callsign: player.callsign,
        itemId: Number.isFinite(itemId) ? itemId : 0,
        durationMs: EVIL_DURATION_MS,
        expiresAt: player.evilBossExpiresAt,
      },
    };
  }

  return {
    allowed: true,
    event: Number.isFinite(itemId) && itemId > 0
      ? { type: "item_collected", itemId, collectorId: player.userId, itemType }
      : null,
  };
}

function validateDamageClaim(room, msg, now = Date.now(), authenticatedUserId = null) {
  const attackerId = String(msg.attackerId || authenticatedUserId || "");
  const targetId = String(msg.targetId || "");
  const attacker = findEntity(room, attackerId);
  const target = findEntity(room, targetId);

  if (!attacker || !target || !target.alive || attackerId === targetId) {
    return { applied: false };
  }

  // Only allow humans to submit damage claims for themselves (or host for room bots)
  if (authenticatedUserId) {
    const isSelfClaim = attackerId === authenticatedUserId;
    const isHostBotClaim =
      room.hostUserId === authenticatedUserId &&
      (attackerId.startsWith("bot_") || attackerId.startsWith("wave_bot_"));
    if (!isSelfClaim && !isHostBotClaim) {
      return { applied: false };
    }
  }

  let dmg = finiteNum(msg.damage, 0, 0, 250);
  if (target.shieldActive) {
    dmg *= 0.25;
  }

  let nextArmor = Number(target.armor) || 0;
  let nextHp = Number(target.hp) || 0;
  if (nextArmor > 0) {
    const absorbed = Math.min(nextArmor, dmg * 0.65);
    nextArmor -= absorbed;
    dmg -= absorbed;
  }
  nextHp = Math.max(0, nextHp - dmg);
  target.armor = nextArmor;
  target.hp = nextHp;

  if (target.hp <= 0) {
    target.alive = false;
    target.deaths = (target.deaths || 0) + 1;
    target.respawnAt = now + RESPAWN_DELAY_MS;
    attacker.kills = (attacker.kills || 0) + 1;
    const bounty = target.userId === room.activeEvilBossId || target.isBotBoss ? 750 : 150;
    attacker.score = Math.min(MAX_SAFE_SCORE, (attacker.score || 0) + bounty);

    // Clear EVIL boss state safely if boss was destroyed
    if (target.userId === room.activeEvilBossId) {
      target.evilBossExpiresAt = 0;
      target.maxHp = target.baseMaxHp || 130;
      target.maxArmor = target.baseMaxArmor || 80;
      room.activeEvilBossId = null;
      room.evilExpiresAt = 0;
    }
  }

  return {
    applied: true,
    attackerId: attacker.userId,
    targetId: target.userId,
    targetHp: target.hp,
    targetMaxHp: target.maxHp,
    targetArmor: target.armor,
    targetAlive: target.alive,
    attackerScore: attacker.score,
    attackerKills: attacker.kills,
    weaponType: String(msg.weaponType || "LASER").slice(0, 32),
    timestamp: now,
  };
}

function tickRoomTimers(room, now = Date.now()) {
  const events = [];
  for (const player of room.players.values()) {
    if (player.divineExpiresAt > 0 && now >= player.divineExpiresAt) {
      player.divineExpiresAt = 0;
      events.push({ type: "event_cleared", kind: "DIVINE", userId: player.userId });
    }
    if (player.evilBossExpiresAt > 0 && now >= player.evilBossExpiresAt) {
      player.evilBossExpiresAt = 0;
      player.maxHp = player.baseMaxHp || 130;
      player.maxArmor = player.baseMaxArmor || 80;
      player.hp = Math.min(player.maxHp, Math.max(1, player.savedPreBossHp || player.maxHp));
      player.armor = Math.min(player.maxArmor, Math.max(0, player.savedPreBossArmor || 0));
      if (room.activeEvilBossId === player.userId) {
        room.activeEvilBossId = null;
        room.evilExpiresAt = 0;
      }
      events.push({ type: "event_cleared", kind: "EVIL", userId: player.userId });
    }
    if (!player.alive && player.respawnAt > 0 && now >= player.respawnAt) {
      player.alive = true;
      player.respawnAt = 0;
      player.hp = player.baseMaxHp || 130;
      player.maxHp = player.baseMaxHp || 130;
      player.armor = player.baseMaxArmor || 80;
      player.maxArmor = player.baseMaxArmor || 80;
      events.push({
        type: "player_respawned",
        userId: player.userId,
        hp: player.hp,
        armor: player.armor,
      });
    }
  }
  return events;
}

function handleDisconnect(room, userId) {
  const player = room.players.get(userId);
  if (player && room.activeEvilBossId === userId) {
    player.evilBossExpiresAt = 0;
    player.maxHp = player.baseMaxHp || 130;
    player.maxArmor = player.baseMaxArmor || 80;
    room.activeEvilBossId = null;
    room.evilExpiresAt = 0;
  }
  if (player) {
    player.connected = false;
    player.disconnectedAt = Date.now();
  }
  if (room.hostUserId === userId) {
    const nextHost = Array.from(room.players.values()).find((p) => p.connected && p.userId !== userId);
    room.hostUserId = nextHost ? nextHost.userId : null;
  }
}

// RFC 6455 WebSocket Frame Helpers (Zero external npm deps)
function encodeWsTextFrame(str) {
  const payload = Buffer.from(str, "utf8");
  const len = payload.length;
  let header;
  if (len < 126) {
    header = Buffer.alloc(2);
    header[0] = 0x81;
    header[1] = len;
  } else if (len < 65536) {
    header = Buffer.alloc(4);
    header[0] = 0x81;
    header[1] = 126;
    header.writeUInt16BE(len, 2);
  } else {
    header = Buffer.alloc(10);
    header[0] = 0x81;
    header[1] = 127;
    header.writeBigUInt64BE(BigInt(len), 2);
  }
  return Buffer.concat([header, payload]);
}

function encodeWsPongFrame(payload) {
  const len = Math.min(payload.length, 125);
  const header = Buffer.alloc(2);
  header[0] = 0x8a;
  header[1] = len;
  return Buffer.concat([header, payload.subarray(0, len)]);
}

function decodeWsFrames(buffer) {
  const messages = [];
  let offset = 0;
  while (offset + 2 <= buffer.length) {
    const firstByte = buffer[offset];
    const opcode = firstByte & 0x0f;
    const secondByte = buffer[offset + 1];
    const masked = (secondByte & 0x80) !== 0;
    let payloadLen = secondByte & 0x7f;
    let cursor = offset + 2;

    if (payloadLen === 126) {
      if (cursor + 2 > buffer.length) break;
      payloadLen = buffer.readUInt16BE(cursor);
      cursor += 2;
    } else if (payloadLen === 127) {
      if (cursor + 8 > buffer.length) break;
      payloadLen = Number(buffer.readBigUInt64BE(cursor));
      cursor += 8;
    }

    if (payloadLen > MAX_FRAME_BYTES) {
      return { messages: [{ close: true, reason: "FRAME_TOO_LARGE" }], remaining: Buffer.alloc(0) };
    }

    const maskLen = masked ? 4 : 0;
    if (cursor + maskLen + payloadLen > buffer.length) break;

    let maskKey = null;
    if (masked) {
      maskKey = buffer.subarray(cursor, cursor + 4);
      cursor += 4;
    }

    const payload = Buffer.from(buffer.subarray(cursor, cursor + payloadLen));
    if (masked && maskKey) {
      for (let i = 0; i < payload.length; i++) {
        payload[i] ^= maskKey[i % 4];
      }
    }
    offset = cursor + payloadLen;
    if (opcode === 0x08) {
      messages.push({ close: true });
    } else if (opcode === 0x09) {
      messages.push({ ping: payload });
    } else if (opcode === 0x01) {
      messages.push({ text: payload.toString("utf8") });
    }
  }
  return { messages, remaining: buffer.subarray(offset) };
}

function broadcast(room, obj, excludeSocket = null) {
  const frame = encodeWsTextFrame(JSON.stringify(obj));
  for (const sock of room.sockets) {
    if (sock !== excludeSocket && !sock.destroyed && sock.writable) {
      sock.write(frame);
    }
  }
}

function buildSnapshotPayload(room, now = Date.now()) {
  const players = Array.from(room.players.values()).map((p) => ({
    userId: p.userId,
    callsign: p.callsign,
    aircraftId: p.aircraftId,
    isHuman: true,
    connected: Boolean(p.connected),
    x: p.x,
    y: p.y,
    vx: p.vx,
    vy: p.vy,
    headingDeg: p.headingDeg,
    hp: p.hp,
    maxHp: p.maxHp,
    armor: p.armor,
    score: p.score,
    kills: p.kills,
    deaths: p.deaths || 0,
    alive: p.alive,
    shieldActive: Boolean(p.shieldActive),
    boostActive: Boolean(p.boostActive),
    nampanSuperShotRemainingMs: Math.max(0, (p.nampanExpiresAt || 0) - now),
    divineRemainingMs: Math.max(0, p.divineExpiresAt - now),
    evilBossRemainingMs: Math.max(0, p.evilBossExpiresAt - now),
    transformForm: p.transformForm,
    team: p.team,
  }));

  const bots = Array.from(room.bots.values()).map((b) => ({
    userId: b.userId,
    callsign: b.callsign,
    aircraftId: b.aircraftId,
    isHuman: false,
    isBotBoss: Boolean(b.isBotBoss),
    x: b.x,
    y: b.y,
    vx: b.vx,
    vy: b.vy,
    headingDeg: b.headingDeg,
    hp: b.hp,
    maxHp: b.maxHp,
    armor: b.armor,
    score: b.score || 0,
    kills: b.kills || 0,
    alive: b.alive,
    badakTransformRemainingMs: Math.max(0, (b.badakExpiresAt || 0) - now),
    transformForm: b.transformForm || "NONE",
    team: b.team || 0,
  }));

  return {
    type: "state_snapshot",
    serverTimeMs: now,
    roomCode: room.roomCode,
    hostUserId: room.hostUserId,
    activeEvilBossId: room.activeEvilBossId,
    evilRemainingMs: room.activeEvilBossId ? Math.max(0, room.evilExpiresAt - now) : 0,
    players,
    bots,
  };
}

function createServer() {
  const startTimeMs = Date.now();
  const server = http.createServer((req, res) => {
    const reqPath = (req.url || "/").split("?")[0];
    if (reqPath === "/health") {
      let connections = 0;
      for (const r of rooms.values()) connections += r.sockets.size;
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(
        JSON.stringify({
          status: "ok",
          service: "skyshift-arena-iii",
          firebaseProjectId: FIREBASE_PROJECT_ID,
          rooms: rooms.size,
          connections,
          uptimeSec: Math.floor((Date.now() - startTimeMs) / 1000),
        })
      );
      return;
    }
    if (reqPath === "/config") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(
        JSON.stringify({
          wsPath: "/ws",
          firebaseProjectId: FIREBASE_PROJECT_ID,
          protocolVersion: 3,
          authRequired: true,
        })
      );
      return;
    }
    res.writeHead(200, { "Content-Type": "text/plain" });
    res.end("SkyShift Arena III Authoritative WebSocket Server");
  });

  server.on("upgrade", (req, socket) => {
    const reqPath = (req.url || "/").split("?")[0];
    if (reqPath !== "/" && reqPath !== "/ws") {
      socket.write("HTTP/1.1 404 Not Found\r\n\r\n");
      socket.destroy();
      return;
    }

    const key = req.headers["sec-websocket-key"];
    if (!key) {
      socket.destroy();
      return;
    }

    const authHeader = String(req.headers["authorization"] || "");
    const headerToken = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";

    const accept = crypto
      .createHash("sha1")
      .update(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")
      .digest("base64");

    socket.write(
      "HTTP/1.1 101 Switching Protocols\r\n" +
        "Upgrade: websocket\r\n" +
        "Connection: Upgrade\r\n" +
        `Sec-WebSocket-Accept: ${accept}\r\n\r\n`
    );

    let recvBuf = Buffer.alloc(0);
    let currentRoom = null;
    let currentUserId = null;
    let processingQueue = Promise.resolve();

    const handleJsonMessage = async (msg) => {
      const type = String(msg.type || "");
      const roomCode = String(msg.roomCode || (currentRoom ? currentRoom.roomCode : "DEFAULT"));

      if (type === "ping") {
        socket.write(encodeWsTextFrame(JSON.stringify({ type: "pong", serverTimeMs: Date.now() })));
        return;
      }

      if (type === "join") {
        const token = String(msg.idToken || headerToken || "");
        const verification = await verifyFirebaseIdToken(token, String(msg.userId || ""));
        if (!verification.valid) {
          socket.write(
            encodeWsTextFrame(
              JSON.stringify({ type: "auth_error", reason: verification.reason || "UNAUTHORIZED" })
            )
          );
          socket.end();
          return;
        }

        const room = getOrCreateRoom(roomCode);
        const uid = verification.uid;
        if (msg.maxPlayers !== undefined && (!room.hostUserId || room.hostUserId === uid || msg.isHost === true)) {
          room.maxPlayers = finiteNum(msg.maxPlayers, room.maxPlayers || 8, 2, MAX_PLAYERS_PER_ROOM);
        }

        // Allow human players to join anytime! If room slots are full and BOTs exist, randomly evict a BOT.
        let evictedBotId = null;
        if (!room.players.has(uid)) {
          const roomCap = room.maxPlayers || MAX_PLAYERS_PER_ROOM;
          while (room.players.size + room.bots.size >= roomCap && room.bots.size > 0) {
            evictedBotId = evictRandomBotFromRoom(room);
          }
          if (room.players.size >= MAX_PLAYERS_PER_ROOM) {
            socket.write(encodeWsTextFrame(JSON.stringify({ type: "join_rejected", reason: "ROOM_FULL" })));
            socket.end();
            return;
          }
        }

        currentRoom = room;
        currentUserId = uid;
        room.sockets.add(socket);

        if (!room.hostUserId || msg.isHost === true) {
          if (!room.hostUserId) room.hostUserId = uid;
        }
        if (msg.modeId) {
          room.modeId = String(msg.modeId).trim().toUpperCase().slice(0, 40);
        }
        if (typeof msg.teamBased === "boolean") {
          room.teamBased = msg.teamBased || TEAM_BASED_MODES.has(room.modeId);
        } else if (TEAM_BASED_MODES.has(room.modeId)) {
          room.teamBased = true;
        }

        const existing = room.players.get(uid);
        const reconnected = Boolean(existing && existing.connected === false);
        const baseHp = finiteNum(msg.maxHp, existing ? existing.baseMaxHp : 130, 50, 5000);
        const baseArmor = finiteNum(msg.maxArmor, existing ? existing.baseMaxArmor : 80, 0, 5000);
        const resolvedTeam = resolvePlayerTeam(room, uid, msg, existing);

        const playerState = {
          userId: uid,
          callsign: String(msg.callsign || verification.name || (existing ? existing.callsign : "Pilot")).slice(0, 24),
          aircraftId: String(msg.aircraftId || (existing ? existing.aircraftId : "GUNDAM_STRIKER")).slice(0, 40),
          // STRICT SERVER AUTHORITATIVE FLAG: every authenticated WS connection is a human pilot
          isHuman: true,
          x: existing ? existing.x : finiteNum(msg.x, 1600, 0, 10000),
          y: existing ? existing.y : finiteNum(msg.y, 1600, 0, 10000),
          vx: 0,
          vy: 0,
          headingDeg: existing ? existing.headingDeg : 0,
          hp: existing ? existing.hp : baseHp,
          maxHp: existing ? existing.maxHp : baseHp,
          baseMaxHp: baseHp,
          armor: existing ? existing.armor : baseArmor,
          maxArmor: existing ? existing.maxArmor : baseArmor,
          baseMaxArmor: baseArmor,
          score: existing ? existing.score : 0,
          kills: existing ? existing.kills : 0,
          deaths: existing ? existing.deaths : 0,
          alive: existing ? existing.alive : true,
          shieldActive: false,
          boostActive: false,
          nampanExpiresAt: existing ? existing.nampanExpiresAt || 0 : 0,
          divineExpiresAt: existing ? existing.divineExpiresAt : 0,
          evilBossExpiresAt: existing ? existing.evilBossExpiresAt : 0,
          savedPreBossHp: existing ? existing.savedPreBossHp : baseHp,
          savedPreBossArmor: existing ? existing.savedPreBossArmor : baseArmor,
          respawnAt: existing ? existing.respawnAt : 0,
          transformForm: existing ? existing.transformForm : "NONE",
          team: resolvedTeam.team,
          connected: true,
          disconnectedAt: 0,
        };
        room.players.set(uid, playerState);

        if (evictedBotId) {
          broadcast(room, { type: "bot_evicted", botId: evictedBotId, joinedUserId: uid });
        }

        socket.write(
          encodeWsTextFrame(
            JSON.stringify({
              type: reconnected ? "reconnect_restored" : "joined_ack",
              roomCode: room.roomCode,
              userId: uid,
              hostUserId: room.hostUserId,
              isHost: room.hostUserId === uid,
              assignedTeam: playerState.team,
              teamSource: resolvedTeam.source,
              evictedBotId,
              player: {
                userId: playerState.userId,
                score: playerState.score,
                kills: playerState.kills,
                hp: playerState.hp,
                armor: playerState.armor,
                alive: playerState.alive,
                team: playerState.team,
              },
              snapshot: buildSnapshotPayload(room),
            })
          )
        );
        broadcast(room, { type: "player_joined", userId: uid, callsign: playerState.callsign, team: playerState.team }, socket);
        return;
      }

      // All gameplay packets require an authenticated joined session
      if (!currentRoom || !currentUserId) {
        socket.write(encodeWsTextFrame(JSON.stringify({ type: "auth_error", reason: "JOIN_REQUIRED" })));
        return;
      }

      if (type === "telemetry") {
        const p = currentRoom.players.get(currentUserId);
        if (p) {
          p.x = finiteNum(msg.x, p.x, 0, 12000);
          p.y = finiteNum(msg.y, p.y, 0, 12000);
          p.vx = finiteNum(msg.vx, 0, -4000, 4000);
          p.vy = finiteNum(msg.vy, 0, -4000, 4000);
          p.headingDeg = finiteNum(msg.headingDeg, 0, -360, 720);
          p.shieldActive = Boolean(msg.shieldActive);
          p.boostActive = Boolean(msg.boostActive);
          p.transformForm = String(msg.transformForm || "NONE").slice(0, 32);
        }
      } else if (type === "fire_weapon") {
        const rawOwnerId = String(msg.ownerId || "");
        const ownerId =
          (rawOwnerId.startsWith("bot_") || rawOwnerId.startsWith("wave_bot_")) &&
          currentRoom.hostUserId === currentUserId
            ? rawOwnerId
            : currentUserId;
        const owner = findEntity(currentRoom, ownerId);
        if (!owner || !owner.alive) return;

        broadcast(
          currentRoom,
          {
            type: "remote_fire",
            ownerId,
            ownerTeam: owner.team || 0,
            weaponType: String(msg.weaponType || "LASER").slice(0, 32),
            x: finiteNum(msg.x, owner.x, 0, 12000),
            y: finiteNum(msg.y, owner.y, 0, 12000),
            vx: finiteNum(msg.vx, 0, -5000, 5000),
            vy: finiteNum(msg.vy, 0, -5000, 5000),
            headingDeg: finiteNum(msg.headingDeg, owner.headingDeg, -360, 720),
            damage: finiteNum(msg.damage, 15, 0, 250),
            targetId: msg.targetId ? String(msg.targetId).slice(0, 64) : null,
            isMissile: Boolean(msg.isMissile),
            isSpecial: Boolean(msg.isSpecial),
          },
          socket
        );
      } else if (type === "bot_snapshot") {
        // Only the room host publishes authoritative bot positions; server enforces isHuman = false
        if (currentRoom.hostUserId !== currentUserId) return;
        const arr = Array.isArray(msg.bots) ? msg.bots.slice(0, MAX_BOTS_PER_ROOM) : [];
        const nextBots = new Map();
        for (const b of arr) {
          const bid = String(b.id || "");
          if (!bid.startsWith("bot_") && !bid.startsWith("wave_bot_")) continue;
          const prev = currentRoom.bots.get(bid);
          nextBots.set(bid, {
            userId: bid,
            callsign: String(b.callsign || "Bot").slice(0, 24),
            aircraftId: String(b.aircraftId || "ROMULAN_NIGHTMARE").slice(0, 40),
            isHuman: false,
            isBotBoss: Boolean(b.isBotBoss),
            x: finiteNum(b.x, 1600, 0, 12000),
            y: finiteNum(b.y, 1600, 0, 12000),
            vx: finiteNum(b.vx, 0, -4000, 4000),
            vy: finiteNum(b.vy, 0, -4000, 4000),
            headingDeg: finiteNum(b.headingDeg, 0, -360, 720),
            hp: prev ? prev.hp : finiteNum(b.hp, 120, 0, 5000),
            maxHp: finiteNum(b.maxHp, 120, 1, 5000),
            baseMaxHp: finiteNum(b.maxHp, 120, 1, 5000),
            armor: prev ? prev.armor : finiteNum(b.armor, 60, 0, 5000),
            baseMaxArmor: finiteNum(b.armor, 60, 0, 5000),
            score: prev ? prev.score : 0,
            kills: prev ? prev.kills : 0,
            alive: Boolean(b.alive),
            transformForm: String(b.transformForm || "NONE").slice(0, 32),
            team: finiteNum(b.team, 0, 0, 4),
          });
        }
        currentRoom.bots = nextBots;
      } else if (type === "select_team") {
        // Any authenticated player can choose or switch their own team anytime
        const nextTeam = finiteNum(msg.team, 0, 0, 4);
        currentRoom.teamAssignments.set(currentUserId, nextTeam);
        const selfPlayer = currentRoom.players.get(currentUserId);
        if (selfPlayer) {
          selfPlayer.team = nextTeam;
        }
        broadcast(currentRoom, {
          type: "team_assigned",
          userId: currentUserId,
          team: nextTeam,
          teamSource: "PLAYER",
        });
      } else if (type === "assign_team") {
        // Host / server team assignment override
        if (currentRoom.hostUserId !== currentUserId) return;
        const targetUid = String(msg.targetUserId || "");
        if (!targetUid) return;
        const nextTeam = finiteNum(msg.team, 0, 0, 4);
        currentRoom.teamAssignments.set(targetUid, nextTeam);
        const targetPlayer = currentRoom.players.get(targetUid);
        if (targetPlayer) {
          targetPlayer.team = nextTeam;
        }
        broadcast(currentRoom, {
          type: "team_assigned",
          userId: targetUid,
          team: nextTeam,
          teamSource: "SERVER",
        });
      } else if (type === "item_spawn") {
        if (currentRoom.hostUserId !== currentUserId) return;
        broadcast(
          currentRoom,
          {
            type: "item_spawned",
            itemId: finiteNum(msg.itemId, Date.now(), 1, 9e15),
            itemType: String(msg.itemType || "HEALTH_REPAIR").slice(0, 40),
            x: finiteNum(msg.x, 1600, 0, 12000),
            y: finiteNum(msg.y, 1600, 0, 12000),
          },
          socket
        );
      } else if (type === "pickup_request") {
        const res = validatePickupRequest(currentRoom, msg, Date.now(), currentUserId);
        if (!res.allowed) {
          socket.write(encodeWsTextFrame(JSON.stringify({ type: "pickup_rejected", reason: res.reason })));
        } else if (res.event) {
          broadcast(currentRoom, res.event);
        }
      } else if (type === "damage_claim") {
        const dmgRes = validateDamageClaim(currentRoom, msg, Date.now(), currentUserId);
        if (dmgRes.applied) {
          broadcast(currentRoom, { type: "damage_validated", ...dmgRes });
        }
      }
    };

    socket.on("data", (chunk) => {
      recvBuf = Buffer.concat([recvBuf, chunk]);
      if (recvBuf.length > MAX_FRAME_BYTES * 2) {
        socket.destroy();
        return;
      }
      const { messages, remaining } = decodeWsFrames(recvBuf);
      recvBuf = remaining;
      for (const m of messages) {
        if (m.close) {
          socket.end();
          continue;
        }
        if (m.ping) {
          socket.write(encodeWsPongFrame(m.ping));
          continue;
        }
        try {
          const msg = JSON.parse(m.text);
          processingQueue = processingQueue.then(() => handleJsonMessage(msg)).catch(() => {});
        } catch {
          // Ignore malformed JSON frame safely
        }
      }
    });

    socket.on("close", () => {
      if (currentRoom) {
        currentRoom.sockets.delete(socket);
        if (currentUserId) {
          handleDisconnect(currentRoom, currentUserId);
          broadcast(currentRoom, {
            type: "event_cleared",
            kind: "DISCONNECT",
            userId: currentUserId,
            hostUserId: currentRoom.hostUserId,
          });
        }
      }
    });

    socket.on("error", () => {
      if (currentRoom) currentRoom.sockets.delete(socket);
    });
  });

  // 20Hz Authoritative Snapshot & Event Timer Loop
  const timer = setInterval(() => {
    const now = Date.now();
    for (const [code, room] of rooms.entries()) {
      const events = tickRoomTimers(room, now);
      for (const ev of events) broadcast(room, ev);

      if (room.sockets.size > 0) {
        broadcast(room, buildSnapshotPayload(room, now));
      } else if (now - room.createdAt > 15 * 60_000) {
        // Garbage-collect stale empty rooms after 15 minutes
        const anyConnected = Array.from(room.players.values()).some((p) => p.connected);
        if (!anyConnected) rooms.delete(code);
      }
    }
  }, 50);
  timer.unref();
  server.on("close", () => clearInterval(timer));

  return server;
}

if (require.main === module) {
  const server = createServer();
  server.listen(PORT, "0.0.0.0", () => {
    console.log(`SkyShift Arena III WebSocket Server listening on :${PORT} (project=${FIREBASE_PROJECT_ID})`);
  });

  const shutdown = () => {
    console.log("Shutting down SkyShift Arena III server gracefully...");
    server.close(() => process.exit(0));
    setTimeout(() => process.exit(0), 5000).unref();
  };
  process.on("SIGTERM", shutdown);
  process.on("SIGINT", shutdown);
}

module.exports = {
  getOrCreateRoom,
  evictRandomBotFromRoom,
  resolvePlayerTeam,
  validatePickupRequest,
  validateDamageClaim,
  tickRoomTimers,
  handleDisconnect,
  verifyFirebaseIdToken,
  createServer,
  encodeWsTextFrame,
  decodeWsFrames,
  DIVINE_DURATION_MS,
  EVIL_DURATION_MS,
  NAMPAN_MBG_DURATION_MS,
  MAX_BOTS_PER_ROOM,
};
