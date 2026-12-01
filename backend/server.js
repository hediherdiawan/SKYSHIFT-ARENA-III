const http = require("node:http");
const crypto = require("node:crypto");

const PORT = parseInt(process.env.PORT || "8080", 10);
const DIVINE_DURATION_MS = 3000;
const EVIL_DURATION_MS = 3000;
const MAX_SAFE_SCORE = Number.MAX_SAFE_INTEGER;

/**
 * Authoritative room state map: roomCode -> RoomState
 */
const rooms = new Map();

function getOrCreateRoom(roomCode) {
  let room = rooms.get(roomCode);
  if (!room) {
    room = {
      roomCode,
      players: new Map(), // userId -> PlayerState
      activeEvilBossId: null,
      evilExpiresAt: 0,
      sockets: new Set(),
    };
    rooms.set(roomCode, room);
  }
  return room;
}

function validatePickupRequest(room, msg, now = Date.now()) {
  const player = room.players.get(msg.userId);
  const isHuman = Boolean(msg.isHuman) && Boolean(player ? player.isHuman : msg.isHuman);
  const itemType = String(msg.itemType || "");

  // STRICT SERVER VALIDATION: Bots cannot pick up DIVINE_DROP or EVIL_DROP
  if (!isHuman && (itemType === "DIVINE_DROP" || itemType === "EVIL_DROP")) {
    return { allowed: false, reason: "BOT_FORBIDDEN_LEGENDARY_DROP" };
  }

  if (!player) {
    return { allowed: false, reason: "UNKNOWN_PLAYER" };
  }

  if (itemType === "DIVINE_DROP") {
    player.divineExpiresAt = now + DIVINE_DURATION_MS;
    return {
      allowed: true,
      event: {
        type: "divine_granted",
        userId: player.userId,
        durationMs: DIVINE_DURATION_MS,
        expiresAt: player.divineExpiresAt,
      },
    };
  }

  if (itemType === "EVIL_DROP") {
    player.evilBossExpiresAt = now + EVIL_DURATION_MS;
    room.activeEvilBossId = player.userId;
    room.evilExpiresAt = player.evilBossExpiresAt;
    return {
      allowed: true,
      event: {
        type: "evil_boss_started",
        bossUserId: player.userId,
        durationMs: EVIL_DURATION_MS,
        expiresAt: player.evilBossExpiresAt,
      },
    };
  }

  return { allowed: true, event: null };
}

function validateDamageClaim(room, msg, now = Date.now()) {
  const attacker = room.players.get(msg.attackerId);
  const target = room.players.get(msg.targetId);
  if (!attacker || !target || !target.alive) {
    return { applied: false };
  }
  const dmg = Math.max(0, Math.min(Number(msg.damage) || 0, 250));
  target.hp = Math.max(0, target.hp - dmg);
  if (target.hp <= 0) {
    target.alive = false;
    attacker.kills += 1;
    const bounty = target.userId === room.activeEvilBossId ? 750 : 150;
    attacker.score = Math.min(MAX_SAFE_SCORE, attacker.score + bounty);

    // Clear EVIL boss state safely if boss was destroyed
    if (target.userId === room.activeEvilBossId) {
      target.evilBossExpiresAt = 0;
      room.activeEvilBossId = null;
      room.evilExpiresAt = 0;
    }
  }
  return {
    applied: true,
    targetId: target.userId,
    targetHp: target.hp,
    targetAlive: target.alive,
    attackerScore: attacker.score,
    attackerKills: attacker.kills,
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
      if (room.activeEvilBossId === player.userId) {
        room.activeEvilBossId = null;
        room.evilExpiresAt = 0;
      }
      events.push({ type: "event_cleared", kind: "EVIL", userId: player.userId });
    }
  }
  return events;
}

function handleDisconnect(room, userId) {
  const player = room.players.get(userId);
  if (player && room.activeEvilBossId === userId) {
    player.evilBossExpiresAt = 0;
    room.activeEvilBossId = null;
    room.evilExpiresAt = 0;
  }
  if (player) {
    player.connected = false;
  }
}

// Minimal RFC 6455 WebSocket Frame Helpers (Zero external npm deps)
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
    } else if (opcode === 0x01) {
      messages.push({ text: payload.toString("utf8") });
    }
  }
  return { messages, remaining: buffer.subarray(offset) };
}

function broadcast(room, obj) {
  const frame = encodeWsTextFrame(JSON.stringify(obj));
  for (const sock of room.sockets) {
    if (!sock.destroyed && sock.writable) {
      sock.write(frame);
    }
  }
}

