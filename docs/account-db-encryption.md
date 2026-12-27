# Account database encryption

Status: on `account-crypto` only. Nothing here is on `main`, nothing ships, and the write flag
still defaults to off. The four proofs below run on an emulator in CI
(`.github/workflows/account_crypto.yml`).

## What is exposed today

`launcher_data.db` (Room, schema v2) stores accounts, auth servers and game paths. The account
row keeps `accessToken`, `clientToken`, `refreshToken` and `otherPassword` in plaintext. Anyone who
can read that file, or a backup or a crash dump containing it, can act as the account until the
token expires or is revoked.

## Shape of the fix

Field-level encryption of the secret columns, not whole-database encryption:

- AES-256-GCM per value, key held in the Android Keystore (`sindbad_account_secrets_v1`), never in
  the app data directory and never in a backup.
- Stored as a versioned envelope: `v1:<base64 iv>:<base64 ciphertext+tag>` (`SecretBox`).
- Only the columns that are secrets get sealed. `username` and `profileId` stay readable so lists,
  sorting and the account picker keep working without a key.

Chosen over SQLCipher because it needs no new native dependency, the migration is row-by-row and
resumable, and a failure cannot leave the whole database unreadable.

## Read and write are separate paths

This is the part that makes a rollback safe, so it is worth stating plainly:

- **Write** (`AccountSecretStorage.writeCodec`) only exists while the flag is on. With the flag off
  the app writes plaintext, exactly like a build from before this work.
- **Read** (`AccountSecretStorage.readCodec`) does not look at the flag at all. It looks for the
  Keystore key and decrypts any row whose secret is an envelope. A build with the flag off, which is
  what a user gets by installing an older APK over a newer one, therefore still reads a migrated
  database instead of handing `v1:...` strings to the login code as tokens.
- Reading never creates a key. If the key is gone (data cleared, another device, another install),
  `readCodec` returns null and every sealed row is treated as unreadable.

`AccountSecretCodec.read` returns `Ok(account, sealed)` or `Unreadable(account, fields)`. The
unreadable case blanks the secret fields and keeps the ciphertext in the database, so a later build
with the key can still recover it, and the account stays listed.

## Migration

1. Ship the reader first: every read of a secret column goes through the codec. Plaintext rows keep
   working, so step 1 alone changes no behaviour.
2. Migrate in the background on startup: for each account row whose secret is not sealed, seal it
   and write it back, one row per transaction.
3. After a run that sealed rows, `PRAGMA wal_checkpoint(TRUNCATE)` once. Without it the pre-migration
   plaintext pages are still in `launcher_data.db-wal`, so copying `databases/` right then still
   yields the old tokens. Sealing protects the row; the checkpoint protects the file.
4. Never migrate on a device without a usable Keystore: if key creation fails, leave the row
   plaintext and report it, rather than writing a value that cannot be read back.
5. A row that cannot be sealed is left plaintext, and the account screen says so (see below).

## What the user sees

`AccountSecretStorage.report` carries one state per account row: `SEALED`, `PLAINTEXT`,
`UNREADABLE`. The account screen renders `AccountSecretsWarning` from it:

- any `UNREADABLE` row: "Some accounts need signing in again: their saved tokens cannot be read on
  this device."
- any `PLAINTEXT` row while the flag is on: "Some accounts are still stored without encryption on
  this device."

So a refused row or a lost key is not a silent plaintext fallback or a mysterious sign-in prompt.

## What proves it

On the emulator, in `ci/account-crypto-proof.sh`, two builds of the same commit:

1. **Sealed rows are unreadable without the key.** Seeded plaintext secrets are found in the
   database files; after migration the stored value is a `v1:` envelope and neither secret is in
   any `launcher_data.db*` file after the checkpoint. A second Keystore key cannot open the
   envelope (`AEADBadTagException`), a one-byte change to the ciphertext is rejected the same way,
   and in the rollback build the key is deleted: the account stays listed, the token is blanked, the
   report says `UNREADABLE` and the ciphertext is untouched.
2. **The migration is idempotent.** A full row dump (all four secret columns) before and after a
   second migration is identical.
3. **The failure path leaves the account usable and says so.** A row the injector refuses to seal
   stays plaintext, the sealed rows around it stay sealed, the account is listed by the app's own
   load path with its token intact, and the report marks it `PLAINTEXT` so the account screen shows
   the warning.
4. **Rollback is safe.** The flag-off build is installed over the flag-on one with the data kept; it
   asserts the flag is off, that the rows are still sealed, and that it reads the original tokens
   through the app's own load path.

Unit (JVM) tests cover the same codec rules without a device: round trip, distinct ciphertext per
write, wrong key fails, tampered byte fails, legacy plaintext still reads, and the unreadable result
blanks secrets while keeping the readable fields.

## What it does not protect against

A fully compromised device that can act as this app can ask the Keystore to decrypt. This raises
the cost of reading a stolen file; it does not defend against code execution inside the app.
