const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_101";
const BOB_UID = "bob_uid_202";
const EVE_UID = "eve_uid_303";
const CONV_AB_ID = `${ALICE_UID}_${BOB_UID}`; // sorted lexicographically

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

async function registerUser(db, uid, fullName, username, email) {
  const created = new Date(Date.now() - 10000);
  const batch = db.batch();
  batch.set(db.collection("users").doc(uid), {
    uid,
    fullName,
    username,
    email,
    accountStatus: "active",
    createdAt: created,
    lastSeen: created,
  });
  batch.set(db.collection("usernames").doc(username), {
    uid,
    createdAt: created,
  });
  batch.set(db.collection("userDirectory").doc(uid), {
    uid,
    username,
    fullName,
    fullNameLower: fullName.toLowerCase(),
    isOnline: true,
    lastSeen: created,
    updatedAt: created,
  });
  return batch.commit();
}

test("Unauthenticated user: denied read and write on all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const past = new Date(Date.now() - 1000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("userDirectory").limit(10).get());
  await assertFails(unauthDb.collection("usernames").doc("alice_dev").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      fullName: "Alice",
      username: "alice_dev",
      email: "alice@example.com",
      accountStatus: "active",
      createdAt: past,
      lastSeen: past,
    })
  );
  await assertFails(
    unauthDb.collection("conversations").where("participants", "array-contains", ALICE_UID).get()
  );
  await assertFails(
    unauthDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc("msg_unauth").set({
      messageId: "msg_unauth",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Hello",
      status: "sent",
      createdAt: past,
    })
  );
});

test("Registration, PII isolation, presence update, and bounded userDirectory search", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));

  // Presence update allowed for owner, denied for other users
  const now = new Date(Date.now() - 200);
  await assertSucceeds(
    aliceDb.collection("userDirectory").doc(ALICE_UID).update({
      isOnline: false,
      lastSeen: now,
      updatedAt: now,
    })
  );
  await assertFails(
    bobDb.collection("userDirectory").doc(ALICE_UID).update({
      isOnline: true,
      lastSeen: now,
      updatedAt: now,
    })
  );

  // Cross-user PII read denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());

  // Bounded prefix/exact searches on userDirectory succeed; unfiltered/unbounded fails
  await assertSucceeds(
    bobDb
      .collection("userDirectory")
      .where("username", "==", "alice_mercer")
      .limit(5)
      .get()
  );
  await assertSucceeds(
    bobDb
      .collection("userDirectory")
      .where("fullNameLower", ">=", "alice")
      .where("fullNameLower", "<=", "alice\uf8ff")
      .limit(20)
      .get()
  );
  await assertFails(bobDb.collection("userDirectory").get());
  await assertFails(bobDb.collection("userDirectory").limit(20).get());
});

test("Conversations: deterministic ID, strictly 2 distinct participants, duplicate/group prevention", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));

  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: now,
      updatedAt: now,
    })
  );

  // Reject non-deterministic ID & group chat
  await assertFails(
    aliceDb.collection("conversations").doc("random_dup_id").set({
      conversationId: "random_dup_id",
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: now,
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("conversations").doc("group_chat").set({
      conversationId: "group_chat",
      participants: [ALICE_UID, BOB_UID, EVE_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0, [EVE_UID]: 0 },
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("conversations").where("participants", "array-contains", ALICE_UID).get()
  );
  await assertFails(eveDb.collection("conversations").doc(CONV_AB_ID).get());
});

test("Phase 5 Messaging: send, receive, reply, pagination, status lifecycle, and security bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));

  const created = new Date(Date.now() - 20000);
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: created,
      updatedAt: created,
    })
  );

  // Lexicographically newest-first IDs (00_<invertedMs>_suffix)
  const msg1Id = "00_8230000000020_aaaa1111";
  const msg2Id = "00_8230000000010_bbbb2222";
  const convRefAlice = aliceDb.collection("conversations").doc(CONV_AB_ID);
  const convRefBob = bobDb.collection("conversations").doc(CONV_AB_ID);

  // 1. Alice sends message to Bob (transactional update + message create)
  await assertSucceeds(
    aliceDb.runTransaction(async (tx) => {
      const convSnap = await tx.get(convRefAlice);
      assert.equal(convSnap.exists, true);
      const t1 = new Date(Date.now() - 10000);
      tx.set(convRefAlice.collection("messages").doc(msg1Id), {
        messageId: msg1Id,
        conversationId: CONV_AB_ID,
        senderId: ALICE_UID,
        receiverId: BOB_UID,
        participants: [ALICE_UID, BOB_UID],
        messageType: "text",
        text: "Hey Bob, are we set?",
        status: "sent",
        createdAt: t1,
      });
      tx.update(convRefAlice, {
        lastMessage: "Hey Bob, are we set?",
        lastMessageType: "text",
        lastMessageSenderId: ALICE_UID,
        lastMessageAt: t1,
        updatedAt: t1,
        unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 1 },
      });
    })
  );

  // Sender cannot forge initial status = 'delivered' or 'seen', or spoof sender/receiver
  await assertFails(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc("00_fake_status").set({
      messageId: "00_fake_status",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Fake delivered",
      status: "delivered",
      createdAt: new Date(Date.now() - 9000),
    })
  );
  await assertFails(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc("00_wrong_rx").set({
      messageId: "00_wrong_rx",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: EVE_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Bad receiver",
      status: "sent",
      createdAt: new Date(Date.now() - 9000),
    })
  );
  await assertFails(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(msg1Id).update({
      status: "seen",
    })
  );

  // 2. Bob receives msg1, acknowledges delivered -> seen, and clears unread count
  const bobMessagesSnap = await assertSucceeds(
    convRefBob.collection("messages").where("participants", "array-contains", BOB_UID).limit(10).get()
  );
  assert.equal(bobMessagesSnap.size, 1);
  assert.equal(bobMessagesSnap.docs[0].data().status, "sent");

  const deliveredAt = new Date(Date.now() - 7000);
  await assertSucceeds(
    convRefBob.collection("messages").doc(msg1Id).update({
      status: "delivered",
      deliveredAt,
    })
  );

  // Bob CANNOT tamper with message text when updating status
  await assertFails(
    convRefBob.collection("messages").doc(msg1Id).update({
      status: "seen",
      text: "Tampered text",
    })
  );

  const seenAt = new Date(Date.now() - 5000);
  await assertSucceeds(
    convRefBob.collection("messages").doc(msg1Id).update({
      status: "seen",
      seenAt,
    })
  );
  await assertSucceeds(
    convRefBob.update({
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      updatedAt: seenAt,
    })
  );

  // Terminal state 'seen' cannot regress to 'delivered' or 'sent'
  await assertFails(
    convRefBob.collection("messages").doc(msg1Id).update({
      status: "delivered",
    })
  );

  // 3. Bob replies msg2 to Alice
  await assertSucceeds(
    bobDb.runTransaction(async (tx) => {
      const convSnap = await tx.get(convRefBob);
      assert.equal(convSnap.exists, true);
      const t2 = new Date(Date.now() - 3000);
      tx.set(convRefBob.collection("messages").doc(msg2Id), {
        messageId: msg2Id,
        conversationId: CONV_AB_ID,
        senderId: BOB_UID,
        receiverId: ALICE_UID,
        participants: [ALICE_UID, BOB_UID],
        messageType: "text",
        text: "Yes! Ready on my end.",
        status: "sent",
        createdAt: t2,
      });
      tx.update(convRefBob, {
        lastMessage: "Yes! Ready on my end.",
        lastMessageType: "text",
        lastMessageSenderId: BOB_UID,
        lastMessageAt: t2,
        updatedAt: t2,
        unreadCounts: { [ALICE_UID]: 1, [BOB_UID]: 0 },
      });
    })
  );

  // 4. Alice paginates newest-first with limit(1) and startAfter(lastDoc) without composite indexes
  const page1 = await assertSucceeds(
    convRefAlice.collection("messages").where("participants", "array-contains", ALICE_UID).limit(1).get()
  );
  assert.equal(page1.size, 1);
  assert.equal(page1.docs[0].id, msg2Id);

  const page2 = await assertSucceeds(
    convRefAlice
      .collection("messages")
      .where("participants", "array-contains", ALICE_UID)
      .startAfter(page1.docs[0])
      .limit(1)
      .get()
  );
  assert.equal(page2.size, 1);
  assert.equal(page2.docs[0].id, msg1Id);

  // 5. Outsider Eve is completely denied access to Alice-Bob messages
  await assertFails(
    eveDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(msg1Id).get()
  );
  await assertFails(
    eveDb.collection("conversations").doc(CONV_AB_ID).collection("messages").get()
  );
  await assertFails(
    eveDb
      .collection("conversations")
      .doc(CONV_AB_ID)
      .collection("messages")
      .where("participants", "array-contains", ALICE_UID)
      .get()
  );
  const eveOwnQuery = await assertSucceeds(
    eveDb
      .collection("conversations")
      .doc(CONV_AB_ID)
      .collection("messages")
      .where("participants", "array-contains", EVE_UID)
      .get()
  );
  assert.equal(eveOwnQuery.size, 0);
  await assertFails(
    eveDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc("00_spoof").set({
      messageId: "00_spoof",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Spoof",
      status: "sent",
      createdAt: new Date(Date.now() - 1000),
    })
  );
});

