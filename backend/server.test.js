process.env.ALLOW_TEST_AUTH = "true";

const { test } = require("node:test");
const assert = require("node:assert/strict");
const net = require("node:net");
const crypto = require("node:crypto");
const {
  getOrCreateRoom,
  resolvePlayerTeam,
  validatePickupRequest,
  validateDamageClaim,
  tickRoomTimers,
  handleDisconnect,
  verifyFirebaseIdToken,
  createServer,
  decodeWsFrames,
  DIVINE_DURATION_MS,
  EVIL_DURATION_MS,
  MAX_BOTS_PER_ROOM,
} = require("./server");

function encodeClientMaskedTextFrame(str) {
  const payload = Buffer.from(str, "utf8");
  const mask = crypto.randomBytes(4);
  const len = payload.length;
  let header;
  if (len < 126) {
    header = Buffer.alloc(6);
    header[0] = 0x81;
    header[1] = 0x80 | len;
    mask.copy(header, 2);
  } else {
    header = Buffer.alloc(8);
    header[0] = 0x81;
    header[1] = 0x80 | 126;
    header.writeUInt16BE(len, 2);
    mask.copy(header, 4);
  }
  const masked = Buffer.alloc(len);
  for (let i = 0; i < len; i++) {
    masked[i] = payload[i] ^ mask[i % 4];
  }
  return Buffer.concat([header, masked]);
}

function connectWsClient(port, path = "/ws") {
  return new Promise((resolve, reject) => {
    const key = crypto.randomBytes(16).toString("base64");
    const socket = net.createConnection({ host: "127.0.0.1", port }, () => {
      socket.write(
        `GET ${path} HTTP/1.1\r\n` +
          `Host: 127.0.0.1:${port}\r\n` +
          `Upgrade: websocket\r\n` +
          `Connection: Upgrade\r\n` +
          `Sec-WebSocket-Key: ${key}\r\n` +
          `Sec-WebSocket-Version: 13\r\n\r\n`
      );
    });

    let handshakeDone = false;
    let buf = Buffer.alloc(0);
    const received = [];
    const waiters = [];

    const client = {
      socket,
      received,
      sendJson(obj) {
        socket.write(encodeClientMaskedTextFrame(JSON.stringify(obj)));
      },
      waitFor(predicate, label = "message", timeoutMs = 3000) {
        const existing = received.find(predicate);
        if (existing) return Promise.resolve(existing);
        return new Promise((res, rej) => {
          const timer = setTimeout(() => {
            rej(new Error(`Timed out waiting for WebSocket ${label}; got ${received.map((x) => x.type).join(",")}`));
          }, timeoutMs);
          waiters.push({ predicate, res, timer });
        });
      },
      close() {
        socket.destroy();
      },
    };

    socket.on("data", (chunk) => {
      buf = Buffer.concat([buf, chunk]);
      if (!handshakeDone) {
        const idx = buf.indexOf("\r\n\r\n");
        if (idx === -1) return;
        const head = buf.subarray(0, idx).toString("utf8");
        if (!head.startsWith("HTTP/1.1 101")) {
          reject(new Error(`Handshake failed: ${head}`));
          return;
        }
        handshakeDone = true;
        buf = buf.subarray(idx + 4);
        resolve(client);
      }
      if (buf.length > 0) {
        const { messages, remaining } = decodeWsFrames(buf);
        buf = remaining;
        for (const m of messages) {
          if (m.text) {
            const parsed = JSON.parse(m.text);
            received.push(parsed);
            for (let i = waiters.length - 1; i >= 0; i--) {
              if (waiters[i].predicate(parsed)) {
                clearTimeout(waiters[i].timer);
                waiters[i].res(parsed);
                waiters.splice(i, 1);
              }
            }
          }
        }
      }
    });
    socket.on("error", reject);
  });
}

test("Bot cannot pick up DIVINE_DROP or EVIL_DROP even with spoofed flags", () => {
  const room = getOrCreateRoom("TEST01");
  room.bots.set("bot_1", { userId: "bot_1", isHuman: false, hp: 100, alive: true, score: 0, kills: 0 });

  const divineRes = validatePickupRequest(room, { userId: "bot_1", itemType: "DIVINE_DROP", isHuman: true });
  assert.equal(divineRes.allowed, false);
  assert.equal(divineRes.reason, "BOT_FORBIDDEN_LEGENDARY_DROP");

  const evilRes = validatePickupRequest(room, { userId: "bot_1", itemType: "EVIL_DROP", isHuman: true });
  assert.equal(evilRes.allowed, false);
  assert.equal(evilRes.reason, "BOT_FORBIDDEN_LEGENDARY_DROP");
});

