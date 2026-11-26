const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const APPROVED_EMAILS = [
  "approved1@gmail.com",
  "approved2@gmail.com",
  "approved3@gmail.com",
  "approved4@gmail.com",
  "approved5@gmail.com",
];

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

async function seedAccessList(emails = APPROVED_EMAILS) {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("config").doc("access").set({ approvedEmails: emails });
  });
}

function approvedDb(uid, email, emailVerified = true) {
  return testEnv.authenticatedContext(uid, { email, email_verified: emailVerified }).firestore();
}

function sampleSettings(uid, cloudStorage = { googleDriveEnabled: false, googleDriveAccessToken: "" }) {
  return {
    userId: uid,
    appraiser1Name: "Aravindhan",
    appraiser2Name: "Appraiser 2",
    helperName: "Vengatesan",
    split1: 37.5,
    split2: 37.5,
    splitHelper: 25.0,
    bankMode: "percent",
    bankShareValue: 50.0,
    feeMode: "fixed",
    feeStandard: 500.0,
    feeHigh: 1000.0,
    feeThreshold: 500000.0,
    feePercent: 0.2,
    feeMin: 0.0,
    feeMax: 0.0,
    packetRate: 100.0,
    reminderDays: 10,
    rateWhatsapp: "",
    rateProxy: "",
    rateFetchedAt: "",
    rateVia: "",
    agriPercent: 85.0,
    nonAgriPercent: 68.0,
    nonAgriAbove5lPercent: 65.0,
    rate: 7450.0,
    rateSavedFor: "2026-04-01",
    rateRounding: "nearest",
    branchName: "CUDDALORE",
    branchCode: "010400",
    reminder: { gross: false, nett: false, items: false, due: true, fontScale: 1, notice: "" },
    cloudStorage,
    updatedAt: "2026-04-01T10:00:00Z",
  };
}

function sampleCustomer(uid, id = "cust-a1b2c3d4") {
  return {
    id,
    userId: uid,
    name: "Ravi Kumar",
    mobile: "9876543210",
    altMobile: "9123456780",
    address: "Cuddalore",
    aadhaar: "123412341234",
    otherId: "",
    account: "",
    ifsc: "",
    bankCustomerId: "CIF-8899",
    nominee: "Lakshmi",
    nomineeRelation: "Spouse",
    nomineeAge: "34",
    photoId: "",
    kycPhotoIds: [],
    createdAt: "2026-04-01T10:00:00Z",
    updatedAt: "2026-04-01T10:00:00Z",
  };
}

function sampleLoan(uid, id = "L-1001", cid = "cust-a1b2c3d4") {
  return {
    id,
    userId: uid,
    cid,
    ledger: "GL/101/2026",
    loanAccountNumber: "010400GL001",
    loanType: "PA",
    bankCustomerId: "CIF-8899",
    altMobile: "9123456780",
    nominee: "Lakshmi",
    nomineeRelation: "Spouse",
    nomineeAge: "34",
    amount: 100000,
    charge: 500,
    received: 500,
    bankStaff: false,
    date: "2026-04-01",
    renewal: "2027-04-01",
    renewalStatus: "Active",
    renewedFrom: "",
    renewedTo: "",
    imageIds: [],
    previousImageIds: [],
    notes: "",
    alloc: { charge: 500, a1: 187.5, a2: 187.5, helper: 125, payA1: 62.5, payA2: 62.5 },
    renewalHistory: [{ date: "2026-04-01", action: "Loan registered" }],
    createdAt: "2026-04-01T10:00:00Z",
    updatedAt: "2026-04-01T10:00:00Z",
  };
}

test("Unauthenticated caller is denied read/write across config, legacy workspaces, and /users", async () => {
  await seedAccessList();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("config").doc("access").get());
  await assertFails(unauthDb.collection("config").doc("access").set({ approvedEmails: ["hacker@gmail.com"] }));
  await assertFails(unauthDb.collection("workspaces").doc("shared").collection("customers").get());
  await assertFails(unauthDb.collection("workspaces").doc("shared").collection("loans").get());
  await assertFails(unauthDb.collection("workspaces").doc("shared").collection("settings").doc("main").get());
  await assertFails(unauthDb.collection("workspaces").doc("shared").collection("customers").doc("cust-1").set(sampleCustomer("u1", "cust-1")));
  await assertFails(unauthDb.collection("users").doc("u1").collection("customers").get());
});