test("Phase 6 Media Messaging: image & video schema, 10MB/50MB limits, MIME guards, and status updates", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));

  const created = new Date(Date.now() - 20000);
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: created,
      updatedAt: created,
    })
  );

  const convRefAlice = aliceDb.collection("conversations").doc(CONV_AB_ID);
  const convRefBob = bobDb.collection("conversations").doc(CONV_AB_ID);
  const imgMsgId = "00_8230000000030_img1";
  const vidMsgId = "00_8230000000020_vid1";
  const now = new Date(Date.now() - 5000);

  // Valid image message (<= 10 MB, image/webp)
  await assertSucceeds(
    convRefAlice.collection("messages").doc(imgMsgId).set({
      messageId: imgMsgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "image",
      mediaURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/photo.webp",
      thumbnailURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/thumb.jpg",
      fileName: "photo.webp",
      fileSize: 2048000,
      mimeType: "image/webp",
      status: "sent",
      createdAt: now,
    })
  );

  // Valid video message (<= 50 MB, video/mp4)
  await assertSucceeds(
    convRefAlice.collection("messages").doc(vidMsgId).set({
      messageId: vidMsgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "video",
      mediaURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/clip.mp4",
      thumbnailURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/vthumb.jpg",
      duration: 14500,
      fileName: "clip.mp4",
      fileSize: 15000000,
      mimeType: "video/mp4",
      status: "sent",
      createdAt: now,
    })
  );

  // Reject oversized image (> 10 MB)
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_img_size").set({
      messageId: "00_bad_img_size",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "image",
      mediaURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/huge.jpg",
      fileName: "huge.jpg",
      fileSize: 10485761,
      mimeType: "image/jpeg",
      status: "sent",
      createdAt: now,
    })
  );

  // Reject unsupported image MIME type (image/gif)
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_img_mime").set({
      messageId: "00_bad_img_mime",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "image",
      mediaURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/anim.gif",
      fileName: "anim.gif",
      fileSize: 102400,
      mimeType: "image/gif",
      status: "sent",
      createdAt: now,
    })
  );

  // Reject oversized video (> 50 MB) and unsupported video MIME (video/avi)
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_vid_size").set({
      messageId: "00_bad_vid_size",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "video",
      mediaURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/huge.mp4",
      duration: 60000,
      fileName: "huge.mp4",
      fileSize: 52428801,
      mimeType: "video/mp4",
      status: "sent",
      createdAt: now,
    })
  );
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_vid_mime").set({
      messageId: "00_bad_vid_mime",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "video",
      mediaURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/bad.avi",
      duration: 5000,
      fileName: "bad.avi",
      fileSize: 500000,
      mimeType: "video/avi",
      status: "sent",
      createdAt: now,
    })
  );

  // Bob can mark media message delivered & seen without modifying mediaURL
  await assertSucceeds(
    convRefBob.collection("messages").doc(imgMsgId).update({
      status: "seen",
      deliveredAt: new Date(Date.now() - 2000),
      seenAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    convRefBob.collection("messages").doc(vidMsgId).update({
      status: "seen",
      mediaURL: "https://evil.example.com/hijack.mp4",
    })
  );

  // Outsider Eve cannot read media messages
  await assertFails(eveDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(imgMsgId).get());
});

