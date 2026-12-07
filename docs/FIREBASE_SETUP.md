# Firebase Configuration Documentation — Calculator Messenger

## Overview

This Android application uses Firebase as its backend while presenting a fully functional, 100% light-theme Calculator as its primary surface. Entering the secret expression `2+3+4` and pressing `=` transitions smoothly to the Firebase-authenticated Messenger flow.

> **Security Boundary Notice:** The calculator screen and `2+3+4` expression are strictly a **disguise / access-discovery mechanism**, NOT a security boundary. All private messaging data is protected independently by Firebase Authentication and Cloud Firestore Security Rules.

## Provisioned Firebase Services

- **Authentication:** Provisioned with **Google Sign-In** (`GetSignInWithGoogleOption` + `R.string.default_web_client_id`).
  - **Manual Firebase Console Configuration Required for Email/Password:** AI Studio's `ProvisionFirebase` provisions Google Sign-In only. Email/Password Sign-Up, Email/Password Login, and Password Reset Email require manually enabling **Email/Password** in the Firebase Console (`Authentication -> Sign-in method -> Email/Password`).
- **Database:** Cloud Firestore Enterprise edition using the provisioned named database ID in `app/src/main/res/values/firebase_applet_config.xml` (`R.string.firestore_database_id`).
  - Always obtain Firestore via `FirebaseFirestore.getInstance(context.getString(R.string.firestore_database_id))`.
- **Media Storage (Phases 6–9):**
  - App targets bucket `gen-lang-client-0703897182.firebasestorage.app` (`app/google-services.json`) storing private conversation media under `conversations/{conversationId}/images/{fileName}` (max 10 MB; JPG, PNG, WebP), `conversations/{conversationId}/thumbnails/{fileName}` (max 2 MB; image/*), `conversations/{conversationId}/videos/{fileName}` (max 50 MB; MP4, WebM), `conversations/{conversationId}/voice/{fileName}` (max 20 MB, max 5 min; audio/mp4, audio/webm, audio/m4a, audio/aac, audio/ogg, audio/3gpp), and optional profile pictures under `profilePictures/{userId}/{fileName}` (max 5 MB, owner-only write, read tied to `profilePhotoVisibility == 'everyone'`).
  - Hardened Firebase Storage Security Rules live in `/storage.rules`. Because AI Studio's `DeployRules` RPC deploys `firestore.rules` only, enable Firebase Storage in the Firebase Console (`Build -> Storage`) and deploy `/storage.rules` before live two-device media/voice uploads.

## Firestore Data Model (`firebase-blueprint.json`)

- `/users/{uid}` — Owner-only private profile (`uid`, `fullName`, `username`, `email`, `profilePhotoURL?`, `accountStatus`, `lastSeenVisibility`, `onlineStatusVisibility`, `profilePhotoVisibility`, `readReceiptsEnabled`, `createdAt`, `lastSeen`). Plaintext passwords are never stored.
- `/userDirectory/{uid}` — Non-PII discovery & presence record (`uid`, `username`, `fullName`, `fullNameLower`, `profilePhotoURL?`, `isOnline?`, `lastSeen?`, `lastSeenVisibility?`, `onlineStatusVisibility?`, `profilePhotoVisibility?`, `updatedAt`) queried with bounded prefix ranges (`limit <= 25`) for Find People. Firestore rules reject writes where `onlineStatusVisibility == 'nobody'` with `isOnline == true`, `lastSeenVisibility == 'nobody'` with `lastSeen` present, or `profilePhotoVisibility == 'nobody'` with `profilePhotoURL` present.
- `/usernames/{username}` — Atomic unique username reservation (`uid`, `createdAt`) bound via `existsAfter`/`getAfter` to `/users/{uid}` creation; list queries are denied (`allow list: if false`).
- `/conversations/{conversationId}` — Strictly 1-to-1 private conversation with deterministic sorted ID (`uidA_uidB`), `participants` (size 2 sorted), `createdBy`, `unreadCounts`, `lastMessage?`, `lastMessageType?`, `lastMessageSenderId?`, `lastMessageAt?`, `createdAt`, `updatedAt`.
- `/conversations/{conversationId}/messages/{messageId}` — Immutable-content 1-to-1 messages (`messageId`, `conversationId`, `senderId`, `receiverId`, `participants`, `messageType`, `text?`, `mediaURL?`, `audioURL?`, `thumbnailURL?`, `duration?`, `fileName?`, `fileSize?`, `mimeType?`, `replyToMessageId?`, `replyToSenderId?`, `replyToMessageType?`, `replyToPreview?`, `deletedFor?`, `deletedForEveryone?`, `deletedAt?`, `status`, `createdAt`, `deliveredAt?`, `seenAt?`). Media URLs must match `firebasestorage.googleapis.com` or `storage.googleapis.com`. Only the recipient (`receiverId`) can transition `status` forward (`sent -> delivered -> seen`, with `seenAt` required on `seen`); participants can append only their own UID to `deletedFor`; and the sender can tombstone a message (`deletedForEveryone = true`) within 15 minutes of `createdAt`.

## Security Rules & Local Testing

Security rules live in `/firestore.rules` and are verified against the local Cloud Firestore emulator (`firebase.json` on port `8085`) via:

```bash
FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js
```
