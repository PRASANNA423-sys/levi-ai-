const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";
const CHARLIE_UID = "charlie_789";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("automations").get()
  );
  await assertFails(
    unauthDb.collection("families").where("memberUids", "array-contains", ALICE_UID).get()
  );
  await assertFails(unauthDb.collection("familyInvites").doc("LEVI4829").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Anon",
      wakePhrase: "Hey Levi",
      autoSpeak: true,
      continuousVoice: false,
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("User profile & personal automations enforce ownership, bounds, and immutable fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 5000);

  // Create Alice profile
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      wakePhrase: "Hey Levi",
      autoSpeak: true,
      continuousVoice: false,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Bob cannot read Alice profile
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());

  // Create AutomationRoutine (NO @DocumentId `id` field)
  const autoRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("automations")
    .doc("auto_1");

  await assertSucceeds(
    autoRef.set({
      userId: ALICE_UID,
      name: "Morning Briefing",
      triggerPhrase: "good morning",
      category: "MORNING",
      actionType: "AI_BRIEFING",
      actionPayload: "Summarize family reminders and morning plan",
      enabled: true,
      runCount: 0,
      createdAt: past,
      updatedAt: past,
    })
  );

  // List automations (owner) succeeds, Bob fails
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("automations").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("automations").get()
  );

  // Partial update: increment runCount + lastRunAt
  await assertSucceeds(
    autoRef.update({
      runCount: 1,
      lastRunAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject ghost field / @DocumentId id field / immutable createdAt mutation
  await assertFails(
    autoRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("automations")
      .doc("auto_2")
      .set({
        id: "auto_2",
        userId: ALICE_UID,
        name: "Invalid",
        triggerPhrase: "bad",
        category: "CUSTOM",
        actionType: "AI_BRIEFING",
        actionPayload: "test",
        enabled: true,
        runCount: 0,
        createdAt: past,
        updatedAt: past,
      })
  );
});

test("Personal conversations enforce ownership and valid roles", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const past = new Date(Date.now() - 3000);

  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("msg_1")
      .set({
        userId: ALICE_UID,
        role: "USER",
        text: "Hey Levi, run morning briefing",
        voiceInput: true,
        automationName: "Morning Briefing",
        createdAt: past,
        updatedAt: past,
      })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );
});