test("Phase 7 Voice Messaging: audioURL, 5-min duration cap, 20MB limit, MIME guards, and isolation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));

  const created = new Date(Date.now() - 20000);
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: created,
      updatedAt: created,
    })
  );

  const convRefAlice = aliceDb.collection("conversations").doc(CONV_AB_ID);
  const convRefBob = bobDb.collection("conversations").doc(CONV_AB_ID);
  const voiceMsgId = "00_8230000000040_voice1";
  const now = new Date(Date.now() - 4000);

  // 1. Valid voice message (audio/mp4, <= 300000 ms, <= 20 MB)
  await assertSucceeds(
    convRefAlice.collection("messages").doc(voiceMsgId).set({
      messageId: voiceMsgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "voice",
      audioURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/voice_1.m4a",
      duration: 18500,
      fileName: "voice_1.m4a",
      fileSize: 280000,
      mimeType: "audio/mp4",
      status: "sent",
      createdAt: now,
    })
  );

  // 2. Bob replies with audio/webm voice message
  await assertSucceeds(
    convRefBob.collection("messages").doc("00_8230000000030_voice2").set({
      messageId: "00_8230000000030_voice2",
      conversationId: CONV_AB_ID,
      senderId: BOB_UID,
      receiverId: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "voice",
      audioURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/voice_2.webm",
      duration: 300000,
      fileName: "voice_2.webm",
      fileSize: 1200000,
      mimeType: "audio/webm",
      status: "sent",
      createdAt: now,
    })
  );

  // 3. Reject missing audioURL, duration > 5 minutes, zero duration, oversized file, or unsupported MIME
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_voice_url").set({
      messageId: "00_bad_voice_url",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "voice",
      duration: 4000,
      fileName: "voice.m4a",
      fileSize: 64000,
      mimeType: "audio/mp4",
      status: "sent",
      createdAt: now,
    })
  );
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_voice_dur").set({
      messageId: "00_bad_voice_dur",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "voice",
      audioURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/long.m4a",
      duration: 300001,
      fileName: "long.m4a",
      fileSize: 4000000,
      mimeType: "audio/mp4",
      status: "sent",
      createdAt: now,
    })
  );
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_voice_size").set({
      messageId: "00_bad_voice_size",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "voice",
      audioURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/huge.m4a",
      duration: 60000,
      fileName: "huge.m4a",
      fileSize: 20971521,
      mimeType: "audio/mp4",
      status: "sent",
      createdAt: now,
    })
  );
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_voice_mime").set({
      messageId: "00_bad_voice_mime",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "voice",
      audioURL: "https://firebasestorage.googleapis.com/v0/b/demo/o/clip.wav",
      duration: 5000,
      fileName: "clip.wav",
      fileSize: 120000,
      mimeType: "audio/wav",
      status: "sent",
      createdAt: now,
    })
  );

  // 4. Bob marks voice message seen; cannot alter audioURL; outsider Eve cannot access
  await assertSucceeds(
    convRefBob.collection("messages").doc(voiceMsgId).update({
      status: "seen",
      deliveredAt: new Date(Date.now() - 2000),
      seenAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    convRefBob.collection("messages").doc(voiceMsgId).update({
      status: "seen",
      audioURL: "https://evil.example.com/spoof.m4a",
    })
  );
  await assertFails(eveDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(voiceMsgId).get());
});

