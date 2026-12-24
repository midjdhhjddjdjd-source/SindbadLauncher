# Account database encryption (design, not shipped)

Status: design and primitives on `feature/deferred`. Nothing here is on a release branch, and
nothing ships until it is proven on a device image in CI.

## What is exposed today

`launcher_data.db` (Room, schema v2) stores accounts, auth servers and game paths. The account
row keeps `accessToken`, `clientToken`, `profileId` and `username` in plaintext. Anyone who can
read that file, or a backup or a crash dump containing it, can act as the account until the token
expires or is revoked.

## Shape of the fix

Field-level encryption of the secret columns, not whole-database encryption:

- AES-256-GCM per value, key held in the Android Keystore (`sindbad_account_secrets_v1`), never in
  the app data directory and never in a backup.
- Stored as a versioned envelope: `v1:<base64 iv>:<base64 ciphertext+tag>` (`SecretBox`).
- Readers accept both sealed and plaintext values while the migration runs (`openOrPlain`).
- Only the columns that are secrets get sealed. `username` and `profileId` stay readable so lists,
  sorting and the account picker keep working without a key.

Chosen over SQLCipher because it needs no new native dependency, the migration is row-by-row and
resumable, and a failure cannot leave the whole database unreadable.

## Migration

1. Ship the reader first: every read of a secret column goes through `openOrPlain`. Plaintext rows
   keep working, so step 1 alone changes no behaviour.
2. Migrate in the background on startup: for each account row whose secret is not sealed, seal it
   and write it back, one row per transaction, with a per-row guard so an interrupted run resumes.
3. Verify: count sealed vs plaintext rows; only when every row is sealed may the plaintext path be
   removed in a later release.
4. Never migrate on a device without a usable Keystore: if key creation fails, leave the row
   plaintext and report it, rather than writing a value that cannot be read back.

## What proves it

- Unit (JVM): round trip, distinct ciphertext per write, wrong key fails, tampered byte fails,
  legacy plaintext still reads (`SecretBoxTest`).
- Device image in CI, before anything ships: a fresh install migrates an existing plaintext
  database, the account list still loads, and a copied database file cannot be read by a second
  install with a different Keystore key.

## What it does not protect against

A fully compromised device that can act as this app can ask the Keystore to decrypt. This raises
the cost of reading a stolen file; it does not defend against code execution inside the app.
