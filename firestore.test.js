const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function pastDate(msOffset = 2000) {
  return new Date(Date.now() - msOffset);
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

test("Unauthenticated context: denied on profile, notes, todos, expenses, history, settings", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("notes").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("todos").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("expenses").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").set({
      userId: ALICE_UID,
      title: "Unauth",
      content: "blocked",
      category: "GENERAL",
      pinned: false,
      encrypted: false,
      archived: false,
      clientUpdatedAt: Date.now(),
      createdAt: pastDate(),
      updatedAt: pastDate(),
    })
  );
});

test("UserProfile: owner can create, read, partially update, and delete; cross-user PII denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
      language: "VI",
      dataSaverMode: false,
      autoSyncEnabled: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Owner read & update
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Alice Vuz",
      language: "EN",
      updatedAt: pastDate(1000),
    })
  );

  // Reject ghost field / role escalation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      role: "super_admin",
      updatedAt: pastDate(500),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      displayName: "Tamper",
      updatedAt: new Date(Date.now() + 120000),
    })
  );

  // Cross-user PII read & write & root collection list denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      displayName: "Hacked",
      updatedAt: pastDate(500),
    })
  );

  // Owner delete allowed
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).delete());
});

test("Notes: owner CRUD, empty list, rejection of @DocumentId id field & cross-user access", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(5000);

  // Empty subcollection list works cleanly
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("notes").get());

  // Valid create (no `id` field)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").set({
      userId: ALICE_UID,
      title: "Shopping list",
      content: "Coffee beans, milk",
      category: "GENERAL",
      pinned: true,
      encrypted: false,
      archived: false,
      clientUpdatedAt: 1733140000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update keeping createdAt immutable
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").update({
      title: "Updated Shopping",
      pinned: false,
      clientUpdatedAt: 1733140005000,
      updatedAt: pastDate(1000),
    })
  );

  // Reject creating with extra `id` field (@DocumentId parity guard)
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_2").set({
      id: "note_2",
      userId: ALICE_UID,
      title: "Bad id",
      content: "Should fail",
      category: "GENERAL",
      pinned: false,
      encrypted: false,
      archived: false,
      clientUpdatedAt: 1733140000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject mutating createdAt
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").update({
      createdAt: pastDate(100),
      updatedAt: pastDate(100),
    })
  );

  // Bob cannot list, get, update, or delete Alice's notes
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notes").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("notes").doc("note_1").delete()
  );
});

test("Todos & Expenses & ToolHistory & Settings: Kotlin-aligned payloads succeed; invalid bounds fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = pastDate(5000);

  // Todos
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("todos").doc("todo_1").set({
      userId: ALICE_UID,
      title: "Renew internet",
      note: "Fiber plan",
      completed: false,
      priority: "HIGH",
      dueAt: 1733200000000,
      reminderAt: 1733190000000,
      category: "BILLS",
      clientUpdatedAt: 1733140000000,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("todos").doc("todo_1").update({
      completed: true,
      clientUpdatedAt: 1733140010000,
      updatedAt: pastDate(1000),
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("todos").orderBy("dueAt", "asc").get()
  );

  // Expenses
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("expenses").doc("exp_1").set({
      userId: ALICE_UID,
      title: "Lunch",
      amountVnd: 55000,
      entryType: "EXPENSE",
      category: "FOOD",
      note: "Pho",
      occurredAt: 1733140000000,
      clientUpdatedAt: 1733140000000,
      createdAt: created,
      updatedAt: created,
    })
  );
  // Negative amount rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("expenses").doc("exp_bad").set({
      userId: ALICE_UID,
      title: "Negative",
      amountVnd: -100,
      entryType: "EXPENSE",
      category: "FOOD",
      note: "",
      occurredAt: 1733140000000,
      clientUpdatedAt: 1733140000000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Tool history (append-only, immutable)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("tool_history").doc("hist_1").set({
      userId: ALICE_UID,
      toolId: "net_dns_lookup",
      toolName: "DNS Lookup",
      category: "network",
      summary: "Resolved A record",
      success: true,
      durationMs: 42,
      ranAt: 1733140000000,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("tool_history").doc("hist_1").update({
      summary: "Tampered",
      updatedAt: pastDate(500),
    })
  );

  // Settings (only doc ID `preferences`)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").set({
      userId: ALICE_UID,
      language: "VI",
      dataSaverMode: true,
      autoSyncEnabled: true,
      monthlyBudgetVnd: 5000000,
      pinnedToolIds: ["daily_qr_gen", "net_public_ip"],
      aiDefaultModel: "gemini-3.8-flash",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("settings").doc("other_doc").set({
      userId: ALICE_UID,
      language: "VI",
      dataSaverMode: false,
      autoSyncEnabled: true,
      monthlyBudgetVnd: 0,
      pinnedToolIds: [],
      aiDefaultModel: "gemini-3.8-flash",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Cross-user isolation
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("expenses").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("settings").doc("preferences").get());
});

test("Admin custom claim enforcement on app_config and license_cache", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv.authenticatedContext("admin_uid_001", { admin: true }).firestore();
  const created = pastDate(5000);

  // Unauthenticated and non-admin writes to app_config must fail
  await assertFails(unauthDb.collection("app_config").doc("release").get());
  await assertFails(
    aliceDb.collection("app_config").doc("release").set({
      latestVersion: "3.0.0",
      minVersion: "2.0.0",
      maintenanceMode: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Admin custom claim write succeeds, signed-in user read succeeds
  await assertSucceeds(
    adminDb.collection("app_config").doc("release").set({
      latestVersion: "3.0.0",
      minVersion: "2.0.0",
      maintenanceMode: false,
      announcement: "Vuz Tool v3.0 ready",
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(aliceDb.collection("app_config").doc("release").get());

  // User cannot forge own license_cache; admin can grant it; owner can read, others denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("license_cache").doc("active").set({
      userId: ALICE_UID,
      planCode: "LIFETIME",
      status: "ACTIVE",
      expiresAt: 0,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    adminDb.collection("users").doc(ALICE_UID).collection("license_cache").doc("active").set({
      userId: ALICE_UID,
      planCode: "PRO".replace("PRO", "MONTHLY"),
      status: "ACTIVE",
      expiresAt: Date.now() + 30 * 86400000,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("license_cache").doc("active").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("license_cache").doc("active").get());
});