test("Phase 8 Message Management: replies, Delete for Me, and 15-min sender-only Delete for Everyone", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));
  await assertSucceeds(registerUser(eveDb, EVE_UID, "Eve Rogue", "eve_rogue", "eve@example.com"));

  const created = new Date(Date.now() - 30 * 60 * 1000); // 30 minutes ago
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: created,
      updatedAt: created,
    })
  );

  // Separate conversation Alice <-> Eve to test cross-conversation reply rejection
  const CONV_AE_ID = `${ALICE_UID}_${EVE_UID}`;
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AE_ID).set({
      conversationId: CONV_AE_ID,
      participants: [ALICE_UID, EVE_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [EVE_UID]: 0 },
      createdAt: created,
      updatedAt: created,
    })
  );
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AE_ID).collection("messages").doc("00_ae_msg").set({
      messageId: "00_ae_msg",
      conversationId: CONV_AE_ID,
      senderId: ALICE_UID,
      receiverId: EVE_UID,
      participants: [ALICE_UID, EVE_UID],
      messageType: "text",
      text: "Secret AE message",
      status: "sent",
      createdAt: new Date(Date.now() - 2000),
    })
  );

  const convRefAlice = aliceDb.collection("conversations").doc(CONV_AB_ID);
  const convRefBob = bobDb.collection("conversations").doc(CONV_AB_ID);

  const recentMsgId = "00_8230000000010_recent";
  const oldMsgId = "00_8230000000090_old";
  const recentAt = new Date(Date.now() - 2 * 60 * 1000); // 2 mins ago (within 15 min window)
  const expiredAt = new Date(Date.now() - 16 * 60 * 1000); // 16 mins ago (outside 15 min window)

  await assertSucceeds(
    convRefAlice.collection("messages").doc(recentMsgId).set({
      messageId: recentMsgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Hello Bob!",
      status: "sent",
      createdAt: recentAt,
    })
  );

  await assertSucceeds(
    convRefAlice.collection("messages").doc(oldMsgId).set({
      messageId: oldMsgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Older message past 15 mins",
      status: "sent",
      createdAt: expiredAt,
    })
  );

  // 1. Valid reply referencing recentMsgId in the same conversation
  const replyMsgId = "00_8230000000005_reply";
  await assertSucceeds(
    convRefBob.collection("messages").doc(replyMsgId).set({
      messageId: replyMsgId,
      conversationId: CONV_AB_ID,
      senderId: BOB_UID,
      receiverId: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Replying right back!",
      replyToMessageId: recentMsgId,
      replyToSenderId: ALICE_UID,
      replyToMessageType: "text",
      replyToPreview: "Hello Bob!",
      status: "sent",
      createdAt: new Date(Date.now() - 1000),
    })
  );

  // 2. Reject reply referencing message from another conversation
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_cross_reply").set({
      messageId: "00_bad_cross_reply",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Cross-chat probe",
      replyToMessageId: "00_ae_msg",
      replyToSenderId: ALICE_UID,
      replyToMessageType: "text",
      replyToPreview: "Secret AE message",
      status: "sent",
      createdAt: new Date(Date.now() - 1000),
    })
  );

  // 3. Reject incomplete reply metadata
  await assertFails(
    convRefBob.collection("messages").doc("00_bad_partial_reply").set({
      messageId: "00_bad_partial_reply",
      conversationId: CONV_AB_ID,
      senderId: BOB_UID,
      receiverId: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Missing preview",
      replyToMessageId: recentMsgId,
      status: "sent",
      createdAt: new Date(Date.now() - 1000),
    })
  );

  // 4. Delete for Me: Bob can add ONLY his own UID; cannot add Alice; cannot remove himself
  await assertSucceeds(
    convRefBob.collection("messages").doc(oldMsgId).update({
      deletedFor: [BOB_UID],
    })
  );
  await assertFails(
    convRefBob.collection("messages").doc(recentMsgId).update({
      deletedFor: [ALICE_UID],
    })
  );
  await assertFails(
    convRefBob.collection("messages").doc(oldMsgId).update({
      deletedFor: [],
    })
  );
  // Alice can also add herself to deletedFor without removing Bob
  await assertSucceeds(
    convRefAlice.collection("messages").doc(oldMsgId).update({
      deletedFor: [BOB_UID, ALICE_UID],
    })
  );

  // 5. Delete for Everyone: Bob (recipient) cannot delete Alice's message for everyone
  await assertFails(
    convRefBob.collection("messages").doc(recentMsgId).update({
      deletedForEveryone: true,
      deletedAt: new Date(Date.now() - 500),
      text: null,
    })
  );

  // 6. Delete for Everyone: Alice cannot delete oldMsgId (> 15 mins old) for everyone
  const firebaseCompat = require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/app").default;
  require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/firestore");
  const deleteFieldValue = firebaseCompat.firestore.FieldValue.delete();
  await assertFails(
    convRefAlice.collection("messages").doc(oldMsgId).update({
      deletedForEveryone: true,
      deletedAt: new Date(Date.now() - 500),
      text: deleteFieldValue,
    })
  );

  // 7. Delete for Everyone: Alice succeeds on recentMsgId (within 15 min window) and scrubs content
  await assertSucceeds(
    convRefAlice.collection("messages").doc(recentMsgId).update({
      deletedForEveryone: true,
      deletedAt: new Date(Date.now() - 500),
      text: deleteFieldValue,
    })
  );

  // 8. Cannot resurrect or update status on a deleted tombstone
  await assertFails(
    convRefBob.collection("messages").doc(recentMsgId).update({
      status: "seen",
      seenAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(
    eveDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(recentMsgId).update({
      deletedFor: [EVE_UID],
    })
  );

  // 9. Reply to image, video, and voice messages + Delete for Everyone media scrubbing
  const recentImageId = "00_8230000000004_img";
  const recentVideoId = "00_8230000000003_vid";
  const recentVoiceId = "00_8230000000002_voc";

  await assertSucceeds(
    convRefAlice.collection("messages").doc(recentImageId).set({
      messageId: recentImageId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "image",
      mediaURL: "https://firebasestorage.googleapis.com/v0/b/app/o/photo.jpg?alt=media",
      fileName: "photo.jpg",
      fileSize: 204800,
      mimeType: "image/jpeg",
      status: "sent",
      createdAt: recentAt,
    })
  );
  await assertSucceeds(
    convRefAlice.collection("messages").doc(recentVideoId).set({
      messageId: recentVideoId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "video",
      mediaURL: "https://firebasestorage.googleapis.com/v0/b/app/o/clip.mp4?alt=media",
      thumbnailURL: "https://firebasestorage.googleapis.com/v0/b/app/o/clip_thumb.jpg?alt=media",
      fileName: "clip.mp4",
      fileSize: 1024000,
      mimeType: "video/mp4",
      duration: 6000,
      status: "sent",
      createdAt: recentAt,
    })
  );
  await assertSucceeds(
    convRefAlice.collection("messages").doc(recentVoiceId).set({
      messageId: recentVoiceId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "voice",
      audioURL: "https://firebasestorage.googleapis.com/v0/b/app/o/note.m4a?alt=media",
      fileName: "note.m4a",
      fileSize: 48000,
      mimeType: "audio/mp4",
      duration: 4500,
      status: "sent",
      createdAt: recentAt,
    })
  );

  await assertSucceeds(
    convRefBob.collection("messages").doc("00_reply_to_image").set({
      messageId: "00_reply_to_image",
      conversationId: CONV_AB_ID,
      senderId: BOB_UID,
      receiverId: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Great photo!",
      replyToMessageId: recentImageId,
      replyToSenderId: ALICE_UID,
      replyToMessageType: "image",
      replyToPreview: "Photo",
      status: "sent",
      createdAt: new Date(Date.now() - 800),
    })
  );
  await assertSucceeds(
    convRefBob.collection("messages").doc("00_reply_to_video").set({
      messageId: "00_reply_to_video",
      conversationId: CONV_AB_ID,
      senderId: BOB_UID,
      receiverId: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Watched the clip",
      replyToMessageId: recentVideoId,
      replyToSenderId: ALICE_UID,
      replyToMessageType: "video",
      replyToPreview: "Video",
      status: "sent",
      createdAt: new Date(Date.now() - 700),
    })
  );
  await assertSucceeds(
    convRefBob.collection("messages").doc("00_reply_to_voice").set({
      messageId: "00_reply_to_voice",
      conversationId: CONV_AB_ID,
      senderId: BOB_UID,
      receiverId: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Heard your voice note",
      replyToMessageId: recentVoiceId,
      replyToSenderId: ALICE_UID,
      replyToMessageType: "voice",
      replyToPreview: "Voice message",
      status: "sent",
      createdAt: new Date(Date.now() - 600),
    })
  );

  // Deleting recent voice message for everyone scrubs audioURL & metadata cleanly
  await assertSucceeds(
    convRefAlice.collection("messages").doc(recentVoiceId).update({
      deletedForEveryone: true,
      deletedAt: new Date(Date.now() - 400),
      text: deleteFieldValue,
      mediaURL: deleteFieldValue,
      audioURL: deleteFieldValue,
      thumbnailURL: deleteFieldValue,
      fileName: deleteFieldValue,
      fileSize: deleteFieldValue,
      mimeType: deleteFieldValue,
      duration: deleteFieldValue,
      replyToMessageId: deleteFieldValue,
      replyToSenderId: deleteFieldValue,
      replyToMessageType: deleteFieldValue,
      replyToPreview: deleteFieldValue,
    })
  );
});

test("Phase 9 Privacy & Security Hardening: visibility invariants, anti-spoofing, and URL hardening", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));

  const firebaseCompat = require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/app").default;
  require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/firestore");
  const deleteFieldValue = firebaseCompat.firestore.FieldValue.delete();
  const now = new Date(Date.now() - 2000);

  // 1. Privacy invariants on userDirectory: hiding status/lastSeen/photo enforces scrubbed directory fields
  await assertFails(
    aliceDb.collection("userDirectory").doc(ALICE_UID).update({
      onlineStatusVisibility: "nobody",
      isOnline: true,
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("userDirectory").doc(ALICE_UID).update({
      lastSeenVisibility: "nobody",
      lastSeen: now,
      updatedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("userDirectory").doc(ALICE_UID).update({
      profilePhotoVisibility: "nobody",
      profilePhotoURL: "preset:cobalt",
      updatedAt: now,
    })
  );

  // Valid scrubbed privacy update succeeds
  await assertSucceeds(
    aliceDb.collection("userDirectory").doc(ALICE_UID).update({
      onlineStatusVisibility: "nobody",
      lastSeenVisibility: "nobody",
      profilePhotoVisibility: "nobody",
      isOnline: false,
      lastSeen: deleteFieldValue,
      profilePhotoURL: deleteFieldValue,
      updatedAt: now,
    })
  );

  // 2. Untrusted photoURL rejected
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).update({
      profilePhotoURL: "javascript:alert(1)",
    })
  );
  await assertFails(
    bobDb.collection("users").doc(BOB_UID).update({
      profilePhotoURL: "http://insecure.example.com/avatar.png",
    })
  );

  // 3. Username enumeration via list query denied
  await assertFails(eveDb.collection("usernames").limit(5).get());

  // 4. Create conversation and verify anti-spoofing & Storage URL enforcement
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: now,
      updatedAt: now,
    })
  );

  const convRefAlice = aliceDb.collection("conversations").doc(CONV_AB_ID);
  const convRefBob = bobDb.collection("conversations").doc(CONV_AB_ID);

  // Reject conversation update spoofing lastMessageSenderId as peer
  await assertFails(
    convRefAlice.update({
      lastMessage: "Spoofed sender preview",
      lastMessageType: "text",
      lastMessageSenderId: BOB_UID,
      lastMessageAt: now,
      updatedAt: now,
    })
  );

  // Reject creating message with pre-forged deliveredAt/seenAt timestamps
  await assertFails(
    convRefAlice.collection("messages").doc("00_forged_receipt").set({
      messageId: "00_forged_receipt",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Forged",
      status: "sent",
      deliveredAt: now,
      createdAt: now,
    })
  );

  // Reject non-Firebase Storage mediaURL
  await assertFails(
    convRefAlice.collection("messages").doc("00_bad_media_host").set({
      messageId: "00_bad_media_host",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "image",
      mediaURL: "https://evil.example.com/payload.png",
      fileName: "payload.png",
      fileSize: 2048,
      mimeType: "image/png",
      status: "sent",
      createdAt: now,
    })
  );

  // Valid message followed by seen transition requiring seenAt timestamp
  const validMsgId = "00_8230000000010_p9ok";
  await assertSucceeds(
    convRefAlice.collection("messages").doc(validMsgId).set({
      messageId: validMsgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Hardened check",
      status: "sent",
      createdAt: now,
    })
  );

  await assertFails(
    convRefBob.collection("messages").doc(validMsgId).update({
      status: "seen",
    })
  );
  await assertSucceeds(
    convRefBob.collection("messages").doc(validMsgId).update({
      status: "seen",
      seenAt: new Date(Date.now() - 500),
    })
  );
});