test("/config/{docId} cannot be read or modified by any client, even approved users", async () => {
  await seedAccessList();
  const db1 = approvedDb("uid_1", APPROVED_EMAILS[0], true);
  await assertFails(db1.collection("config").doc("access").get());
  await assertFails(db1.collection("config").doc("access").set({ approvedEmails: ["other@gmail.com"] }));
  await assertFails(db1.collection("config").doc("access").update({ approvedEmails: ["other@gmail.com"] }));
  await assertFails(db1.collection("config").doc("access").delete());
});

test("Each authorized account gets an isolated /users/{uid} workspace across all 8 collections with cross-user denial", async () => {
  await seedAccessList();
  const db1 = approvedDb("uid_1", APPROVED_EMAILS[0], true);
  const db2 = approvedDb("uid_2", APPROVED_EMAILS[4], true);
  const u1 = db1.collection("users").doc("uid_1");
  const u2 = db2.collection("users").doc("uid_2");

  await assertSucceeds(u1.collection("settings").doc("main").set(sampleSettings("uid_1")));
  await assertSucceeds(u1.collection("customers").doc("cust-a1b2c3d4").set(sampleCustomer("uid_1")));
  await assertSucceeds(u1.collection("loans").doc("L-1001").set(sampleLoan("uid_1")));
  await assertSucceeds(u1.collection("inspections").doc("IN-1").set({
    id: "IN-1",
    userId: "uid_1",
    date: "2026-04-01",
    branch: "CUDDALORE",
    packets: 5,
    rate: 100,
    charge: 500,
    received: 500,
    createdAt: "2026-04-01T10:00:00Z",
    updatedAt: "2026-04-01T10:00:00Z",
  }));
  await assertSucceeds(u1.collection("payments").doc("PAY-1").set({
    id: "PAY-1",
    userId: "uid_1",
    acct: "a2",
    date: "2026-04-01",
    amount: 200,
    note: "Settled",
    status: "active",
    createdAt: "2026-04-01T10:00:00Z",
    updatedAt: "2026-04-01T10:00:00Z",
    history: [{ at: "2026-04-01T10:00:00Z", action: "Recorded", amount: 200, date: "2026-04-01" }],
  }));
  await assertSucceeds(u1.collection("receivables").doc("REC-1").set({
    id: "REC-1",
    userId: "uid_1",
    sourceDate: "2026-04-01",
    amount: 300,
    description: "Adjustment",
    paid: 0,
    payments: [],
    createdAt: "2026-04-01T10:00:00Z",
    updatedAt: "2026-04-01T10:00:00Z",
  }));
  await assertSucceeds(u1.collection("holidays").doc("HOL-1").set({
    id: "HOL-1",
    userId: "uid_1",
    date: "2026-04-14",
    name: "Tamil New Year",
    createdAt: "2026-04-01T10:00:00Z",
    updatedAt: "2026-04-01T10:00:00Z",
  }));
  // Drive-only JPEG & PDF metadata (zero media bytes in Firestore)
  await assertSucceeds(u1.collection("photos").doc("img-1").set({
    id: "img-1",
    userId: "uid_1",
    loanId: "L-1001",
    customerId: "cust-a1b2c3d4",
    ledger: "GL/101/2026",
    type: "gold",
    mimeType: "image/jpeg",
    dataUrl: "",
    storageProvider: "gdrive",
    cloudUrl: "https://drive.google.com/file/d/driveFile123/view",
    filename: "gold.jpg",
    createdAt: "2026-04-01T10:00:00Z",
  }));
  await assertSucceeds(u1.collection("photos").doc("pdf-1").set({
    id: "pdf-1",
    userId: "uid_1",
    loanId: "",
    customerId: "cust-a1b2c3d4",
    ledger: "Ravi Kumar",
    type: "customer_kyc",
    mimeType: "application/pdf",
    dataUrl: "",
    storageProvider: "gdrive",
    cloudUrl: "https://drive.google.com/file/d/drivePdf456/view",
    filename: "aadhaar.pdf",
    createdAt: "2026-04-01T10:00:00Z",
  }));

  // 5th approved account has its own empty isolated space and CANNOT read or write uid_1's workspace
  const u2CustSnap = await assertSucceeds(u2.collection("customers").get());
  if (!u2CustSnap.empty) {
    throw new Error("Expected uid_2 isolated workspace to be empty");
  }
  await assertSucceeds(u2.collection("customers").doc("cust-u2").set(sampleCustomer("uid_2", "cust-u2")));
  await assertFails(db2.collection("users").doc("uid_1").collection("customers").get());
  await assertFails(db2.collection("users").doc("uid_1").collection("customers").doc("cust-a1b2c3d4").get());
  await assertFails(db2.collection("users").doc("uid_1").collection("loans").doc("L-1001").get());
  await assertFails(db2.collection("users").doc("uid_1").collection("settings").doc("main").get());
  await assertFails(db2.collection("users").doc("uid_1").collection("customers").doc("cust-a1b2c3d4").set(sampleCustomer("uid_2")));
  await assertFails(db2.collection("users").doc("uid_1").collection("customers").doc("cust-a1b2c3d4").delete());
});