test("Family creation, invite code lookup, join, and shared items respect membership", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const past = new Date(Date.now() - 5000);

  // 1. Alice creates family
  await assertSucceeds(
    aliceDb.collection("families").doc("fam_1").set({
      ownerId: ALICE_UID,
      name: "Smith Family",
      inviteCode: "LEVI4829",
      memberUids: [ALICE_UID],
      createdAt: past,
      updatedAt: past,
    })
  );

  // 2. Alice creates invite lookup document
  await assertSucceeds(
    aliceDb.collection("familyInvites").doc("LEVI4829").set({
      familyId: "fam_1",
      familyName: "Smith Family",
      ownerId: ALICE_UID,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Invite list query is strictly blocked; direct get succeeds for signed-in user
  await assertFails(bobDb.collection("familyInvites").get());
  await assertSucceeds(bobDb.collection("familyInvites").doc("LEVI4829").get());

  // 3. Bob cannot join with wrong invite code
  await assertFails(
    bobDb.collection("families").doc("fam_1").update({
      memberUids: [ALICE_UID, BOB_UID],
      lastJoinCode: "WRONGCODE",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // 4. Bob joins with valid invite code
  await assertSucceeds(
    bobDb.collection("families").doc("fam_1").update({
      memberUids: [ALICE_UID, BOB_UID],
      lastJoinCode: "LEVI4829",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // 5. Filtered family query succeeds for Bob; unfiltered fails
  await assertSucceeds(
    bobDb.collection("families").where("memberUids", "array-contains", BOB_UID).get()
  );
  await assertFails(bobDb.collection("families").get());

  // 6. Bob creates shared family item; Charlie cannot read or write
  await assertSucceeds(
    bobDb
      .collection("families")
      .doc("fam_1")
      .collection("items")
      .doc("item_1")
      .set({
        familyId: "fam_1",
        authorId: BOB_UID,
        authorName: "Bob",
        memberUids: [ALICE_UID, BOB_UID],
        title: "Pick up milk",
        details: "Before 6 PM",
        itemType: "TASK",
        assignedTo: "Everyone",
        completed: false,
        createdAt: past,
        updatedAt: past,
      })
  );

  // Aligned list query succeeds for Alice
  await assertSucceeds(
    aliceDb
      .collection("families")
      .doc("fam_1")
      .collection("items")
      .where("memberUids", "array-contains", ALICE_UID)
      .get()
  );

  // Alice toggles completed
  await assertSucceeds(
    aliceDb
      .collection("families")
      .doc("fam_1")
      .collection("items")
      .doc("item_1")
      .update({
        completed: true,
        updatedAt: new Date(Date.now() - 500),
      })
  );

  // Charlie (non-member) is denied unfiltered reads, Alice-filtered queries, and direct doc access
  await assertFails(
    charlieDb.collection("families").doc("fam_1").collection("items").get()
  );
  await assertFails(
    charlieDb
      .collection("families")
      .doc("fam_1")
      .collection("items")
      .where("memberUids", "array-contains", ALICE_UID)
      .get()
  );
  const charlieSnap = await assertSucceeds(
    charlieDb
      .collection("families")
      .doc("fam_1")
      .collection("items")
      .where("memberUids", "array-contains", CHARLIE_UID)
      .get()
  );
  if (charlieSnap.size !== 0) {
    throw new Error(`Expected 0 items for non-member Charlie, got ${charlieSnap.size}`);
  }
  await assertFails(
    charlieDb.collection("families").doc("fam_1").collection("items").doc("item_1").get()
  );

  // Future timestamp rejected
  await assertFails(
    aliceDb
      .collection("families")
      .doc("fam_1")
      .collection("items")
      .doc("item_1")
      .update({
        completed: false,
        updatedAt: new Date(Date.now() + 60000),
      })
  );
});

test("Cloud update server config allows signed-in reads, blocks non-maintainer hijacking, and enforces HTTPS URLs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv
    .authenticatedContext("admin_001", {
      email: "prasansai1611@gmail.com",
      email_verified: true,
    })
    .firestore();
  const past = new Date(Date.now() - 4000);

  // Unauthenticated cannot read or list appConfig
  await assertFails(unauthDb.collection("appConfig").doc("release").get());
  await assertFails(aliceDb.collection("appConfig").get());

  // Signed-in user can bootstrap appConfig/release with valid HTTPS updateUrl
  await assertSucceeds(
    aliceDb.collection("appConfig").doc("release").set({
      maintainerUid: ALICE_UID,
      latestVersionCode: 9,
      minSupportedVersionCode: 7,
      latestVersionName: "1.8",
      releaseNotes: "Cloud update server and new user auto-connect.",
      updateUrl: "https://ais-pre-q3rcqeafgmuy2vj43x2bqo-157209128378.asia-east1.run.app",
      serverOnline: true,
      serverBanner: "Levi Cloud Server Online",
      forceUpdate: false,
      createdAt: past,
      updatedAt: past,
    })
  );

  // Every signed-in user (Bob) can read the live update config
  await assertSucceeds(bobDb.collection("appConfig").doc("release").get());

  // Non-maintainer Bob cannot overwrite updateUrl or release version
  await assertFails(
    bobDb.collection("appConfig").doc("release").update({
      latestVersionCode: 99,
      updateUrl: "https://evil.example.com",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Maintainer Alice cannot inject non-HTTPS updateUrl
  await assertFails(
    aliceDb.collection("appConfig").doc("release").update({
      updateUrl: "http://insecure.example.com/app.apk",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Verified project admin email can push a live release update for all connected users
  await assertSucceeds(
    adminDb.collection("appConfig").doc("release").update({
      latestVersionCode: 10,
      latestVersionName: "1.9",
      releaseNotes: "Published v1.9 to all connected devices.",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Any connected user can sync their installedVersionCode & lastConnectedAt heartbeat on their own user profile
  await assertSucceeds(
    bobDb.collection("users").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      wakePhrase: "Hey Levi",
      autoSpeak: true,
      continuousVoice: false,
      installedVersionCode: 9,
      installedVersionName: "1.8",
      deviceLabel: "Pixel 9",
      lastConnectedAt: past,
      createdAt: past,
      updatedAt: past,
    })
  );
  await assertSucceeds(
    bobDb.collection("users").doc(BOB_UID).update({
      installedVersionCode: 10,
      installedVersionName: "1.9",
      lastConnectedAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});