test("Phase 13 Advanced Privacy: notification modes, backend-enforced lockedChats, and device sessions", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));
  await assertSucceeds(registerUser(eveDb, EVE_UID, "Eve Rogue", "eve_rogue", "eve@example.com"));

  const firebaseCompat = require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/app").default;
  require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/firestore");
  const deleteFieldValue = firebaseCompat.firestore.FieldValue.delete();
  const now = new Date(Date.now() - 2000);

  // 1. Notification preview mode enum validation
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      notificationPreviewMode: "sender_only",
      lastSeen: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      notificationPreviewMode: "hide_content",
      lastSeen: now,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      notificationPreviewMode: "disabled",
      lastSeen: now,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      notificationPreviewMode: "invalid_mode",
      lastSeen: now,
    })
  );

  // 2. Setup Alice-Bob conversation + message + Bob-Eve conversation
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: now,
      updatedAt: now,
    })
  );
  const CONV_BE_ID = `${BOB_UID}_${EVE_UID}`;
  await assertSucceeds(
    bobDb.collection("conversations").doc(CONV_BE_ID).set({
      conversationId: CONV_BE_ID,
      participants: [BOB_UID, EVE_UID],
      createdBy: BOB_UID,
      unreadCounts: { [BOB_UID]: 0, [EVE_UID]: 0 },
      createdAt: now,
      updatedAt: now,
    })
  );

  const msgId = "00_8230000000010_lockcheck";
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(msgId).set({
      messageId: msgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      text: "Top secret message",
      status: "sent",
      createdAt: now,
    })
  );

  // 3. Locked chats rules: cannot lock non-participant chat or pre-populate unlockedUntil; cross-user access denied
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("lockedChats").doc(CONV_BE_ID).set({
      conversationId: CONV_BE_ID,
      lockedAt: now,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("lockedChats").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      lockedAt: now,
      unlockedUntil: new Date(Date.now() + 60000),
    })
  );

  // Alice locks CONV_AB_ID
  const aliceLockRef = aliceDb.collection("users").doc(ALICE_UID).collection("lockedChats").doc(CONV_AB_ID);
  await assertSucceeds(
    aliceLockRef.set({
      conversationId: CONV_AB_ID,
      lockedAt: now,
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("lockedChats").doc(CONV_AB_ID).get()
  );

  // Backend enforces denial for Alice (get & list) while locked, while Bob (who did not lock it) can still read
  await assertFails(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(msgId).get()
  );
  await assertFails(
    aliceDb
      .collection("conversations")
      .doc(CONV_AB_ID)
      .collection("messages")
      .where("participants", "array-contains", ALICE_UID)
      .limit(10)
      .get()
  );
  await assertSucceeds(
    bobDb
      .collection("conversations")
      .doc(CONV_AB_ID)
      .collection("messages")
      .where("participants", "array-contains", BOB_UID)
      .limit(10)
      .get()
  );

  // Lease > 15 minutes rejected; bounded 10-minute lease allowed & restores Alice's reads
  await assertFails(
    aliceLockRef.update({
      unlockedUntil: new Date(Date.now() + 20 * 60 * 1000),
    })
  );
  await assertSucceeds(
    aliceLockRef.update({
      unlockedUntil: new Date(Date.now() + 10 * 60 * 1000),
    })
  );
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(msgId).get()
  );
  await assertSucceeds(
    aliceDb
      .collection("conversations")
      .doc(CONV_AB_ID)
      .collection("messages")
      .where("participants", "array-contains", ALICE_UID)
      .limit(10)
      .get()
  );

  // Relocking clears unlockedUntil and blocks reads again; permanent unlock restores reads
  await assertSucceeds(aliceLockRef.update({ unlockedUntil: deleteFieldValue }));
  await assertFails(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(msgId).get()
  );
  await assertSucceeds(aliceLockRef.delete());
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(msgId).get()
  );

  // 4. Active device sessions: owner-only CRUD, revoked: false at create, remote revocation toggle
  const aliceSessRef = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_pixel_9");
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_forged").set({
      sessionId: "sess_forged",
      deviceLabel: "Pixel 9",
      platform: "Android 15",
      revoked: true,
      createdAt: now,
      lastActiveAt: now,
    })
  );
  await assertSucceeds(
    aliceSessRef.set({
      sessionId: "sess_pixel_9",
      deviceLabel: "Google Pixel 9",
      platform: "Android 15",
      revoked: false,
      createdAt: now,
      lastActiveAt: now,
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_pixel_9").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_pixel_9").update({
      revoked: true,
      deviceLabel: "Hacked",
      lastActiveAt: now,
    })
  );
  await assertSucceeds(
    aliceSessRef.update({
      revoked: true,
      deviceLabel: "Google Pixel 9",
      lastActiveAt: new Date(Date.now() - 500),
    })
  );

  // 5. Owner can clean up profile, directory, username, and session records during account deletion
  await assertSucceeds(aliceSessRef.delete());
  await assertSucceeds(aliceDb.collection("userDirectory").doc(ALICE_UID).delete());
  await assertSucceeds(aliceDb.collection("usernames").doc("alice_mercer").delete());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).delete());
});