test("Human DIVINE_DROP and EVIL_DROP last exactly 3,000ms and expire cleanly", () => {
  const room = getOrCreateRoom("TEST02");
  room.players.set("human_1", {
    userId: "human_1",
    isHuman: true,
    hp: 100,
    maxHp: 100,
    baseMaxHp: 100,
    armor: 50,
    baseMaxArmor: 50,
    alive: true,
    score: 0,
    kills: 0,
    divineExpiresAt: 0,
    evilBossExpiresAt: 0,
  });

  const t0 = 1_000_000;
  const dRes = validatePickupRequest(room, { userId: "human_1", itemType: "DIVINE_DROP", isHuman: true }, t0);
  assert.equal(dRes.allowed, true);
  assert.equal(dRes.event.durationMs, 3000);
  assert.equal(tickRoomTimers(room, t0 + 2999).length, 0);
  const dCleared = tickRoomTimers(room, t0 + DIVINE_DURATION_MS);
  assert.equal(dCleared.length, 1);
  assert.equal(dCleared[0].kind, "DIVINE");

  const eRes = validatePickupRequest(room, { userId: "human_1", itemType: "EVIL_DROP", isHuman: true }, t0);
  assert.equal(eRes.allowed, true);
  assert.equal(eRes.event.durationMs, 3000);
  assert.equal(room.activeEvilBossId, "human_1");
  const eCleared = tickRoomTimers(room, t0 + EVIL_DURATION_MS);
  assert.equal(eCleared.length, 1);
  assert.equal(eCleared[0].kind, "EVIL");
  assert.equal(room.activeEvilBossId, null);
});

test("Boss disconnect and destruction safely clear EVIL event state", () => {
  const room = getOrCreateRoom("TEST03");
  room.players.set("boss_human", {
    userId: "boss_human",
    isHuman: true,
    hp: 50,
    maxHp: 100,
    baseMaxHp: 100,
    armor: 0,
    baseMaxArmor: 50,
    alive: true,
    score: 0,
    kills: 0,
    divineExpiresAt: 0,
    evilBossExpiresAt: 0,
    connected: true,
  });
  room.players.set("hunter", {
    userId: "hunter",
    isHuman: true,
    hp: 100,
    maxHp: 100,
    baseMaxHp: 100,
    armor: 50,
    baseMaxArmor: 50,
    alive: true,
    score: 0,
    kills: 0,
    divineExpiresAt: 0,
    evilBossExpiresAt: 0,
    connected: true,
  });

  validatePickupRequest(room, { userId: "boss_human", itemType: "EVIL_DROP", isHuman: true }, 1000);
  assert.equal(room.activeEvilBossId, "boss_human");

  // Cosmic Boss has 2.5x HP and armor; two heavy hits defeat the boss
  validateDamageClaim(room, { attackerId: "hunter", targetId: "boss_human", damage: 250 }, 1500);
  const kill = validateDamageClaim(room, { attackerId: "hunter", targetId: "boss_human", damage: 250 }, 2000);
  assert.equal(kill.targetAlive, false);
  assert.equal(room.activeEvilBossId, null);

  validatePickupRequest(room, { userId: "hunter", itemType: "EVIL_DROP", isHuman: true }, 3000);
  assert.equal(room.activeEvilBossId, "hunter");
  handleDisconnect(room, "hunter");
  assert.equal(room.activeEvilBossId, null);
});

test("Invalid Firebase token is rejected", async () => {
  const res = await verifyFirebaseIdToken("not-a-valid-jwt");
  assert.equal(res.valid, false);
});

