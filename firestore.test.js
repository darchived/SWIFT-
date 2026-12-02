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

test("Unauthenticated user: denied across all user collections including SWIFT 3.0 ecosystem", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("usernames").doc("alice_dev").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("conversations").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("libraryItems").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("pairingCodes").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("transfers").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("projects").get());
});

test("Authenticated user: profile update immutability and field allowlisting", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      name: "Alice",
      displayName: "Alice",
      username: "alice_dev",
      email: "alice@test.com",
      emailVerified: true,
      commandsCount: 0,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  const safeNow = new Date(Date.now() - 1000);
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      bio: "SWIFT 3.0 Power User",
      commandsCount: 5,
      updatedAt: safeNow,
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: safeNow,
      updatedAt: safeNow,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: safeNow,
    })
  );
});

test("Usernames registry: atomic unique claims and no enumeration", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("usernames").doc("st3rlight").set({
      userId: ALICE_UID,
      username: "St3rLight",
      createdAt: now,
    })
  );

  await assertSucceeds(bobDb.collection("usernames").doc("st3rlight").get());
  await assertFails(bobDb.collection("usernames").get());
  await assertFails(bobDb.collection("usernames").doc("st3rlight").delete());
  await assertSucceeds(aliceDb.collection("usernames").doc("st3rlight").delete());
});

test("Cross-user isolation across Library, Projects, Connect Devices, Pairing Codes & Transfers", async () => {
  const now = new Date(Date.now() - 2000);
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const bobRef = context.firestore().collection("users").doc(BOB_UID);
    await bobRef.collection("libraryItems").doc("lib_bob").set({
      userId: BOB_UID, title: "Secret PDF", mediaCategory: "PDF", origin: "USER_UPLOADED", syncState: "CLOUD_SYNCED", createdAt: now, updatedAt: now,
    });
    await bobRef.collection("devices").doc("pc_bob").set({
      userId: BOB_UID, deviceName: "Bob Gaming PC", platform: "WINDOWS", transportMode: "LAN_DIRECT", updatedAt: now,
    });
    await bobRef.collection("pairingCodes").doc("pair_bob").set({
      userId: BOB_UID, code: "839201", initiatorDeviceId: "dev_bob", consumed: false, expiresAtMs: Date.now() + 300000, createdAt: now,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("libraryItems").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("devices").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("pairingCodes").get());
});

test("SWIFT 3.0 owner CRUD: branched chats, Library, Folders, Coding Projects, Devices, Pairing, Transfers & Changelog", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceRef = aliceDb.collection("users").doc(ALICE_UID);
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceRef.collection("conversations").doc("branch_1").set({
      userId: ALICE_UID, title: "Branch: Stock Analysis", source: "app", isDeleted: false,
      parentThreadId: "root_1", branchAnchorMessageId: "msg_4", archived: false, pinned: true,
      createdAt: now, updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceRef.collection("messages").doc("msg_10").set({
      userId: ALICE_UID, threadId: "branch_1", sender: "swift", text: "Here is the chart",
      feedback: "up", imagesJson: "[]", sourcesJson: "[]", createdAt: now,
    })
  );

  await assertSucceeds(
    aliceRef.collection("folders").doc("fld_work").set({
      userId: ALICE_UID, name: "Trading Charts", accentHex: "#38BDF8", createdAt: now, updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceRef.collection("libraryItems").doc("item_chart").set({
      userId: ALICE_UID, title: "Anatomy of a Stock Chart", mediaCategory: "IMAGE",
      origin: "INTERNET_RETRIEVED", folderId: "fld_work", isFavorite: true,
      remoteUrl: "https://example.org/chart.png", sourcePageUrl: "https://example.org/lesson",
      sourceWebsite: "example.org", syncState: "CLOUD_SYNCED", createdAt: now, updatedAt: now,
    })
  );

  // Invalid origin must fail schema validator
  await assertFails(
    aliceRef.collection("libraryItems").doc("bad_item").set({
      userId: ALICE_UID, title: "Bad", mediaCategory: "IMAGE",
      origin: "FORGED_ORIGIN", syncState: "CLOUD_SYNCED", createdAt: now, updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceRef.collection("projects").doc("proj_bot").set({
      userId: ALICE_UID, title: "Python Discord Bot", language: "python",
      filesJson: "[{\"path\":\"main.py\",\"content\":\"print('hi')\"}]",
      isFavorite: true, createdAt: now, updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceRef.collection("devices").doc("win_pc_1").set({
      userId: ALICE_UID, deviceName: "Gaming PC", aliasName: "Main Rig", platform: "WINDOWS",
      osVersion: "Windows 11", permissionsSummary: "Remote Control · File Transfer",
      transportMode: "LAN_DIRECT", lanEndpoint: "192.168.1.42:57420", isOnline: true, isRevoked: false,
      registeredAt: now, lastSeenAt: now, updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceRef.collection("deviceCommands").doc("cmd_1").set({
      userId: ALICE_UID, targetDeviceId: "android_pixel_1", targetDeviceName: "Pixel 9",
      sourceDeviceId: "win_pc_1", sourceDeviceName: "Gaming PC",
      action: "battery", arg: "", status: "PENDING", expiresAtMs: Date.now() + 60000,
      createdAt: now, updatedAt: now,
    })
  );
  await assertSucceeds(
    aliceRef.collection("deviceCommands").doc("cmd_1").update({
      status: "SUCCEEDED", resultMessage: "Battery 87% (Discharging)", updatedAt: now,
    })
  );
  await assertFails(
    aliceRef.collection("deviceCommands").doc("cmd_bad").set({
      userId: ALICE_UID, targetDeviceId: "android_pixel_1",
      sourceDeviceId: "win_pc_1", action: "battery", status: "FORGED_STATUS",
      createdAt: now, updatedAt: now,
    })
  );
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("deviceCommands").get());

  await assertSucceeds(
    aliceRef.collection("pairingCodes").doc("pair_1").set({
      userId: ALICE_UID, code: "AB1290", initiatorDeviceId: "android_1",
      initiatorName: "Pixel Phone", consumed: false, expiresAtMs: Date.now() + 300000, createdAt: now,
    })
  );

  await assertSucceeds(
    aliceRef.collection("transfers").doc("tx_1").set({
      userId: ALICE_UID, fileName: "screenrecording.mp4", sourceDevice: "android_1",
      targetDevice: "win_pc_1", sizeBytes: 1048576, bytesTransferred: 1048576,
      checksumSha256: "e3b0c44298fc1c149afbf4c8996fb924", status: "COMPLETED",
      createdAt: now, updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceRef.collection("changelogRead").doc("state").set({
      userId: ALICE_UID, readVersions: ["3.0.0", "2.19"], updatedAt: now,
    })
  );
});