test("Phase 14 E2EE Security Rules: publicKeys bundle isolation and zero-plaintext encrypted messages", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));

  const now = new Date(Date.now() - 5000);
  const aliceKeyDoc = {
    uid: ALICE_UID,
    deviceId: "dev_alice_pixel_01",
    keyVersion: 1,
    identityKey: "identity_public_key_base64_valid_len_32_bytes_plus",
    signingPublicKey: "signing_public_key_base64_valid_len_32_bytes_plus",
    signedPreKeyId: 1,
    signedPreKeyPublic: "signed_prekey_public_base64_valid_len_32_bytes",
    signedPreKeySignature: "ed25519_sig_base64_valid_len_64_bytes_padding_here",
    oneTimePreKeys: { "1": "opk_1_public_key_base64_pad_valid" },
    updatedAt: now,
  };

  // Unauthenticated cannot read or write publicKeys
  await assertFails(unauthDb.collection("publicKeys").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("publicKeys").doc(ALICE_UID).set(aliceKeyDoc));

  // Cross-user cannot overwrite Alice's publicKeys; privateKey fields strictly forbidden
  await assertFails(bobDb.collection("publicKeys").doc(ALICE_UID).set(aliceKeyDoc));
  await assertFails(
    aliceDb.collection("publicKeys").doc(ALICE_UID).set({
      ...aliceKeyDoc,
      privateKey: "LEAKED_PRIVATE_KEY",
    })
  );

  // Alice publishes valid public key bundle; signed-in Bob can get it; collection list scraping denied
  await assertSucceeds(aliceDb.collection("publicKeys").doc(ALICE_UID).set(aliceKeyDoc));
  await assertSucceeds(bobDb.collection("publicKeys").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("publicKeys").get());

  // Setup Alice-Bob conversation
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: now,
      updatedAt: now,
    })
  );

  const validHeader = {
    protocolVersion: 1,
    senderIdentityKey: "alice_identity_key_base64_valid_length",
    senderSigningKey: "alice_signing_key_base64_valid_length",
    ratchetKey: "alice_ratchet_ephemeral_key_base64_valid",
    counter: 0,
    prevChainLength: 0,
    x3dhEphemeralKey: "alice_x3dh_ephemeral_key_base64_valid",
    signedPreKeyId: 1,
    oneTimePreKeyId: "1",
    senderDeviceId: "dev_alice_pixel_01",
    recipientKeyVersion: 1,
  };

  // Reject E2EE v1 message that leaks plaintext `text`, `replyToPreview`, or `fileName`
  const e2eeMsgId = "00_8230000000010_e2ee_01";
  await assertFails(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(e2eeMsgId).set({
      messageId: e2eeMsgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      encryptionVersion: 1,
      text: "PLAINTEXT_LEAK_MUST_FAIL",
      ciphertext: "b64_encrypted_payload_for_bob",
      senderSelfEnvelope: "b64_self_wrapped_payload",
      e2eeHeader: validHeader,
      status: "sent",
      createdAt: now,
    })
  );

  // Accept clean E2EE v1 message without plaintext fields
  const msgRef = aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(e2eeMsgId);
  await assertSucceeds(
    msgRef.set({
      messageId: e2eeMsgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      encryptionVersion: 1,
      ciphertext: "b64_encrypted_payload_for_bob",
      senderSelfEnvelope: "b64_self_wrapped_payload",
      e2eeHeader: validHeader,
      status: "sent",
      createdAt: now,
    })
  );

  // Accept E2EE v1 reply WITHOUT replyToPreview, reject if replyToPreview is included
  const e2eeReplyId = "00_8230000000005_e2ee_reply";
  await assertFails(
    bobDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(e2eeReplyId).set({
      messageId: e2eeReplyId,
      conversationId: CONV_AB_ID,
      senderId: BOB_UID,
      receiverId: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      encryptionVersion: 1,
      ciphertext: "b64_reply_cipher",
      senderSelfEnvelope: "b64_reply_self",
      e2eeHeader: validHeader,
      replyToMessageId: e2eeMsgId,
      replyToSenderId: ALICE_UID,
      replyToMessageType: "text",
      replyToPreview: "LEAKED_REPLY_PREVIEW",
      status: "sent",
      createdAt: new Date(Date.now() - 2000),
    })
  );
  await assertSucceeds(
    bobDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(e2eeReplyId).set({
      messageId: e2eeReplyId,
      conversationId: CONV_AB_ID,
      senderId: BOB_UID,
      receiverId: ALICE_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      encryptionVersion: 1,
      ciphertext: "b64_reply_cipher",
      senderSelfEnvelope: "b64_reply_self",
      e2eeHeader: validHeader,
      replyToMessageId: e2eeMsgId,
      replyToSenderId: ALICE_UID,
      replyToMessageType: "text",
      status: "sent",
      createdAt: new Date(Date.now() - 2000),
    })
  );

  // Non-participant Eve cannot read encrypted messages; Bob can acknowledge delivered -> seen
  await assertFails(eveDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(e2eeMsgId).get());
  await assertSucceeds(
    bobDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(e2eeMsgId).update({
      status: "delivered",
      deliveredAt: new Date(Date.now() - 1500),
    })
  );

  // Delete for everyone scrubs ciphertext, senderSelfEnvelope, and e2eeHeader
  const firebaseCompat = require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/app").default;
  require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/firestore");
  const deleteFieldValue = firebaseCompat.firestore.FieldValue.delete();
  await assertSucceeds(
    msgRef.update({
      deletedForEveryone: true,
      deletedAt: new Date(Date.now() - 1000),
      ciphertext: deleteFieldValue,
      senderSelfEnvelope: deleteFieldValue,
      e2eeHeader: deleteFieldValue,
    })
  );
});

