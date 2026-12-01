const { test } = require("node:test");
const assert = require("node:assert/strict");
const {
  getOrCreateRoom,
  validatePickupRequest,
  validateDamageClaim,
  tickRoomTimers,
  handleDisconnect,
  DIVINE_DURATION_MS,
  EVIL_DURATION_MS,
} = require("./server");

test("Bot cannot pick up DIVINE_DROP or EVIL_DROP", () => {
  const room = getOrCreateRoom("TEST01");
  room.players.set("bot_1", { userId: "bot_1", isHuman: false, hp: 100, alive: true, score: 0, kills: 0 });

  const divineRes = validatePickupRequest(room, { userId: "bot_1", itemType: "DIVINE_DROP", isHuman: false });
  assert.equal(divineRes.allowed, false);
  assert.equal(divineRes.reason, "BOT_FORBIDDEN_LEGENDARY_DROP");

  const evilRes = validatePickupRequest(room, { userId: "bot_1", itemType: "EVIL_DROP", isHuman: false });
  assert.equal(evilRes.allowed, false);
  assert.equal(evilRes.reason, "BOT_FORBIDDEN_LEGENDARY_DROP");
});

test("Human DIVINE_DROP and EVIL_DROP last exactly 3,000ms and expire cleanly", () => {
  const room = getOrCreateRoom("TEST02");
  room.players.set("human_1", {
    userId: "human_1",
    isHuman: true,
    hp: 100,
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
  room.players.set("boss_human", { userId: "boss_human", isHuman: true, hp: 50, alive: true, score: 0, kills: 0, divineExpiresAt: 0, evilBossExpiresAt: 0 });
  room.players.set("hunter", { userId: "hunter", isHuman: true, hp: 100, alive: true, score: 0, kills: 0, divineExpiresAt: 0, evilBossExpiresAt: 0 });

  validatePickupRequest(room, { userId: "boss_human", itemType: "EVIL_DROP", isHuman: true }, 1000);
  assert.equal(room.activeEvilBossId, "boss_human");

  const kill = validateDamageClaim(room, { attackerId: "hunter", targetId: "boss_human", damage: 100 }, 2000);
  assert.equal(kill.targetAlive, false);
  assert.equal(room.activeEvilBossId, null);

  validatePickupRequest(room, { userId: "hunter", itemType: "EVIL_DROP", isHuman: true }, 3000);
  assert.equal(room.activeEvilBossId, "hunter");
  handleDisconnect(room, "hunter");
  assert.equal(room.activeEvilBossId, null);
});
