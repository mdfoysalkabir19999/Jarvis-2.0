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

test("Unauthenticated user cannot read or write any user collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 2000);

  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/conversations`).get()
  );
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/modes`).get()
  );
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/briefs`).get()
  );
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/conversations`).doc("conv_1").set({
      title: "Unauthorized",
      modelName: "gemini-3.8-flash",
      modeName: "Jarvis Core",
      systemPrompt: "You are Jarvis.",
      lastMessagePreview: "Hi",
      messageCount: 1,
      createdAt: past,
      updatedAt: past,
    })
  );
});

test("Authenticated owner: valid conversation, message create, partial update, and delete", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const updated = new Date(Date.now() - 1000);

  const convRef = aliceDb
    .collection(`users/${ALICE_UID}/conversations`)
    .doc("conv_1");

  await assertSucceeds(
    convRef.set({
      title: "Architecture Review",
      modelName: "gemini-3.8-flash",
      modeName: "Code Architect",
      systemPrompt: "Help design clean Kotlin code.",
      lastMessagePreview: "Let's review the schema.",
      messageCount: 1,
      createdAt: created,
      updatedAt: created,
    })
  );

  // List subcollection matches Kotlin query
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/conversations`)
      .orderBy("updatedAt", "desc")
      .get()
  );

  // Valid message inside existing conversation
  const msgRef = convRef.collection("messages").doc("msg_1");
  await assertSucceeds(
    msgRef.set({
      role: "user",
      text: "How should I structure App Check?",
      hasImage: false,
      modelName: "gemini-3.8-flash",
      createdAt: created,
    })
  );

  // Messages are immutable on update
  await assertFails(msgRef.update({ text: "Tampered" }));

  // Partial conversation update preserving createdAt succeeds
  await assertSucceeds(
    convRef.update({
      lastMessagePreview: "Use configureAppCheck(this, intent) in MainActivity.",
      messageCount: 2,
      updatedAt: updated,
    })
  );

  // Reject mutating immutable createdAt
  await assertFails(
    convRef.update({
      createdAt: updated,
      updatedAt: updated,
    })
  );

  // Reject ghost field or @DocumentId 'id' in payload
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/conversations`).doc("conv_2").set({
      id: "conv_2",
      title: "Bad ID Field",
      modelName: "gemini-3.8-flash",
      modeName: "Jarvis Core",
      systemPrompt: "You are Jarvis.",
      lastMessagePreview: "Test",
      messageCount: 0,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection(`users/${ALICE_UID}/conversations`).doc("conv_future").set({
      title: "Future",
      modelName: "gemini-3.8-flash",
      modeName: "Jarvis Core",
      systemPrompt: "You are Jarvis.",
      lastMessagePreview: "Test",
      messageCount: 0,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: created,
    })
  );

  // Reject message under non-existent parent conversation
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/conversations/missing_conv/messages`)
      .doc("msg_orphan")
      .set({
        role: "user",
        text: "Orphan message",
        hasImage: false,
        modelName: "gemini-3.8-flash",
        createdAt: created,
      })
  );

  await assertSucceeds(msgRef.delete());
  await assertSucceeds(convRef.delete());
});

test("Cross-user isolation: Bob cannot read or write Alice's conversations, modes, or briefs", async () => {
  const created = new Date(Date.now() - 10000);
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.doc(`users/${ALICE_UID}/conversations/conv_a`).set({
      title: "Alice Private",
      modelName: "gemini-3.8-flash",
      modeName: "Jarvis Core",
      systemPrompt: "Private",
      lastMessagePreview: "Secret",
      messageCount: 1,
      createdAt: created,
      updatedAt: created,
    });
    await db.doc(`users/${ALICE_UID}/modes/mode_a`).set({
      name: "Private Mode",
      description: "Desc",
      systemPrompt: "Prompt",
      category: "CUSTOM",
      createdAt: created,
      updatedAt: created,
    });
    await db.doc(`users/${ALICE_UID}/briefs/brief_a`).set({
      title: "Alice Brief",
      summary: "Summary",
      priority: "HIGH",
      steps: ["Step 1"],
      completedIndices: [],
      createdAt: created,
      updatedAt: created,
    });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection(`users/${ALICE_UID}/conversations`).get());
  await assertFails(bobDb.doc(`users/${ALICE_UID}/conversations/conv_a`).get());
  await assertFails(
    bobDb.doc(`users/${ALICE_UID}/conversations/conv_a`).update({ title: "Hacked" })
  );
  await assertFails(bobDb.doc(`users/${ALICE_UID}/modes/mode_a`).get());
  await assertFails(bobDb.doc(`users/${ALICE_UID}/briefs/brief_a`).delete());
});

test("Modes & Briefs: valid create, update, and validation bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  const updated = new Date(Date.now() - 1000);

  const modeRef = aliceDb.collection(`users/${ALICE_UID}/modes`).doc("mode_1");
  await assertSucceeds(
    modeRef.set({
      name: "Kotlin Reviewer",
      description: "Reviews Compose and Coroutines patterns.",
      systemPrompt: "You are a senior Kotlin and Compose architect.",
      category: "CODING",
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    modeRef.update({
      name: "Kotlin & Compose Architect",
      updatedAt: updated,
    })
  );

  // Invalid category fails
  await assertFails(
    modeRef.update({
      category: "INVALID_CAT",
      updatedAt: updated,
    })
  );

  const briefRef = aliceDb.collection(`users/${ALICE_UID}/briefs`).doc("brief_1");
  await assertSucceeds(
    briefRef.set({
      title: "Launch Readiness",
      summary: "Verify App Check, rules, and build.",
      priority: "HIGH",
      steps: ["Test rules", "Compile APK", "Verify UI"],
      completedIndices: [0],
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    briefRef.update({
      completedIndices: [0, 1],
      updatedAt: updated,
    })
  );

  // Ghost field rejected
  await assertFails(
    briefRef.update({
      isAdmin: true,
      updatedAt: updated,
    })
  );
});