test("Phase 15 Multi-Device Sync: per-device keys, fan-out deviceEnvelopes, rename, irreversible revocation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const eveDb = testEnv.authenticatedContext(EVE_UID).firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice Mercer", "alice_mercer", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob Stone", "bob_stone", "bob@example.com"));

  const now = new Date(Date.now() - 5000);
  const aliceDev1 = "dev_alice_phone_01";
  const aliceDev2 = "dev_alice_tablet_02";
  const bobDev1 = "dev_bob_phone_01";

  const makeDeviceBundle = (uid, deviceId, deviceName, deviceType) => ({
    uid,
    deviceId,
    deviceName,
    deviceType,
    keyVersion: 1,
    identityKey: `${deviceId}_identity_key_base64_32_bytes_plus`,
    signingPublicKey: `${deviceId}_signing_key_base64_32_bytes_plus`,
    signedPreKeyId: 1,
    signedPreKeyPublic: `${deviceId}_spk_pub_base64_32_bytes_plus`,
    signedPreKeySignature: `${deviceId}_spk_sig_base64_64_bytes_padding_here`,
    oneTimePreKeys: { "1": "opk_1_public_key_base64_valid_len" },
    revoked: false,
    updatedAt: now,
  });

  // 1. Alice & Bob register multi-device E2EE key bundles
  await assertSucceeds(
    aliceDb.collection("publicKeys").doc(ALICE_UID).collection("devices").doc(aliceDev1)
      .set(makeDeviceBundle(ALICE_UID, aliceDev1, "Alice Pixel 9", "android_phone"))
  );
  await assertSucceeds(
    aliceDb.collection("publicKeys").doc(ALICE_UID).collection("devices").doc(aliceDev2)
      .set(makeDeviceBundle(ALICE_UID, aliceDev2, "Alice Pixel Tablet", "android_tablet"))
  );
  await assertSucceeds(
    bobDb.collection("publicKeys").doc(BOB_UID).collection("devices").doc(bobDev1)
      .set(makeDeviceBundle(BOB_UID, bobDev1, "Bob Galaxy", "android_phone"))
  );

  // Bob can read Alice's device key list; Eve cannot overwrite Alice's device keys
  const aliceKeysForBob = await assertSucceeds(
    bobDb.collection("publicKeys").doc(ALICE_UID).collection("devices").get()
  );
  assert.equal(aliceKeysForBob.size, 2);
  await assertFails(
    eveDb.collection("publicKeys").doc(ALICE_UID).collection("devices").doc(aliceDev1)
      .set(makeDeviceBundle(ALICE_UID, aliceDev1, "Hijacked", "web_app"))
  );

  // 2. Alice registers two sessions and renames tablet session
  const sess1Ref = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_phone_1");
  const sess2Ref = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("sess_tablet_2");
  await assertSucceeds(
    sess1Ref.set({
      sessionId: "sess_phone_1",
      deviceId: aliceDev1,
      deviceLabel: "Alice Pixel 9",
      deviceType: "android_phone",
      platform: "Android 15",
      keyFingerprint: "1111 2222 3333 4444",
      keyVersion: 1,
      customNamed: false,
      revoked: false,
      createdAt: now,
      lastActiveAt: now,
    })
  );
  await assertSucceeds(
    sess2Ref.set({
      sessionId: "sess_tablet_2",
      deviceId: aliceDev2,
      deviceLabel: "Alice Pixel Tablet",
      deviceType: "android_tablet",
      platform: "Android 15",
      keyFingerprint: "5555 6666 7777 8888",
      keyVersion: 1,
      customNamed: false,
      revoked: false,
      createdAt: now,
      lastActiveAt: now,
    })
  );
  await assertSucceeds(
    sess2Ref.update({
      deviceLabel: "Studio Tablet",
      customNamed: true,
      lastActiveAt: new Date(Date.now() - 3000),
    })
  );

  // 3. Alice sends multi-device fan-out E2EE message with deviceEnvelopes to Bob & sibling tablet
  await assertSucceeds(
    aliceDb.collection("conversations").doc(CONV_AB_ID).set({
      conversationId: CONV_AB_ID,
      participants: [ALICE_UID, BOB_UID],
      createdBy: ALICE_UID,
      unreadCounts: { [ALICE_UID]: 0, [BOB_UID]: 0 },
      createdAt: now,
      updatedAt: now,
    })
  );

  const mdMsgId = "00_8230000000010_md_01";
  const mdHeader = {
    protocolVersion: 1,
    senderIdentityKey: "alice_identity_key_base64_valid_length",
    senderSigningKey: "alice_signing_key_base64_valid_length",
    ratchetKey: "alice_ratchet_ephemeral_key_base64_valid",
    counter: 0,
    prevChainLength: 0,
    x3dhEphemeralKey: "alice_x3dh_ephemeral_key_base64_valid",
    signedPreKeyId: 1,
    oneTimePreKeyId: "1",
    senderDeviceId: aliceDev1,
    recipientKeyVersion: 1,
  };
  const mdMsgRef = aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(mdMsgId);
  await assertSucceeds(
    mdMsgRef.set({
      messageId: mdMsgId,
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      encryptionVersion: 1,
      ciphertext: "b64_primary_bob_cipher",
      senderSelfEnvelope: "b64_alice_self_wrap",
      e2eeHeader: mdHeader,
      deviceEnvelopes: {
        [`${BOB_UID}:${bobDev1}`]: { ciphertext: "b64_bob_dev1_cipher", header: mdHeader },
        [`${ALICE_UID}:${aliceDev2}`]: { ciphertext: "b64_alice_dev2_cipher", header: mdHeader },
      },
      status: "sent",
      createdAt: now,
    })
  );

  // 4. Bob acknowledges delivery and reads; Alice removes tablet & revokes its key irreversibly
  await assertSucceeds(
    bobDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc(mdMsgId).update({
      status: "seen",
      deliveredAt: new Date(Date.now() - 2500),
      seenAt: new Date(Date.now() - 2000),
    })
  );

  const aliceDev2KeyRef = aliceDb.collection("publicKeys").doc(ALICE_UID).collection("devices").doc(aliceDev2);
  await assertSucceeds(sess2Ref.update({ revoked: true, lastActiveAt: new Date(Date.now() - 1500) }));
  await assertSucceeds(aliceDev2KeyRef.update({ revoked: true, oneTimePreKeys: {}, updatedAt: new Date(Date.now() - 1500) }));

  // Irreversible: cannot un-revoke session or device key, and cannot send messages claiming revoked deviceId
  await assertFails(sess2Ref.update({ revoked: false, lastActiveAt: new Date(Date.now() - 1000) }));
  await assertFails(aliceDev2KeyRef.update({ revoked: false, updatedAt: new Date(Date.now() - 1000) }));
  await assertFails(
    aliceDb.collection("conversations").doc(CONV_AB_ID).collection("messages").doc("00_revoked_send").set({
      messageId: "00_revoked_send",
      conversationId: CONV_AB_ID,
      senderId: ALICE_UID,
      receiverId: BOB_UID,
      participants: [ALICE_UID, BOB_UID],
      messageType: "text",
      encryptionVersion: 1,
      ciphertext: "b64_cipher",
      senderSelfEnvelope: "b64_self",
      e2eeHeader: { ...mdHeader, senderDeviceId: aliceDev2 },
      status: "sent",
      createdAt: new Date(Date.now() - 1000),
    })
  );

  // 5. Delete for everyone scrubs deviceEnvelopes as well as ciphertext & header
  const firebaseCompat = require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/app").default;
  require("/usr/local/lib/node_modules/@firebase/rules-unit-testing/node_modules/firebase/compat/firestore");
  const deleteFieldValue = firebaseCompat.firestore.FieldValue.delete();
  await assertSucceeds(
    mdMsgRef.update({
      deletedForEveryone: true,
      deletedAt: new Date(Date.now() - 500),
      ciphertext: deleteFieldValue,
      senderSelfEnvelope: deleteFieldValue,
      e2eeHeader: deleteFieldValue,
      deviceEnvelopes: deleteFieldValue,
    })
  );
});

