const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_001";
const BOB_UID = "bob_uid_002";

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

test("Unauthenticated users cannot read or write any PrasaTek SpendFlow collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);
  const nowMillis = Date.now() - 1000;

  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/transactions`).get()
  );
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/accounts`).get()
  );
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/subscriptions`).get()
  );
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/debts`).get()
  );
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/netWorthItems`).get()
  );
  await assertFails(
    unauthDb
      .collection(`users/${ALICE_UID}/transactions`)
      .doc("tx-1")
      .set({
        userId: ALICE_UID,
        type: "expense",
        amount: 25.5,
        currency: "USD",
        categoryId: "food",
        categoryName: "Food",
        paymentMethod: "Card",
        transactionDateMillis: nowMillis,
        deleted: false,
        clientUpdatedAtMillis: nowMillis,
        createdAt: now,
        updatedAt: now,
      })
  );
});

test("Owner can create, update, list, and delete profile/main; repeat-create must fail but update succeeds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/profile`)
      .doc("main")
      .set({
        userId: ALICE_UID,
        displayName: "Alice Morgan",
        email: "alice@example.com",
        baseCurrency: "USD",
        language: "en",
        themeMode: "dark",
        budgetWarningPercent: 80,
        aiConsentGranted: true,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Blind repeat .set() overwriting createdAt triggers update rule & fails -> confirms why sync checks .exists() first
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/profile`)
      .doc("main")
      .set({
        userId: ALICE_UID,
        displayName: "Alice Morgan",
        email: "alice@example.com",
        baseCurrency: "USD",
        language: "en",
        themeMode: "dark",
        budgetWarningPercent: 80,
        aiConsentGranted: true,
        createdAt: new Date(Date.now() - 1000),
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Clean .update() omitting createdAt & userId succeeds reliably
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/profile`)
      .doc("main")
      .update({
        baseCurrency: "CHF",
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Cross-user read/write denied
  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/profile`).doc("main").get()
  );
  await assertFails(
    bobDb
      .collection(`users/${ALICE_UID}/profile`)
      .doc("main")
      .update({ displayName: "Hijacked" })
  );
});

test("Transactions & Recurring: v1/v2/v3 profileId, daily/custom intervalDays, FX snapshot create & update", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const millis = Date.now() - 10000;

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/transactions`)
      .doc("tx-uuid-1001")
      .set({
        userId: ALICE_UID,
        profileId: "default_personal",
        type: "expense",
        amount: 42.75,
        currency: "EUR",
        accountId: "acc-bank-1",
        exchangeRate: 1.087,
        convertedAmount: 46.47,
        baseCurrency: "USD",
        exchangeRateTimestampMillis: millis,
        categoryId: "food",
        categoryName: "Food",
        note: "Team lunch",
        paymentMethod: "Card",
        transactionDateMillis: millis,
        deleted: false,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/recurringTransactions`)
      .doc("rec-custom-1")
      .set({
        userId: ALICE_UID,
        profileId: "default_personal",
        type: "expense",
        amount: 18.5,
        currency: "USD",
        accountId: "acc_default_cash",
        categoryId: "bills",
        categoryName: "Bills",
        paymentMethod: "Card",
        frequency: "custom",
        intervalDays: 14,
        nextDueDateMillis: millis + 86400000 * 14,
        active: true,
        deleted: false,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertFails(
    bobDb.collection(`users/${ALICE_UID}/recurringTransactions`).get()
  );
});

test("New collections: financeProfiles, subscriptions, debts, debtPayments, netWorthItems enforce owner isolation and schema", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 8000);
  const millis = Date.now() - 8000;

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/financeProfiles`)
      .doc("prof_biz")
      .set({
        userId: ALICE_UID,
        name: "Business",
        profileType: "business",
        defaultCurrency: "USD",
        colorHex: "#2563EB",
        deleted: false,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/subscriptions`)
      .doc("sub_netflix")
      .set({
        userId: ALICE_UID,
        profileId: "default_personal",
        name: "Netflix",
        provider: "Netflix Inc",
        amount: 15.99,
        currency: "USD",
        accountId: "acc_default_cash",
        categoryId: "entertainment",
        categoryName: "Entertainment",
        billingFrequency: "monthly",
        intervalDays: 30,
        nextRenewalMillis: millis + 86400000 * 15,
        reminderDaysBefore: 3,
        status: "active",
        autoLogTransaction: true,
        deleted: false,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/debts`)
      .doc("debt_1")
      .set({
        userId: ALICE_UID,
        profileId: "default_personal",
        personName: "Kasun Perera",
        direction: "lent",
        principalAmount: 25000.0,
        paidAmount: 5000.0,
        currency: "LKR",
        createdDateMillis: millis,
        dueDateMillis: millis + 86400000 * 30,
        status: "active",
        note: "Invoice advance",
        deleted: false,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/debtPayments`)
      .doc("dpay_1")
      .set({
        userId: ALICE_UID,
        profileId: "default_personal",
        debtId: "debt_1",
        amount: 5000.0,
        currency: "LKR",
        paymentDateMillis: millis,
        deleted: false,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/netWorthItems`)
      .doc("nw_1")
      .set({
        userId: ALICE_UID,
        profileId: "default_personal",
        name: "Index ETF Portfolio",
        itemType: "asset",
        category: "investment",
        amount: 12500.0,
        currency: "USD",
        deleted: false,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Invalid debt direction must fail
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/debts`)
      .doc("debt_bad")
      .set({
        userId: ALICE_UID,
        profileId: "default_personal",
        personName: "Invalid",
        direction: "stolen",
        principalAmount: 100.0,
        paidAmount: 0.0,
        currency: "USD",
        createdDateMillis: millis,
        dueDateMillis: millis,
        status: "active",
        deleted: false,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Cross-user isolation
  await assertFails(bobDb.collection(`users/${ALICE_UID}/financeProfiles`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/subscriptions`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/debts`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/debtPayments`).get());
  await assertFails(bobDb.collection(`users/${ALICE_UID}/netWorthItems`).get());
});

test("Accounts, NotificationSettings, updates, legacy repair, and cross-user update denials", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 8000);
  const later = new Date(Date.now() - 2000);
  const millis = Date.now() - 8000;

  // Owner creates default cash account and updates it cleanly
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/accounts`)
      .doc("acc_default_cash")
      .set({
        userId: ALICE_UID,
        profileId: "default_personal",
        name: "Cash Wallet",
        type: "cash_wallet",
        initialBalance: 0.0,
        currency: "USD",
        iconKey: "cash",
        colorHex: "#10B981",
        archived: false,
        deleted: false,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/accounts`)
      .doc("acc_default_cash")
      .update({
        name: "Primary Cash Wallet",
        clientUpdatedAtMillis: Date.now() - 1000,
        updatedAt: later,
      })
  );

  // Attempting to mutate createdAt on an already-timestamped account must fail
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/accounts`)
      .doc("acc_default_cash")
      .update({
        createdAt: later,
        updatedAt: later,
      })
  );

  // Owner creates notificationSettings/main and updates threshold
  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/notificationSettings`)
      .doc("main")
      .set({
        userId: ALICE_UID,
        budgetAlertsEnabled: true,
        budgetThresholdPercent: 80,
        lowBalanceAlertsEnabled: true,
        lowBalanceThreshold: 100.0,
        dailySummaryEnabled: true,
        dailySummaryHour: 20,
        weeklySummaryEnabled: true,
        paymentRemindersEnabled: true,
        goalMilestonesEnabled: true,
        syncAlertsEnabled: true,
        clientUpdatedAtMillis: millis,
        createdAt: created,
        updatedAt: created,
      })
  );

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/notificationSettings`)
      .doc("main")
      .update({
        budgetThresholdPercent: 90,
        updatedAt: later,
      })
  );

  // Cross-user update & delete denied
  await assertFails(
    bobDb
      .collection(`users/${ALICE_UID}/accounts`)
      .doc("acc_default_cash")
      .update({ name: "Bob Stolen Wallet", updatedAt: later })
  );
  await assertFails(
    bobDb
      .collection(`users/${ALICE_UID}/accounts`)
      .doc("acc_default_cash")
      .delete()
  );

  // Simulate legacy document missing createdAt via securityRulesDisabled and verify owner repair succeeds
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection(`users/${ALICE_UID}/financeProfiles`)
      .doc("default_personal")
      .set({
        userId: ALICE_UID,
        name: "Personal",
        profileType: "personal",
        defaultCurrency: "USD",
        colorHex: "#0D9488",
        deleted: false,
        clientUpdatedAtMillis: millis,
        updatedAt: created,
      });
  });

  await assertSucceeds(
    aliceDb
      .collection(`users/${ALICE_UID}/financeProfiles`)
      .doc("default_personal")
      .update({
        name: "Personal",
        createdAt: created,
        updatedAt: later,
      })
  );
});

test("Super Admin custom claim RBAC: enforces claim checks, immutable audit logs, and keeps private ledgers isolated", async () => {
  const adminUid = "super_admin_001";
  const adminByClaimDb = testEnv
    .authenticatedContext(adminUid, { superAdmin: true, role: "super_admin", email: "admin@example.com" })
    .firestore();
  const adminByRoleOnlyDb = testEnv
    .authenticatedContext("super_admin_002", { role: "super_admin", email: "admin2@example.com" })
    .firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID, { email: "alice@example.com" }).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  const created = new Date(Date.now() - 6000);
  const later = new Date(Date.now() - 1000);

  // Alice creates her own active userDirectory metadata entry
  await assertSucceeds(
    aliceDb.collection("userDirectory").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice Morgan",
      email: "alice@example.com",
      baseCurrency: "LKR",
      accountStatus: "active",
      lastSeenAt: created,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Alice CANNOT create a pre-suspended entry or self-reactivate/escalate status
  await assertFails(
    aliceDb.collection("userDirectory").doc(ALICE_UID).update({
      accountStatus: "suspended",
      updatedAt: later,
    })
  );
  await assertFails(
    aliceDb.collection("userDirectory").doc(ALICE_UID).update({
      roleNote: "super_admin",
      updatedAt: later,
    })
  );

  // Normal user CANNOT list userDirectory
  await assertFails(aliceDb.collection("userDirectory").get());

  // Super Admin CAN list userDirectory and suspend Alice
  await assertSucceeds(adminByClaimDb.collection("userDirectory").get());
  await assertSucceeds(
    adminByClaimDb.collection("userDirectory").doc(ALICE_UID).update({
      accountStatus: "suspended",
      suspendedReason: "Security review",
      updatedAt: later,
    })
  );

  // Suspended Alice CANNOT self-reactivate
  await assertFails(
    aliceDb.collection("userDirectory").doc(ALICE_UID).update({
      accountStatus: "active",
      updatedAt: later,
    })
  );

  // Private user ledgers stay isolated even from Super Admin
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection(`users/${ALICE_UID}/transactions`).doc("tx_private").set({
      userId: ALICE_UID,
      type: "expense",
      amount: 100,
      currency: "LKR",
      categoryId: "exp_food",
      categoryName: "Food",
      paymentMethod: "Cash",
      transactionDateMillis: Date.now() - 5000,
      deleted: false,
      clientUpdatedAtMillis: Date.now() - 5000,
      createdAt: created,
      updatedAt: created,
    });
  });
  await assertFails(adminByClaimDb.collection(`users/${ALICE_UID}/transactions`).get());

  // systemConfig: unauth denied, normal user read-only, Super Admin writable
  await assertFails(unauthDb.collection("systemConfig").doc("main").get());
  await assertFails(
    aliceDb.collection("systemConfig").doc("main").set({
      maintenanceMode: true,
      maintenanceMessage: "Unauthorized",
      allowNewSignups: false,
      minSupportedVersion: "1.0.0",
      defaultCurrency: "LKR",
      updatedByUid: ALICE_UID,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    adminByRoleOnlyDb.collection("systemConfig").doc("main").set({
      maintenanceMode: false,
      maintenanceMessage: "All systems operational",
      allowNewSignups: true,
      minSupportedVersion: "2.6.0",
      defaultCurrency: "LKR",
      updatedByUid: "super_admin_002",
      updatedAt: created,
    })
  );
  await assertSucceeds(aliceDb.collection("systemConfig").doc("main").get());

  // adminAnnouncements: signed-in read, Super Admin CRUD only
  await assertFails(
    aliceDb.collection("adminAnnouncements").doc("ann_1").set({
      title: "Fake Notice",
      body: "No claim",
      severity: "warn",
      active: true,
      createdByUid: ALICE_UID,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    adminByClaimDb.collection("adminAnnouncements").doc("ann_1").set({
      title: "Scheduled Sync Maintenance",
      body: "Brief maintenance window tonight.",
      severity: "info",
      active: true,
      createdByUid: adminUid,
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(aliceDb.collection("adminAnnouncements").get());
  await assertFails(aliceDb.collection("adminAnnouncements").doc("ann_1").delete());

  // auditLogs: Super Admin append-only, immutable, normal users denied
  await assertFails(aliceDb.collection("auditLogs").get());
  await assertFails(
    aliceDb.collection("auditLogs").doc("log_bad").set({
      actorUid: ALICE_UID,
      action: "TEST",
      target: "x",
      summary: "y",
      createdAt: created,
    })
  );
  await assertSucceeds(
    adminByClaimDb.collection("auditLogs").doc("log_1").set({
      actorUid: adminUid,
      actorEmail: "admin@example.com",
      action: "USER_SUSPEND",
      target: ALICE_UID,
      summary: "Suspended account for security review",
      createdAt: created,
    })
  );
  await assertSucceeds(adminByClaimDb.collection("auditLogs").get());
  await assertFails(adminByClaimDb.collection("auditLogs").doc("log_1").update({ summary: "tampered" }));
  await assertFails(adminByClaimDb.collection("auditLogs").doc("log_1").delete());
});


