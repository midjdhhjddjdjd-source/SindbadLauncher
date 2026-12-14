# Known work

Things we have decided on, are not doing yet, and do not want to rediscover from scratch.

## Drop the `accounts.otherPassword` column

**State:** the column exists, is always written blank, and nothing reads it back.

The authlib-injector password is kept in memory only: it is blanked before the row
is written (`AccountsManager.suspendSaveAccount`), cleared again when accounts are
loaded, and an empty value is what makes the launcher ask for the password again
before a launch (`GameLaunchFlow`). The database column is a leftover from before
that decision.

**Why it is still there:** removing it needs a Room version 2 to 3 migration.
SQLite's `DROP COLUMN` only exists from 3.35, which not every supported Android
version has, so the migration has to rebuild the table: create `accounts_new`
without the column, copy every row, drop the old table, rename. Room compares the
resulting schema against its generated one when the database opens, so a mismatch
in a type or a `NOT NULL` is not a warning, it is the app failing to open for
someone who already has accounts.

**What it needs before it lands:**

1. Bump `AppDatabase` to version 3 and add `MIGRATION_2_3` with the rebuild.
2. Mark the field `@Ignore` so Room stops generating the column.
3. A device test: install over a build that has accounts, open the account list,
   confirm the accounts are all there and the app did not crash.

Until there is a device path to verify it, the column stays. It holds nothing.

## Two modpack import paths, and which one should survive

**State:** the project already imports local `.mrpack` files through `ModpackImporter` →
unzip → `PackParser` (CurseForge, Modrinth, MultiMC, MCBBS) → `ModPackInstaller`. During the 5.0
transfer work I added a second path beside it: `MrPackReader` + `MrPackInstaller` + `TransferCoordinator`
+ `TransferScreen`. Both can end up installing a pack from a file the user picked.

This is the same mistake as the duplicate writer, caught later: two implementations of one job drift,
and the drift is invisible until one of them is fixed and the other is not. The writer was deleted for
that reason (`11b97d62f`); the importer was not, because the two paths are not equal in what they
protect.

**What the new path has that the old one may not:** a format-version check, a loader-support check, a
path-safety check on both the manifest and the extracted overrides, hash verification of every
downloaded file against both sha1 and sha512, staging in a sibling directory with a rename only on
success, and a refusal to touch an existing instance. Every one of those has a test, and the rules
layer compiles and passes them outside CI (`scripts/verify-rules.sh`, 68 tests).

**What the old path has that the new one does not:** four pack formats, integration with the task-flow
UI, mirror handling, mobile-data confirmation, and it is the path the app already ships and the one
`ModpackImporter` drives.

**Recommended resolution, in order of preference:**

1. Keep one path: `ModpackImporter`, with `MrPackRules` applied as a gate inside `ModrinthPackParser`
   before anything is extracted, and `MrPackInstaller`'s staging and hash rules folded into
   `ModPackInstaller`. Delete `TransferCoordinator` and `TransferScreen`. This keeps the verified
   rules and removes the duplication, but it is an Android-side change that cannot be compiled here.
2. Keep both but make the new one the only path reachable from the transfer screen and mark the old
   one's Modrinth parser as the one to retire. Honest, but it leaves two implementations in the tree.

Not decided here, because it changes shipped behaviour and cannot be verified without a build. The
rules themselves are not in question: `MrPackRules` is already used by the exporter and has the test
that names the CurseForge address that shipped broken.