test("Phase 16 Encrypted Backup & Recovery Security Rules: owner-only config, zero plaintext secrets, immutable chunks, cross-user denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const anonDb = testEnv.unauthenticatedContext().firestore();

  await assertSucceeds(registerUser(aliceDb, ALICE_UID, "Alice", "alice_backup", "alice@example.com"));
  await assertSucceeds(registerUser(bobDb, BOB_UID, "Bob", "bob_backup", "bob@example.com"));

  const now = new Date(Date.now() - 5000);

  const configRefAlice = aliceDb.collection("users").doc(ALICE_UID).collection("backupConfig").doc("state");
  const configRefBob = bobDb.collection("users").doc(ALICE_UID).collection("backupConfig").doc("state");
  const configRefAnon = anonDb.collection("users").doc(ALICE_UID).collection("backupConfig").doc("state");

  // 1. Unauthenticated and cross-user reads/writes on backupConfig denied
  await assertFails(configRefAnon.get());
  await assertFails(configRefBob.get());
  await assertFails(
    configRefBob.set({
      ownerUid: ALICE_UID,
      autoBackupEnabled: true,
      schemaVersion: 1,
      lastBackupStatus: "idle",
      lastBackupSizeBytes: 0,
      lastBackupMessageCount: 0,
      lastBackupConversationCount: 0,
      lastBackupMediaRefCount: 0,
      updatedAt: now,
    })
  );

  // Non-'state' config doc ID rejected even by owner
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("backupConfig").doc("other").set({
      ownerUid: ALICE_UID,
      autoBackupEnabled: false,
      schemaVersion: 1,
      lastBackupStatus: "idle",
      lastBackupSizeBytes: 0,
      lastBackupMessageCount: 0,
      lastBackupConversationCount: 0,
      lastBackupMediaRefCount: 0,
      updatedAt: now,
    })
  );

  // Forbidden plaintext fields rejected on backupConfig
  await assertFails(
    configRefAlice.set({
      ownerUid: ALICE_UID,
      autoBackupEnabled: true,
      schemaVersion: 1,
      lastBackupStatus: "idle",
      lastBackupSizeBytes: 0,
      lastBackupMessageCount: 0,
      lastBackupConversationCount: 0,
      lastBackupMediaRefCount: 0,
      passphrase: "leaked-plaintext-passphrase",
      updatedAt: now,
    })
  );

  // Owner can initialize & toggle backupConfig/state cleanly
  await assertSucceeds(
    configRefAlice.set({
      ownerUid: ALICE_UID,
      autoBackupEnabled: false,
      schemaVersion: 1,
      lastBackupStatus: "idle",
      lastBackupSizeBytes: 0,
      lastBackupMessageCount: 0,
      lastBackupConversationCount: 0,
      lastBackupMediaRefCount: 0,
      updatedAt: now,
    })
  );
  await assertSucceeds(configRefAlice.update({ autoBackupEnabled: true, updatedAt: new Date(Date.now() - 4000) }));

  // 2. Encrypted Backup Manifest lifecycle: in_progress -> chunks -> completed (or interrupted)
  const backupId = "bkp_1765000001_001";
  const manifestRefAlice = aliceDb.collection("users").doc(ALICE_UID).collection("backups").doc(backupId);
  const manifestRefBob = bobDb.collection("users").doc(ALICE_UID).collection("backups").doc(backupId);

  const validManifestBase = {
    backupId,
    ownerUid: ALICE_UID,
    schemaVersion: 1,
    status: "in_progress",
    encryptionAlgorithm: "AES-256-GCM-PBKDF2-SHA256",
    wrappedMasterKeyBase64: "d3JhcHBlZF9tYXN0ZXJfa2V5X2Jhc2U2NA==",
    kdfSaltBase64: "c2FsdF8zMl9ieXRlc19iYXNlNjQ=",
    kdfIterations: 210000,
    archiveSha256Base64: "c2hhMjU2X2FyY2hpdmVfZGlnZXN0X2Jhc2U2NF92YWxpZF9sZW5ndGg=",
    expectedChunks: 1,
    uploadedChunks: 0,
    totalSizeBytes: 2048,
    plaintextJsonBytes: 4096,
    conversationCount: 1,
    messageCount: 4,
    mediaRefCount: 3,
    sourceDeviceId: "dev_pixel_9",
    sourceDeviceName: "Pixel 9",
    includesEncryptedPayloads: true,
    createdAt: now,
    updatedAt: now,
  };

  // Reject manifest containing plaintext message/passphrase/key fields
  await assertFails(manifestRefAlice.set({ ...validManifestBase, messages: ["plaintext"] }));
  await assertFails(manifestRefAlice.set({ ...validManifestBase, masterKeyPlaintext: "leaked" }));
  await assertFails(manifestRefBob.set(validManifestBase));

  await assertSucceeds(manifestRefAlice.set(validManifestBase));

  // 3. Encrypted Chunk creation: immutable once written, cross-user blocked
  const chunkId = "chunk_0000";
  const chunkRefAlice = manifestRefAlice.collection("chunks").doc(chunkId);
  const chunkRefBob = manifestRefBob.collection("chunks").doc(chunkId);

  const validChunk = {
    chunkId,
    backupId,
    ownerUid: ALICE_UID,
    chunkIndex: 0,
    totalChunks: 1,
    ciphertextBase64: "ZW5jcnlwdGVkX2d6aXBfYmFja3VwX2NodW5rX2Jhc2U2NA==",
    chunkSha256Base64: "c2hhMjU2X2NodW5rX2RpZ2VzdF9iYXNlNjRfdmFsaWRfbGVuZ3Ro",
    cipherByteLength: 2048,
    createdAt: now,
  };

  await assertFails(chunkRefBob.set(validChunk));
  await assertSucceeds(chunkRefAlice.set(validChunk));

  // Chunks cannot be mutated after creation (integrity protection), and Bob cannot read them
  await assertFails(chunkRefBob.get());
  await assertFails(chunkRefAlice.update({ ciphertextBase64: "dGFtcGVyZWRfY2lwaGVydGV4dF9iYXNlNjQ=" }));

  // Owner can finalize manifest as completed and update config
  await assertSucceeds(
    manifestRefAlice.update({
      status: "completed",
      uploadedChunks: 1,
      completedAt: new Date(Date.now() - 3000),
      updatedAt: new Date(Date.now() - 3000),
    })
  );
  await assertSucceeds(
    configRefAlice.update({
      activeBackupId: backupId,
      lastBackupStatus: "completed",
      lastBackupSizeBytes: 2048,
      lastBackupMessageCount: 4,
      lastBackupConversationCount: 1,
      lastBackupMediaRefCount: 3,
      lastBackupAt: new Date(Date.now() - 3000),
      updatedAt: new Date(Date.now() - 3000),
    })
  );

  // Immutable identity fields on manifest cannot be altered
  await assertFails(manifestRefAlice.update({ ownerUid: BOB_UID, updatedAt: new Date(Date.now() - 2000) }));

  // Owner can clean up chunks and delete manifest; Bob cannot
  await assertFails(chunkRefBob.delete());
  await assertFails(manifestRefBob.delete());
  await assertSucceeds(chunkRefAlice.delete());
  await assertSucceeds(manifestRefAlice.delete());
  await assertSucceeds(configRefAlice.delete());
});