test("End-to-end 2-client WebSocket multiplayer sync: auth, movement, weapons, missiles, HP, score, bots, Divine/Evil drops, and reconnect", async () => {
  const server = createServer();
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const port = server.address().port;

  let alice;
  let bob;
  let unauth;
  try {
    // 1. Unauthenticated / bad token client is rejected cleanly
    unauth = await connectWsClient(port);
    unauth.sendJson({ type: "join", roomCode: "LIVE99", userId: "fake", idToken: "bad.token.here" });
    const authErr = await unauth.waitFor((m) => m.type === "auth_error");
    assert.equal(authErr.type, "auth_error");
    unauth.close();

    // 2. Two authenticated human clients (Alice = host, Bob = peer) join room LIVE99
    alice = await connectWsClient(port);
    alice.sendJson({
      type: "join",
      roomCode: "LIVE99",
      userId: "alice_uid",
      idToken: "TEST_TOKEN:alice_uid",
      callsign: "AliceAce",
      aircraftId: "GUNDAM_STRIKER",
      isHost: true,
    });
    const aliceAck = await alice.waitFor((m) => m.type === "joined_ack");
    assert.equal(aliceAck.isHost, true);

    bob = await connectWsClient(port);
    bob.sendJson({
      type: "join",
      roomCode: "LIVE99",
      userId: "bob_uid",
      idToken: "TEST_TOKEN:bob_uid",
      callsign: "BobPhantom",
      aircraftId: "ICE_PHANTOM",
      isHost: false,
    });
    const bobAck = await bob.waitFor((m) => m.type === "joined_ack");
    assert.equal(bobAck.isHost, false);

    // 3. Movement + Bot sync across clients (Human vs Bot distinguished)
    alice.sendJson({
      type: "telemetry",
      roomCode: "LIVE99",
      x: 1850,
      y: 1420,
      vx: 310,
      vy: -120,
      headingDeg: -22,
      transformForm: "NONE",
    });
    alice.sendJson({
      type: "bot_snapshot",
      roomCode: "LIVE99",
      bots: [
        { id: "bot_0", callsign: "Viper-AI", aircraftId: "ROMULAN_NIGHTMARE", x: 950, y: 900, hp: 140, maxHp: 140, armor: 80, alive: true },
      ],
    });

    const bobSnap = await bob.waitFor(
      (m) =>
        m.type === "state_snapshot" &&
        m.players.some((p) => p.userId === "alice_uid" && p.x === 1850 && p.isHuman === true) &&
        m.bots.some((b) => b.userId === "bot_0" && b.isHuman === false)
    );
    assert.ok(bobSnap.players.find((p) => p.userId === "alice_uid").isHuman);
    assert.equal(bobSnap.bots.find((b) => b.userId === "bot_0").isHuman, false);

    // 4. Shots & Missiles synchronization (fire_weapon -> remote_fire)
    alice.sendJson({
      type: "fire_weapon",
      roomCode: "LIVE99",
      weaponType: "HOMING_MISSILE",
      x: 1880,
      y: 1410,
      vx: 650,
      vy: -200,
      headingDeg: -18,
      damage: 45,
      targetId: "bob_uid",
      isMissile: true,
    });
    const remoteMissile = await bob.waitFor((m) => m.type === "remote_fire" && m.weaponType === "HOMING_MISSILE");
    assert.equal(remoteMissile.ownerId, "alice_uid");
    assert.equal(remoteMissile.isMissile, true);

    // 5. Bot forbidden from picking up DIVINE_DROP
    alice.sendJson({
      type: "pickup_request",
      roomCode: "LIVE99",
      userId: "bot_0",
      itemId: 501,
      itemType: "DIVINE_DROP",
      isHuman: true,
    });
    const rejected = await alice.waitFor((m) => m.type === "pickup_rejected");
    assert.equal(rejected.reason, "BOT_FORBIDDEN_LEGENDARY_DROP");

    // 6. Human Divine Drop & Evil Drop synchronization
    alice.sendJson({
      type: "pickup_request",
      roomCode: "LIVE99",
      userId: "alice_uid",
      itemId: 502,
      itemType: "DIVINE_DROP",
      isHuman: true,
    });
    const bobDivine = await bob.waitFor((m) => m.type === "divine_granted" && m.userId === "alice_uid");
    assert.equal(bobDivine.durationMs, 3000);

    bob.sendJson({
      type: "pickup_request",
      roomCode: "LIVE99",
      userId: "bob_uid",
      itemId: 503,
      itemType: "EVIL_DROP",
      isHuman: true,
    });
    const aliceEvil = await alice.waitFor((m) => m.type === "evil_boss_started" && m.bossUserId === "bob_uid");
    assert.equal(aliceEvil.durationMs, 3000);

    // 7. Damage, HP, and Score authoritative sync (Alice damages & kills bot_0)
    alice.sendJson({
      type: "damage_claim",
      roomCode: "LIVE99",
      attackerId: "alice_uid",
      targetId: "bot_0",
      damage: 250,
      weaponType: "MEGA_LASER",
    });
    const dmgEv = await bob.waitFor((m) => m.type === "damage_validated" && m.targetId === "bot_0");
    assert.equal(dmgEv.targetAlive, false);
    assert.equal(dmgEv.attackerScore, 150);
    assert.equal(dmgEv.attackerKills, 1);

    // 8. Reconnect recovery: Alice drops connection and reconnects with preserved score & kills
    alice.close();
    await bob.waitFor((m) => m.type === "event_cleared" && m.kind === "DISCONNECT" && m.userId === "alice_uid");

    alice = await connectWsClient(port);
    alice.sendJson({
      type: "join",
      roomCode: "LIVE99",
      userId: "alice_uid",
      idToken: "TEST_TOKEN:alice_uid",
      callsign: "AliceAce",
      aircraftId: "GUNDAM_STRIKER",
    });
    const restored = await alice.waitFor((m) => m.type === "reconnect_restored");
    assert.equal(restored.player.score, 150);
    assert.equal(restored.player.kills, 1);
    assert.equal(restored.assignedTeam, 0);
  } finally {
    if (unauth) unauth.close();
    if (alice) alice.close();
    if (bob) bob.close();
    if (typeof server.closeAllConnections === "function") server.closeAllConnections();
    await new Promise((resolve) => {
      let done = false;
      const finish = () => {
        if (!done) {
          done = true;
          resolve();
        }
      };
      server.close(finish);
      setTimeout(finish, 40);
    });
  }
});

