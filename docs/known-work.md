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

## Two modpack import paths: collapse them after a green build

**Which ships today:** `ModpackImporter` (unzip → `PackParser` for CurseForge, Modrinth, MultiMC and
MCBBS → `ModPackInstaller`). This is the path the app runs when a user opens a `.mrpack`, and it is
the only one that has ever been built or tested on a device.

**Which is tested but not wired:** `MrPackReader` + `MrPackInstaller` + `TransferCoordinator` +
`TransferScreen`, added during the 5.0 transfer work. It has a format-version check, a loader check,
path safety on both the manifest and the extracted overrides, sha1 and sha512 verification of every
downloaded file, staging in a sibling directory with a rename only on success, and a refusal to touch
an existing instance - all covered by `scripts/verify-rules.sh` (68 tests, green). It also has the
Android-side screen around it, which is unproven.

**Why it was not collapsed on sight:** the two do not protect the same things, and deleting the path
whose rules are tested in favour of one that cannot be compiled here is tidying that can cost someone
an instance.

**The collapse, in this exact order, once a build exists:**

1. Apply `MrPackRules.check(...)` inside `ModrinthPackParser` before anything is extracted, so the
   existing path inherits the format-version, loader, path-safety and hash rules. Its `Problem` enum
   already has one message key per refusal (`transfer_error_*` in `strings.xml`).
2. Fold the staging and hash behaviour into `ModPackInstaller`: download into a sibling
   `<version>.installing` directory, verify each file, rename only when the whole pack is ready, and
   name the files that failed rather than failing with a bare exception.
3. Delete `TransferCoordinator` and `TransferScreen` (and the nav key and category entry that point at
   them), keeping the folder-zip export/import, which nothing else in the project does.
4. Run `scripts/verify-rules.sh` and the unit suite; the mrpack tests should move to whichever classes
   survive rather than being deleted with the duplicates.

The rules are not in question: `MrPackRules` is already used by the exporter and carries the test that
names the CurseForge address that shipped broken in 4.0.0.