test("Photos reject non-empty dataUrl in Firestore (zero media bytes stored in Firestore)", async () => {
  await seedAccessList();
  const u1 = approvedDb("uid_1", APPROVED_EMAILS[0], true).collection("users").doc("uid_1");

  await assertFails(u1.collection("photos").doc("img-raw").set({
    id: "img-raw",
    userId: "uid_1",
    loanId: "L-1001",
    customerId: "",
    ledger: "GL/101/2026",
    type: "gold",
    mimeType: "image/jpeg",
    dataUrl: "data:image/jpeg;base64,/9j/4AAQ",
    storageProvider: "local",
    cloudUrl: "",
    filename: "gold.jpg",
    createdAt: "2026-04-01T10:00:00Z",
  }));
});

test("/workspaces/shared rejects all client writes and cross-user reads while permitting own-record migration", async () => {
  await seedAccessList();
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const shared = ctx.firestore().collection("workspaces").doc("shared");
    await shared.collection("settings").doc("main").set(sampleSettings("uid_1"));
    await shared.collection("customers").doc("cust-own").set(sampleCustomer("uid_1", "cust-own"));
    await shared.collection("customers").doc("cust-other").set(sampleCustomer("uid_2", "cust-other"));
  });

  const db1 = approvedDb("uid_1", APPROVED_EMAILS[0], true);
  const db2 = approvedDb("uid_2", APPROVED_EMAILS[1], true);
  const shared1 = db1.collection("workspaces").doc("shared");
  const shared2 = db2.collection("workspaces").doc("shared");

  // Writes to /workspaces/shared are completely locked for all users
  await assertFails(shared1.collection("customers").doc("cust-new").set(sampleCustomer("uid_1", "cust-new")));
  await assertFails(shared1.collection("customers").doc("cust-own").set({ ...sampleCustomer("uid_1", "cust-own"), mobile: "9999900000" }, { merge: true }));
  await assertFails(shared1.collection("customers").doc("cust-own").delete());
  await assertFails(shared1.collection("settings").doc("main").set(sampleSettings("uid_1")));

  // Owner can read ONLY their own legacy records for one-time migration
  await assertSucceeds(shared1.collection("customers").where("userId", "==", "uid_1").get());
  await assertSucceeds(shared1.collection("customers").doc("cust-own").get());
  await assertSucceeds(shared1.collection("settings").doc("main").get());

  // Other approved users CANNOT list unfiltered or read another user's legacy docs/settings
  await assertFails(shared2.collection("customers").get());
  await assertFails(shared2.collection("customers").where("userId", "==", "uid_1").get());
  await assertFails(shared2.collection("customers").doc("cust-own").get());
  await assertFails(shared2.collection("settings").doc("main").get());
  await assertSucceeds(shared2.collection("customers").where("userId", "==", "uid_2").get());
});

test("Unauthorized accounts, unverified emails, and >5 authorized emails behave cleanly on /users/{uid}", async () => {
  await seedAccessList();
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc("uid_1").collection("customers").doc("cust-1").set(sampleCustomer("uid_1", "cust-1"));
  });

  // Unapproved verified account
  const intruderDb = approvedDb("intruder_uid", "intruder@gmail.com", true);
  await assertFails(intruderDb.collection("users").doc("intruder_uid").collection("customers").get());
  await assertFails(intruderDb.collection("users").doc("intruder_uid").collection("customers").doc("cust-2").set(sampleCustomer("intruder_uid", "cust-2")));
  await assertFails(intruderDb.collection("users").doc("uid_1").collection("customers").get());
  await assertFails(intruderDb.collection("workspaces").doc("shared").collection("customers").where("userId", "==", "intruder_uid").get());

  // Unverified email spoofing an approved email
  const unverifiedDb = approvedDb("spoof_uid", APPROVED_EMAILS[0], false);
  await assertFails(unverifiedDb.collection("users").doc("spoof_uid").collection("customers").get());
  await assertFails(unverifiedDb.collection("users").doc("spoof_uid").collection("customers").doc("cust-2").set(sampleCustomer("spoof_uid", "cust-2")));

  // Allowlist with more than 5 authorized accounts succeeds in own isolated /users/{uid} and denies unlisted accounts
  await seedAccessList([...APPROVED_EMAILS, "sixth@gmail.com", "seventh@gmail.com"]);
  const approved1 = approvedDb("uid_1", APPROVED_EMAILS[0], true);
  const sixthDb = approvedDb("uid_6", "sixth@gmail.com", true);
  await assertSucceeds(approved1.collection("users").doc("uid_1").collection("customers").get());
  await assertSucceeds(sixthDb.collection("users").doc("uid_6").collection("customers").get());
  await assertSucceeds(sixthDb.collection("users").doc("uid_6").collection("customers").doc("cust-6").set(sampleCustomer("uid_6", "cust-6")));
  await assertFails(intruderDb.collection("users").doc("intruder_uid").collection("customers").get());
});