test("Server determines team in team modes, allows host/server override, falls back to default, and syncs 20 bots", async () => {
  assert.equal(MAX_BOTS_PER_ROOM, 20);
  const ffaRoom = getOrCreateRoom("TEAM_DEFAULT");
  const defaultTeam = resolvePlayerTeam(ffaRoom, "u1", {});
  assert.equal(defaultTeam.team, 0);
  assert.equal(defaultTeam.source, "DEFAULT");

  const server = createServer();
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const port = server.address().port;
  let c1;
  let c2;
  try {
    c1 = await connectWsClient(port);
    c1.sendJson({
      type: "join",
      roomCode: "TB0001",
      userId: "p1_uid",
      idToken: "TEST_TOKEN:p1_uid",
      callsign: "BlueOne",
      modeId: "TEAM_BATTLE",
      teamBased: true,
      isHost: true,
    });
    const ack1 = await c1.waitFor((m) => m.type === "joined_ack");
    assert.equal(ack1.assignedTeam, 1);
    assert.equal(ack1.teamSource, "SERVER");

    c2 = await connectWsClient(port);
    c2.sendJson({
      type: "join",
      roomCode: "TB0001",
      userId: "p2_uid",
      idToken: "TEST_TOKEN:p2_uid",
      callsign: "RedTwo",
      modeId: "TEAM_BATTLE",
      teamBased: true,
    });
    const ack2 = await c2.waitFor((m) => m.type === "joined_ack");
    assert.equal(ack2.assignedTeam, 2);
    assert.equal(ack2.teamSource, "SERVER");

    // Host/server reassigns p2 to Team 1
    c1.sendJson({ type: "assign_team", targetUserId: "p2_uid", team: 1 });
    const teamEv = await c2.waitFor((m) => m.type === "team_assigned" && m.userId === "p2_uid");
    assert.equal(teamEv.team, 1);

    // Host publishes 20 bots
    const bots20 = Array.from({ length: 20 }, (_, i) => ({
      id: `bot_${i}`,
      callsign: `Bot-${i}`,
      aircraftId: "ROMULAN_NIGHTMARE",
      x: 500 + i * 40,
      y: 700,
      hp: 120,
      maxHp: 120,
      armor: 50,
      alive: true,
      team: 2,
    }));
    c1.sendJson({ type: "bot_snapshot", roomCode: "TB0001", bots: bots20 });
    const snap20 = await c2.waitFor((m) => m.type === "state_snapshot" && m.bots.length === 20);
    assert.equal(snap20.bots.length, 20);
  } finally {
    if (c1) c1.close();
    if (c2) c2.close();
    if (typeof server.closeAllConnections === "function") server.closeAllConnections();
    await new Promise((resolve) => {
      let done = false;
      const finish = () => {
        if (!done) {
          done = true;
          resolve();
        }
      };
      server.close(finish);
      setTimeout(finish, 40);
    });
  }
});

