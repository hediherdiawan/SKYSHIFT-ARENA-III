const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_pilot_123";
const BOB_UID = "bob_pilot_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validProfilePayload(uid, now) {
  return {
    userId: uid,
    callsign: "AceViper",
    level: 1,
    xp: 0,
    coins: 500,
    highScore: 0,
    totalKills: 0,
    totalMatches: 0,
    selectedAircraftId: "GUNDAM_STRIKER",
    unlockedAircraftIds: ["GUNDAM_STRIKER"],
    unlockedSkinIds: ["DEFAULT"],
    selectedSkinId: "DEFAULT",
    weaponTier: 1,
    dailyStreak: 0,
    lastDailyClaimDay: 0,
    achievementIds: [],
    createdAt: now,
    updatedAt: now,
  };
}

function validRoomPayload(hostUid, roomCode, visibility, now) {
  return {
    roomCode,
    hostUserId: hostUid,
    hostCallsign: "AceViper",
    arenaId: "MOUNTAIN_WARFARE",
    modeId: "DEATHMATCH",
    visibility,
    status: "WAITING",
    maxPlayers: 8,
    playerCount: 1,
    durationMinutes: 5,
    respawnEnabled: true,
    botCount: 4,
    botDifficulty: "NORMAL",
    itemsEnabled: true,
    continuousPlay: false,
    wsEndpoint: "ws://10.0.2.2:8080/ws",
    memberUids: [hostUid],
    createdAt: now,
    updatedAt: now,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Unauthenticated users cannot read or write profiles, leaderboard, or rooms", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID, now))
  );
  await assertFails(
    unauthDb.collection("leaderboard").where("publicVisible", "==", true).get()
  );
  await assertFails(
    unauthDb.collection("rooms").where("visibility", "==", "PUBLIC").get()
  );
});

test("User profile create, partial update, cross-user isolation, and ghost field rejection", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validProfilePayload(ALICE_UID, created))
  );

  // Partial update on allowed mutable fields
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      coins: 1200,
      xp: 350,
      level: 2,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field injection
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject immutable createdAt modification
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject future timestamp
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).set(
      validProfilePayload(BOB_UID, new Date(Date.now() + 60000))
    )
  );

  // Cross-user isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      coins: 999999,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("User missions and immutable match history subcollections", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("missions").doc("m_kills").set({
      missionKey: "m_kills",
      title: "Eliminate 10 Hostiles",
      progress: 4,
      target: 10,
      rewardCoins: 250,
      rewardXp: 150,
      claimed: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("missions").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("missions").get()
  );

  // Match history is append-only (no updates)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("matches").doc("match_1").set({
      modeId: "SURVIVAL",
      arenaId: "VOLCANIC_HELL",
      aircraftId: "GUNDAM_STRIKER",
      score: 4200,
      kills: 14,
      deaths: 1,
      durationSeconds: 185,
      victory: true,
      continuousMode: false,
      createdAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("matches").doc("match_1").update({
      score: 999999,
    })
  );
});

test("Leaderboard filtered list query succeeds; unfiltered query fails; cross-user write fails", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("leaderboard").doc(ALICE_UID).set({
      userId: ALICE_UID,
      callsign: "AceViper",
      aircraftId: "GUNDAM_STRIKER",
      level: 5,
      highScore: 12500,
      totalKills: 88,
      publicVisible: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    bobDb.collection("leaderboard").where("publicVisible", "==", true).get()
  );
  await assertFails(bobDb.collection("leaderboard").get());
  await assertFails(
    bobDb.collection("leaderboard").doc(ALICE_UID).update({
      highScore: 0,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Multiplayer rooms: public list, private list blocked, join by code, terminal lock", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 5000);

  // Create public and private rooms using roomCode as doc ID (including max 20 bots & gameLevel)
  await assertSucceeds(
    aliceDb.collection("rooms").doc("PUB123").set({
      ...validRoomPayload(ALICE_UID, "PUB123", "PUBLIC", now),
      botCount: 20,
      gameLevel: 5,
    })
  );
  await assertFails(
    aliceDb.collection("rooms").doc("BAD21B").set({
      ...validRoomPayload(ALICE_UID, "BAD21B", "PUBLIC", now),
      botCount: 21,
    })
  );
  await assertSucceeds(
    aliceDb.collection("rooms").doc("PRV789").set(validRoomPayload(ALICE_UID, "PRV789", "PRIVATE", now))
  );

  // Public query succeeds, unfiltered query fails
  await assertSucceeds(
    bobDb.collection("rooms").where("visibility", "==", "PUBLIC").get()
  );
  await assertFails(bobDb.collection("rooms").get());

  // Bob can get private room ONLY if he knows the exact 6-char roomCode, and can join with joinCodeProof
  await assertSucceeds(bobDb.collection("rooms").doc("PRV789").get());
  await assertSucceeds(
    bobDb.collection("rooms").doc("PRV789").update({
      memberUids: [ALICE_UID, BOB_UID],
      playerCount: 2,
      joinCodeProof: "PRV789",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Bob cannot hijack host settings
  await assertFails(
    bobDb.collection("rooms").doc("PRV789").update({
      arenaId: "NEON_MEGACITY",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Host ends room -> terminal state locked
  await assertSucceeds(
    aliceDb.collection("rooms").doc("PRV789").update({
      status: "ENDED",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("rooms").doc("PRV789").update({
      status: "ACTIVE",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // app_config is read-only for signed-in users, blocked for unauth and client writes
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("app_config").doc("multiplayer").get());
  await assertFails(
    aliceDb.collection("app_config").doc("multiplayer").set({ wsEndpoint: "wss://evil.example/ws" })
  );
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("app_config").doc("multiplayer").set({
      wsEndpoint: "wss://skyshift-arena-ws.example.run.app/ws",
    });
  });
  await assertSucceeds(bobDb.collection("app_config").doc("multiplayer").get());
});