test("Removing an email from /config/access immediately revokes further access", async () => {
  await seedAccessList();
  const u1 = approvedDb("uid_1", APPROVED_EMAILS[0], true).collection("users").doc("uid_1");
  const u2 = approvedDb("uid_2", APPROVED_EMAILS[1], true).collection("users").doc("uid_2");

  await assertSucceeds(u1.collection("customers").doc("cust-1").set(sampleCustomer("uid_1", "cust-1")));
  await assertSucceeds(u2.collection("customers").doc("cust-2").set(sampleCustomer("uid_2", "cust-2")));
  await assertSucceeds(u2.collection("customers").doc("cust-2").get());

  // Remove APPROVED_EMAILS[1] from backend allowlist
  await seedAccessList([APPROVED_EMAILS[0], APPROVED_EMAILS[2], APPROVED_EMAILS[3], APPROVED_EMAILS[4]]);

  // Immediate denial on read, update, and delete for removed account
  await assertFails(u2.collection("customers").doc("cust-2").get());
  await assertFails(u2.collection("customers").doc("cust-2").set(sampleCustomer("uid_2", "cust-2"), { merge: true }));
  await assertFails(u2.collection("customers").doc("cust-2").delete());

  // Remaining approved accounts retain access to their own workspace
  await assertSucceeds(u1.collection("customers").doc("cust-1").get());
});

test("Identity spoofing, immutable id change, shadow fields, negative amounts, and persisted OAuth tokens are rejected", async () => {
  await seedAccessList();
  const u1 = approvedDb("uid_1", APPROVED_EMAILS[0], true).collection("users").doc("uid_1");

  // Spoofed userId
  await assertFails(u1.collection("customers").doc("cust-1").set(sampleCustomer("uid_other", "cust-1")));

  // Shadow privilege/role field
  await assertFails(u1.collection("customers").doc("cust-1").set({ ...sampleCustomer("uid_1", "cust-1"), role: "admin" }));

  // Immutable id change on update
  await assertSucceeds(u1.collection("customers").doc("cust-1").set(sampleCustomer("uid_1", "cust-1")));
  await assertFails(u1.collection("customers").doc("cust-1").set(sampleCustomer("uid_1", "cust-RENAMED")));

  // Persisted OAuth tokens inside settings.cloudStorage MUST be rejected
  await assertFails(u1.collection("settings").doc("main").set(sampleSettings("uid_1", { googleDriveEnabled: true, googleDriveAccessToken: "ya29.secret_token" })));
  await assertFails(u1.collection("settings").doc("main").set(sampleSettings("uid_1", { oneDriveEnabled: true, oneDriveAccessToken: "od_secret_token" })));
  await assertFails(u1.collection("settings").doc("main").set(sampleSettings("uid_1", { dropboxEnabled: true, dropboxAccessToken: "dbx_secret_token" })));

  // Negative amount rejected
  await assertFails(u1.collection("loans").doc("L-1001").set({ ...sampleLoan("uid_1", "L-1001"), amount: -50 }));

  // Loan type allows PA, PF, empty string, or omitted, and rejects arbitrary strings
  await assertSucceeds(u1.collection("loans").doc("L-PA").set({ ...sampleLoan("uid_1", "L-PA"), loanType: "PA" }));
  await assertSucceeds(u1.collection("loans").doc("L-PF").set({ ...sampleLoan("uid_1", "L-PF"), loanType: "PF" }));
  await assertSucceeds(u1.collection("loans").doc("L-EMPTY").set({ ...sampleLoan("uid_1", "L-EMPTY"), loanType: "" }));
  const { loanType: _omitted, ...legacyLoan } = sampleLoan("uid_1", "L-LEGACY");
  await assertSucceeds(u1.collection("loans").doc("L-LEGACY").set(legacyLoan));
  await assertFails(u1.collection("loans").doc("L-BAD-TYPE").set({ ...sampleLoan("uid_1", "L-BAD-TYPE"), loanType: "OTHER" }));

  // Settings support Non-Agri (> 5L) percentage and WhatsApp group invite links up to 200 chars
  await assertSucceeds(u1.collection("settings").doc("main").set({
    ...sampleSettings("uid_1"),
    nonAgriAbove5lPercent: 65.0,
    rateWhatsapp: "https://chat.whatsapp.com/AbCdEfGhIjKlMnOpQrStUv"
  }));
  await assertFails(u1.collection("settings").doc("main").set({
    ...sampleSettings("uid_1"),
    rateWhatsapp: "https://chat.whatsapp.com/" + "a".repeat(200)
  }));
});