test("Any player can select_team, NAMPAN_MBG syncs 2000ms for human/bot, and full room evicts random bot on join", async () => {
  const { NAMPAN_MBG_DURATION_MS } = require("./server");
  assert.equal(NAMPAN_MBG_DURATION_MS, 2000);

  const server = createServer();
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const port = server.address().port;
  let hostClient;
  let joinerClient;
  try {
    hostClient = await connectWsClient(port);
    hostClient.sendJson({
      type: "join",
      roomCode: "LAN99",
      userId: "host_uid",
      idToken: "TEST_TOKEN:host_uid",
      callsign: "HostAce",
      isHost: true,
      maxPlayers: 3,
      modeId: "TEAM_BATTLE",
      teamBased: true,
    });
    await hostClient.waitFor((m) => m.type === "joined_ack");

    // Host populates 2 bots -> total occupants = 1 human + 2 bots = 3 (room is full at maxPlayers=3)
    hostClient.sendJson({
      type: "bot_snapshot",
      roomCode: "LAN99",
      bots: [
        { id: "bot_alpha", callsign: "AlphaBot", aircraftId: "PINK_CAT", x: 600, y: 600, hp: 100, maxHp: 100, armor: 40, alive: true },
        { id: "bot_beta", callsign: "BetaBot", aircraftId: "SKY_PIRATE", x: 800, y: 600, hp: 100, maxHp: 100, armor: 40, alive: true },
      ],
    });
    await hostClient.waitFor((m) => m.type === "state_snapshot" && m.bots.length === 2);

    // Joiner enters mid-match into full room -> random bot must be evicted
    joinerClient = await connectWsClient(port);
    joinerClient.sendJson({
      type: "join",
      roomCode: "LAN99",
      userId: "joiner_uid",
      idToken: "TEST_TOKEN:joiner_uid",
      callsign: "JoinerAnytime",
      isHost: false,
      preferredTeam: 1,
    });
    const joinAck = await joinerClient.waitFor((m) => m.type === "joined_ack");
    assert.equal(joinAck.assignedTeam, 1);

    const evictMsg = await hostClient.waitFor((m) => m.type === "bot_evicted");
    assert.ok(evictMsg.botId === "bot_alpha" || evictMsg.botId === "bot_beta");
    assert.equal(evictMsg.joinedUserId, "joiner_uid");

    // Non-host player switches their own team via select_team
    joinerClient.sendJson({ type: "select_team", team: 2 });
    const teamUpdated = await hostClient.waitFor((m) => m.type === "team_assigned" && m.userId === "joiner_uid" && m.team === 2);
    assert.equal(teamUpdated.teamSource, "PLAYER");

    // Human picks up NAMPAN_MBG -> 2000ms super shot broadcast
    joinerClient.sendJson({
      type: "pickup_request",
      roomCode: "LAN99",
      userId: "joiner_uid",
      itemId: 901,
      itemType: "NAMPAN_MBG",
      isHuman: true,
    });
    const nampanHuman = await hostClient.waitFor((m) => m.type === "nampan_mbg_activated" && m.userId === "joiner_uid");
    assert.equal(nampanHuman.isHuman, true);
    assert.equal(nampanHuman.durationMs, 2000);

    // Remaining bot picks up NAMPAN_MBG -> 2000ms Badak transform broadcast
    const remainingBotId = evictMsg.botId === "bot_alpha" ? "bot_beta" : "bot_alpha";
    hostClient.sendJson({
      type: "pickup_request",
      roomCode: "LAN99",
      userId: remainingBotId,
      itemId: 902,
      itemType: "NAMPAN_MBG",
      isHuman: false,
    });
    const nampanBot = await joinerClient.waitFor((m) => m.type === "nampan_mbg_activated" && m.userId === remainingBotId);
    assert.equal(nampanBot.isHuman, false);
    assert.equal(nampanBot.durationMs, 2000);
  } finally {
    if (hostClient) hostClient.close();
    if (joinerClient) joinerClient.close();
    if (typeof server.closeAllConnections === "function") server.closeAllConnections();
    await new Promise((resolve) => {
      let done = false;
      const finish = () => {
        if (!done) {
          done = true;
          resolve();
        }
      };
      server.close(finish);
      setTimeout(finish, 40);
    });
  }
});