function createServer() {
  const server = http.createServer((req, res) => {
    if (req.url === "/health") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ status: "ok", rooms: rooms.size }));
      return;
    }
    res.writeHead(200, { "Content-Type": "text/plain" });
    res.end("SkyShift Arena III Authoritative WebSocket Server");
  });

  server.on("upgrade", (req, socket) => {
    const key = req.headers["sec-websocket-key"];
    if (!key) {
      socket.destroy();
      return;
    }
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

    socket.on("data", (chunk) => {
      recvBuf = Buffer.concat([recvBuf, chunk]);
      const { messages, remaining } = decodeWsFrames(recvBuf);
      recvBuf = remaining;
      for (const m of messages) {
        if (m.close) {
          socket.end();
          continue;
        }
        try {
          const msg = JSON.parse(m.text);
          const roomCode = String(msg.roomCode || "DEFAULT").slice(0, 12);
          const room = getOrCreateRoom(roomCode);

          if (msg.type === "join") {
            currentRoom = room;
            currentUserId = String(msg.userId || "");
            room.sockets.add(socket);
            const existing = room.players.get(currentUserId);
            room.players.set(currentUserId, {
              userId: currentUserId,
              callsign: String(msg.callsign || "Pilot").slice(0, 24),
              aircraftId: String(msg.aircraftId || "GUNDAM_STRIKER"),
              isHuman: Boolean(msg.isHuman),
              x: existing ? existing.x : 1600,
              y: existing ? existing.y : 1600,
              vx: 0,
              vy: 0,
              headingDeg: 0,
              hp: existing ? existing.hp : 130,
              maxHp: existing ? existing.maxHp : 130,
              armor: existing ? existing.armor : 80,
              score: existing ? existing.score : 0,
              kills: existing ? existing.kills : 0,
              alive: existing ? existing.alive : true,
              divineExpiresAt: 0,
              evilBossExpiresAt: 0,
              transformForm: "NONE",
              team: 0,
              connected: true,
            });
          } else if (msg.type === "telemetry" && currentRoom && currentUserId) {
            const p = currentRoom.players.get(currentUserId);
            if (p) {
              p.x = Number(msg.x) || p.x;
              p.y = Number(msg.y) || p.y;
              p.vx = Number(msg.vx) || 0;
              p.vy = Number(msg.vy) || 0;
              p.headingDeg = Number(msg.headingDeg) || 0;
              p.transformForm = String(msg.transformForm || "NONE");
            }
          } else if (msg.type === "pickup_request" && currentRoom) {
            const res = validatePickupRequest(currentRoom, msg);
            if (!res.allowed) {
              socket.write(encodeWsTextFrame(JSON.stringify({ type: "pickup_rejected", reason: res.reason })));
            } else if (res.event) {
              broadcast(currentRoom, res.event);
            }
          } else if (msg.type === "damage_claim" && currentRoom) {
            const dmgRes = validateDamageClaim(currentRoom, msg);
            if (dmgRes.applied) {
              broadcast(currentRoom, { type: "damage_validated", ...dmgRes });
            }
          }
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
          broadcast(currentRoom, { type: "event_cleared", kind: "DISCONNECT", userId: currentUserId });
        }
      }
    });
  });

  // 20Hz Authoritative Snapshot & Event Timer Loop
  const timer = setInterval(() => {
    const now = Date.now();
    for (const room of rooms.values()) {
      const events = tickRoomTimers(room, now);
      for (const ev of events) broadcast(room, ev);

      if (room.sockets.size > 0) {
        const players = Array.from(room.players.values()).map((p) => ({
          userId: p.userId,
          callsign: p.callsign,
          aircraftId: p.aircraftId,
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
          alive: p.alive,
          divineRemainingMs: Math.max(0, p.divineExpiresAt - now),
          evilBossRemainingMs: Math.max(0, p.evilBossExpiresAt - now),
          transformForm: p.transformForm,
          team: p.team,
        }));
        broadcast(room, { type: "state_snapshot", players });
      }
    }
  }, 50);
  timer.unref();

  return server;
}

if (require.main === module) {
  const server = createServer();
  server.listen(PORT, () => {
    console.log(`SkyShift Arena III WebSocket Server listening on :${PORT}`);
  });
}

module.exports = {
  getOrCreateRoom,
  validatePickupRequest,
  validateDamageClaim,
  tickRoomTimers,
  handleDisconnect,
  createServer,
  DIVINE_DURATION_MS,
  EVIL_DURATION_MS,
};