test("/users/access works as allowlist when /config/access is absent and cannot be read or modified by clients", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc("access").set({
      approvedEmails: [...APPROVED_EMAILS, "sixth@gmail.com"],
    });
  });

  const authorizedDb = approvedDb("uid_6", "sixth@gmail.com", true);
  const unauthorizedDb = approvedDb("intruder_uid", "intruder@gmail.com", true);

  // Clients cannot read or tamper with /users/access
  await assertFails(authorizedDb.collection("users").doc("access").get());
  await assertFails(authorizedDb.collection("users").doc("access").set({ approvedEmails: ["hacker@gmail.com"] }));
  await assertFails(authorizedDb.collection("users").doc("access").delete());

  // Authorized email in /users/access can access its own isolated /users/uid_6 workspace
  await assertSucceeds(authorizedDb.collection("users").doc("uid_6").collection("settings").doc("main").get());
  await assertSucceeds(authorizedDb.collection("users").doc("uid_6").collection("settings").doc("main").set(sampleSettings("uid_6")));
  await assertSucceeds(authorizedDb.collection("users").doc("uid_6").collection("customers").doc("cust-uaccess").set(sampleCustomer("uid_6", "cust-uaccess")));
  await assertSucceeds(authorizedDb.collection("users").doc("uid_6").collection("customers").get());

  // Unauthorized email is denied
  await assertFails(unauthorizedDb.collection("users").doc("intruder_uid").collection("settings").doc("main").get());
  await assertFails(unauthorizedDb.collection("users").doc("intruder_uid").collection("customers").get());
});

test("Customer links and External Bank Inspections enforce owner isolation and field validation", async () => {
  await seedAccessList();
  const db1 = approvedDb("uid_1", APPROVED_EMAILS[0], true);
  const db2 = approvedDb("uid_2", APPROVED_EMAILS[1], true);
  const u1 = db1.collection("users").doc("uid_1");

  // Customer with bidirectional link metadata succeeds
  await assertSucceeds(u1.collection("customers").doc("cust-linked").set({
    ...sampleCustomer("uid_1", "cust-linked"),
    links: [{ targetId: "cust-spouse", reason: "Shared Mobile Number", createdAt: "2026-04-01T10:00:00Z" }],
  }));

  // External inspection create, update, and invalid field rejection
  const validExt = {
    id: "EXT-101",
    userId: "uid_1",
    appraiserName: "K. Sundar",
    managerName: "M. Rajesh",
    packets: 24,
    dates: ["2026-04-01", "2026-04-02"],
    notes: "Vault audit verified",
    createdAt: "2026-04-01T10:00:00Z",
    updatedAt: "2026-04-02T10:00:00Z",
  };
  await assertSucceeds(u1.collection("externalInspections").doc("EXT-101").set(validExt));
  await assertSucceeds(u1.collection("externalInspections").doc("EXT-101").set({ ...validExt, packets: 30 }, { merge: true }));

  // Missing appraiserName or negative packets rejected
  await assertFails(u1.collection("externalInspections").doc("EXT-BAD1").set({ ...validExt, id: "EXT-BAD1", appraiserName: "" }));
  await assertFails(u1.collection("externalInspections").doc("EXT-BAD2").set({ ...validExt, id: "EXT-BAD2", packets: -2 }));

  // Cross-user access to externalInspections denied
  await assertFails(db2.collection("users").doc("uid_1").collection("externalInspections").get());
  await assertFails(db2.collection("users").doc("uid_1").collection("externalInspections").doc("EXT-101").delete());
});
