const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const OWNER_UID = "owner_101";
const DRIVER_UID = "driver_202";
const OUTSIDER_UID = "outsider_999";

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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

function nowPast() {
  return new Date(Date.now() - 2000);
}

test("Unauthenticated users are denied everywhere", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("users").doc(OWNER_UID).get());
  await assertFails(unauth.collection("fleets").get());
  await assertFails(unauth.collection("fleetInvites").doc("ABC123").get());
  await assertFails(
    unauth.collection("fleets").doc("fleet_1").set({
      ownerId: OWNER_UID,
      name: "Test",
      inviteCode: "ABC123",
      memberUids: [OWNER_UID],
      vehicleIds: [],
      createdAt: nowPast(),
      updatedAt: nowPast(),
    })
  );
});

test("User profile PII is strictly owner-only", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID).firestore();
  const ts = nowPast();

  await assertSucceeds(
    ownerDb.collection("users").doc(OWNER_UID).set({
      userId: OWNER_UID,
      displayName: "Daglas Owner",
      email: "daglas@example.com",
      webhookEnabled: false,
      pingIntervalSec: 5,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertFails(outsiderDb.collection("users").doc(OWNER_UID).get());
  await assertFails(
    outsiderDb.collection("users").doc(OWNER_UID).update({ displayName: "Hacked" })
  );
});

test("Fleet create, invite lookup, multi-user join, and vehicle live telemetry flow", async () => {
  const ownerDb = testEnv.authenticatedContext(OWNER_UID).firestore();
  const driverDb = testEnv.authenticatedContext(DRIVER_UID).firestore();
  const outsiderDb = testEnv.authenticatedContext(OUTSIDER_UID).firestore();
  const ts = nowPast();
  const fleetId = "fleet_alpha";
  const inviteCode = "FLT82K";
  const vehicleId = "veh_van01";

  // Owner creates fleet & invite
  await assertSucceeds(
    ownerDb.collection("fleets").doc(fleetId).set({
      ownerId: OWNER_UID,
      name: "North Logistics",
      inviteCode,
      memberUids: [OWNER_UID],
      vehicleIds: [],
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    ownerDb.collection("fleetInvites").doc(inviteCode).set({
      inviteCode,
      fleetId,
      fleetName: "North Logistics",
      ownerId: OWNER_UID,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Outsider cannot list invites or fleets
  await assertFails(outsiderDb.collection("fleetInvites").get());
  await assertFails(outsiderDb.collection("fleets").get());

  // Owner creates vehicle and registers ID
  await assertSucceeds(
    ownerDb.collection("fleets").doc(fleetId).collection("vehicles").doc(vehicleId).set({
      fleetId,
      ownerId: OWNER_UID,
      memberUids: [OWNER_UID],
      name: "Delivery Van 01",
      plateNumber: "CA-9482",
      vehicleType: "VAN",
      status: "OFFLINE",
      driverUid: "",
      driverName: "",
      latitude: 0,
      longitude: 0,
      speedKmh: 0,
      headingDeg: 0,
      accuracyM: 0,
      batteryPct: -1,
      hasFix: false,
      trackingActive: false,
      lastPingMs: 0,
      pingCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Driver cannot read vehicle before joining
  await assertFails(
    driverDb.collection("fleets").doc(fleetId).collection("vehicles").doc(vehicleId).get()
  );

  // Driver looks up invite code and self-joins fleet
  await assertSucceeds(driverDb.collection("fleetInvites").doc(inviteCode).get());
  await assertSucceeds(
    driverDb.collection("fleets").doc(fleetId).update({
      memberUids: [OWNER_UID, DRIVER_UID],
      updatedAt: nowPast(),
    })
  );

  // Driver creates own member profile (cannot escalate role to OWNER!)
  await assertFails(
    driverDb.collection("fleets").doc(fleetId).collection("members").doc(DRIVER_UID).set({
      userId: DRIVER_UID,
      fleetId,
      displayName: "Driver Sam",
      role: "OWNER",
      lastSeenMs: Date.now(),
      memberUids: [OWNER_UID, DRIVER_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    driverDb.collection("fleets").doc(fleetId).collection("members").doc(DRIVER_UID).set({
      userId: DRIVER_UID,
      fleetId,
      displayName: "Driver Sam",
      role: "DRIVER",
      lastSeenMs: Date.now(),
      memberUids: [OWNER_UID, DRIVER_UID],
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Driver syncs self into vehicle memberUids and streams live GPS telemetry
  await assertSucceeds(
    driverDb.collection("fleets").doc(fleetId).collection("vehicles").doc(vehicleId).update({
      memberUids: [OWNER_UID, DRIVER_UID],
      updatedAt: nowPast(),
    })
  );
  await assertSucceeds(
    driverDb.collection("fleets").doc(fleetId).collection("vehicles").doc(vehicleId).update({
      status: "MOVING",
      driverUid: DRIVER_UID,
      driverName: "Driver Sam",
      latitude: 37.7749,
      longitude: -122.4194,
      speedKmh: 58.4,
      headingDeg: 142.0,
      accuracyM: 6.5,
      batteryPct: 84,
      hasFix: true,
      trackingActive: true,
      lastPingMs: Date.now(),
      pingCount: 1,
      updatedAt: nowPast(),
    })
  );

  // Driver lists vehicles with memberUids filter (unfiltered list fails!)
  await assertSucceeds(
    driverDb
      .collection("fleets")
      .doc(fleetId)
      .collection("vehicles")
      .where("memberUids", "array-contains", DRIVER_UID)
      .get()
  );
  await assertFails(
    driverDb.collection("fleets").doc(fleetId).collection("vehicles").get()
  );

  // Driver records immutable track point
  const trackRef = driverDb
    .collection("fleets")
    .doc(fleetId)
    .collection("vehicles")
    .doc(vehicleId)
    .collection("tracks")
    .doc("trk_1");
  await assertSucceeds(
    trackRef.set({
      fleetId,
      vehicleId,
      recordedByUid: DRIVER_UID,
      memberUids: [OWNER_UID, DRIVER_UID],
      latitude: 37.7749,
      longitude: -122.4194,
      speedKmh: 58.4,
      headingDeg: 142.0,
      accuracyM: 6.5,
      recordedAtMs: Date.now(),
      createdAt: ts,
    })
  );
  await assertFails(trackRef.update({ speedKmh: 0 }));

  // Outsider still blocked from fleet & vehicle
  await assertFails(outsiderDb.collection("fleets").doc(fleetId).get());
  await assertFails(
    outsiderDb.collection("fleets").doc(fleetId).collection("vehicles").doc(vehicleId).get()
  );

  // Invalid coordinates / ghost field / future timestamp rejected
  await assertFails(
    driverDb.collection("fleets").doc(fleetId).collection("vehicles").doc(vehicleId).update({
      latitude: 120.0,
      updatedAt: nowPast(),
    })
  );
  await assertFails(
    driverDb.collection("fleets").doc(fleetId).collection("vehicles").doc(vehicleId).update({
      ghostField: "bad",
      updatedAt: nowPast(),
    })
  );
  await assertFails(
    driverDb.collection("fleets").doc(fleetId).collection("vehicles").doc(vehicleId).update({
      speedKmh: 10.0,
      updatedAt: new Date(Date.now() + 60000),
    })
  );
});
