const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const DATABASE_ID = "ai-studio-android-vehiclue-e1ec9534-8fad-41ac-a090-42e32562d084";
const ALICE_UID = "alice_vehiclue_123";
const BOB_UID = "bob_vehiclue_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validVehiclePayload(uid, overrides = {}) {
  const past = new Date(Date.now() - 2000);
  return {
    userId: uid,
    make: "Porsche",
    model: "911 Carrera",
    year: "2023",
    trim: "Base Coupe",
    estimatedMarketValue: "$108,000 - $122,000",
    fuelEfficiency: "18 MPG City / 25 MPG Hwy / 20 MPG Combined",
    fuelType: "Premium Gasoline",
    tireSize: "Front: 235/40ZR19, Rear: 295/35ZR20",
    oilType: "0W-40 Full Synthetic (8.5 qt)",
    wiperType: "22\" Driver / 19\" Passenger (Pinch Tab)",
    batteryType: "12V Group 48 (H6) AGM (700 CCA)",
    summary: "Rear-engine sports coupe with iconic matrix LED headlights.",
    confidence: "High (95%)",
    userNote: "Spotted downtown",
    similarVehicles: [
      {
        make: "BMW",
        model: "M4",
        year: "2023",
        reason: "Twin-turbo sports coupe performance rival",
        estimatedMarketValue: "$76,000 - $86,000",
        fuelEfficiency: "16 MPG City / 23 MPG Hwy",
      },
    ],
    starred: false,
    createdAt: past,
    updatedAt: past,
    ...overrides,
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

test("Unauthenticated user cannot read or write savedVehicles", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore(DATABASE_ID);
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/savedVehicles`).get());
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/savedVehicles`).doc("scan_1").set(validVehiclePayload(ALICE_UID))
  );
});

test("Owner can create, list, partially update, and delete savedVehicle matching Kotlin repository", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const col = aliceDb.collection(`users/${ALICE_UID}/savedVehicles`);

  // Empty collection list succeeds
  await assertSucceeds(col.get());

  // Create without @DocumentId `id` field succeeds
  await assertSucceeds(col.doc("scan_1").set(validVehiclePayload(ALICE_UID)));

  // List non-empty collection succeeds
  await assertSucceeds(col.get());

  // Partial update: toggle starred
  await assertSucceeds(
    col.doc("scan_1").update({
      starred: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Partial update: edit userNote
  await assertSucceeds(
    col.doc("scan_1").update({
      userNote: "Great weekend car candidate",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Delete succeeds
  await assertSucceeds(col.doc("scan_1").delete());
});

test("Cross-user isolation: Bob cannot read, create, update, or delete Alice's savedVehicles", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    await context
      .firestore(DATABASE_ID)
      .collection(`users/${ALICE_UID}/savedVehicles`)
      .doc("scan_alice")
      .set(validVehiclePayload(ALICE_UID));
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore(DATABASE_ID);
  await assertFails(bobDb.collection(`users/${ALICE_UID}/savedVehicles`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/savedVehicles`).doc("scan_alice").get());
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/savedVehicles`).doc("scan_bob").set(validVehiclePayload(ALICE_UID))
  );
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/savedVehicles`).doc("scan_alice").update({
      starred: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(bobDb.collection(`users/${ALICE_UID}/savedVehicles`).doc("scan_alice").delete());
});

test("Security bounds: reject ghost fields, @DocumentId `id`, immutable createdAt change, future timestamps, and oversized strings", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore(DATABASE_ID);
  const col = aliceDb.collection(`users/${ALICE_UID}/savedVehicles`);

  // Reject ghost field
  await assertFails(
    col.doc("scan_ghost").set(validVehiclePayload(ALICE_UID, { isAdmin: true }))
  );

  // Reject `@DocumentId` `id` field inside document body
  await assertFails(
    col.doc("scan_with_id").set(validVehiclePayload(ALICE_UID, { id: "scan_with_id" }))
  );

  // Reject future timestamp
  await assertFails(
    col.doc("scan_future").set(validVehiclePayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) }))
  );

  // Reject oversized make
  await assertFails(
    col.doc("scan_big").set(validVehiclePayload(ALICE_UID, { make: "A".repeat(200) }))
  );

  // Create valid doc then reject immutable createdAt or make modification via update
  await assertSucceeds(col.doc("scan_valid").set(validVehiclePayload(ALICE_UID)));
  await assertFails(
    col.doc("scan_valid").update({
      createdAt: new Date(Date.now() - 100),
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(
    col.doc("scan_valid").update({
      make: "Ferrari",
      updatedAt: new Date(Date.now() - 100),
    })
  );
});
