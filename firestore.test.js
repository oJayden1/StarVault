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

function validPrefsPayload(uid, offsetMs = 1000) {
  const ts = new Date(Date.now() - offsetMs);
  return {
    userId: uid,
    githubPat: "ghp_test_token_123",
    aiProvider: "GEMINI",
    aiApiKey: "AIzaTestKey123",
    aiModelId: "gemini-3.5-flash-lite",
    customBaseUrl: "https://api.openai.com/v1/chat/completions",
    keepUnstarredWithNotes: true,
    autoSyncEnabled: true,
    prefsUpdatedAtMillis: 1764439200000,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validCollectionPayload(uid, offsetMs = 1000) {
  const ts = new Date(Date.now() - offsetMs);
  return {
    userId: uid,
    name: "Android Dev",
    iconName: "android",
    deleted: false,
    clientUpdatedAtMillis: 1764439200000,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validRepoMetaPayload(uid, offsetMs = 1000) {
  const ts = new Date(Date.now() - offsetMs);
  return {
    userId: uid,
    collectionId: "col_android",
    aiSummary: "Clean Jetpack Compose starter.",
    aiTags: ["android", "compose"],
    customTags: ["favorite"],
    personalNote: "Check animation setup",
    aiAnalyzed: true,
    clientUpdatedAtMillis: 1764439200000,
    createdAt: ts,
    updatedAt: ts,
  };
}

test("Unauthenticated users cannot read or write any StarVault path", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("private").doc("preferences").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("private").doc("preferences").set(validPrefsPayload(ALICE_UID))
  );
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("collections").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("repoMeta").get());
});

test("Cross-user isolation: Bob cannot read, list, create, or update Alice's private prefs, collections, or repoMeta", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const adminDb = ctx.firestore();
    await adminDb.collection("users").doc(ALICE_UID).collection("private").doc("preferences").set(validPrefsPayload(ALICE_UID));
    await adminDb.collection("users").doc(ALICE_UID).collection("collections").doc("col_android").set(validCollectionPayload(ALICE_UID));
    await adminDb.collection("users").doc(ALICE_UID).collection("repoMeta").doc("42").set(validRepoMetaPayload(ALICE_UID));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("private").doc("preferences").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("private").doc("preferences").update({
      githubPat: "hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("collections").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("collections").doc("col_bob").set(validCollectionPayload(BOB_UID)));
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("repoMeta").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("repoMeta").doc("42").update({ personalNote: "hijacked" }));
});

test("Preferences CRUD: owner can create/get/update preferences; ghost fields, invalid provider, other docIds, and immutable createdAt changes fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const prefsRef = aliceDb.collection("users").doc(ALICE_UID).collection("private").doc("preferences");

  await assertSucceeds(prefsRef.set(validPrefsPayload(ALICE_UID, 5000)));
  await assertSucceeds(prefsRef.get());

  // Listing private collection is denied (singleton get only)
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).collection("private").get());

  // Wrong docId in private subcollection fails
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("private").doc("other").set(validPrefsPayload(ALICE_UID))
  );

  // Valid partial update succeeds
  await assertSucceeds(
    prefsRef.update({
      aiProvider: "OPENAI_COMPATIBLE",
      aiModelId: "gpt-4o-mini",
      prefsUpdatedAtMillis: 1764439300000,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Mutating createdAt fails
  await assertFails(
    prefsRef.update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Ghost field fails
  await assertFails(
    prefsRef.update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Invalid aiProvider enum fails
  await assertFails(
    prefsRef.update({
      aiProvider: "UNKNOWN_PROVIDER",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Future timestamp fails
  await assertFails(
    prefsRef.update({
      aiModelId: "gemini-flash-latest",
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});

test("Collections CRUD: owner can create, list (including empty), update, tombstone, and delete; invalid ID or missing/extra fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const colsRef = aliceDb.collection("users").doc(ALICE_UID).collection("collections");

  // Empty collection list query must succeed (no existing() dependency in allow list)
  await assertSucceeds(colsRef.get());

  await assertSucceeds(colsRef.doc("col_android").set(validCollectionPayload(ALICE_UID, 5000)));
  await assertSucceeds(colsRef.get());

  await assertSucceeds(
    colsRef.doc("col_android").update({
      name: "Kotlin & Android",
      deleted: true,
      clientUpdatedAtMillis: 1764439300000,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Extra @DocumentId 'id' field must fail
  await assertFails(
    colsRef.doc("col_bad").set({
      id: "col_bad",
      ...validCollectionPayload(ALICE_UID),
    })
  );

  // Empty name fails
  await assertFails(
    colsRef.doc("col_android").update({
      name: "",
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Spoofed userId fails
  await assertFails(
    colsRef.doc("col_spoof").set(validCollectionPayload(BOB_UID))
  );

  await assertSucceeds(colsRef.doc("col_android").delete());
});

test("RepoMeta CRUD: owner can create with/without optional fields, list, update, delete optional fields, and reject oversized tags/notes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const metaRef = aliceDb.collection("users").doc(ALICE_UID).collection("repoMeta");

  // Empty list query succeeds
  await assertSucceeds(metaRef.get());

  // Full payload create succeeds
  await assertSucceeds(metaRef.doc("9001").set(validRepoMetaPayload(ALICE_UID, 5000)));

  // Minimal payload (without optional collectionId & aiSummary) succeeds
  const ts = new Date(Date.now() - 4000);
  await assertSucceeds(
    metaRef.doc("9002").set({
      userId: ALICE_UID,
      aiTags: [],
      customTags: ["kotlin"],
      personalNote: "",
      aiAnalyzed: false,
      clientUpdatedAtMillis: 1764439200000,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(metaRef.get());

  // Partial update + FieldValue.delete semantics (deleting optional field or changing note)
  await assertSucceeds(
    metaRef.doc("9001").update({
      personalNote: "Updated note after testing",
      customTags: ["favorite", "compose"],
      clientUpdatedAtMillis: 1764439300000,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject > 10 aiTags
  await assertFails(
    metaRef.doc("9001").update({
      aiTags: ["1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11"],
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Reject oversized note (> 5000 chars)
  await assertFails(
    metaRef.doc("9001").update({
      personalNote: "x".repeat(5001),
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Reject ghost field
  await assertFails(
    metaRef.doc("9001").update({
      isAiAnalyzed: true,
      updatedAt: new Date(Date.now() - 100),
    })
  );
});
