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

## Two modpack import paths: collapsed on a branch, awaiting a build

**State:** the collapse is written, on branch `collapse-import`, not merged and not pushed. Steps 1 and
3 of the plan below are done: `MrPackRules.check` now gates `ModrinthPack.readModrinth` (with the empty
`files[]` exception), and the duplicate path is deleted - `MrPackInstaller`, `MrPackReader`, the
coordinator's mrpack routing and the http source that only it used are gone. The rules layer's tests
moved rather than disappeared: 52 tests, green.

**What is left of step 2:** staging and hashing. Hashing is done - sha1 by the download engine, sha512
by the completion hook in `ModDownloader`. Staging is satisfied by `ModpackImporter`'s own temp
directory and cleanup, which was verified by reading, not by running.

**What deliberately stayed:** `TransferCoordinator` and `TransferScreen`, reduced to the folder zip,
because nothing else in the project produces a plain instance folder for Pojav and Amethyst. They are
no longer an import path for `.mrpack`.

Merging the branch is gated on a build: if the first compile says the gate is wrong, dropping the
branch costs nothing.

## The original plan, kept for reference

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

## Rule coverage: `MrPackRules` against the shipped import and export path

Every rule the new transfer code enforces, and whether the code users actually run enforces it too.
Written down so the next person can check one column instead of reading two implementations.

| Rule in `MrPackRules` | Shipped import path | Shipped export path |
| --- | --- | --- |
| `formatVersion == 1` | enforced (`09cd7cfda`) | writes 1 |
| `game == "minecraft"` | enforced (`09cd7cfda`) | writes "minecraft" |
| a `minecraft` dependency is present | enforced (`a444229f0`) | refuses to export without one (`09cd7cfda`) |
| the loader is one we can install | enforced (`a444229f0`) | maps the loader it knows, omits it otherwise |
| every path stays inside the instance | enforced (`8e9cb5d64`) | paths are derived from real files on disk |
| both sha1 and sha512 are present | required by the manifest model: both fields are non-null, so a pack missing one fails to parse | both are written |
| a download address is https | enforced (`NoDownloadUrl`) | only allowlisted hosts reach `files[]` (`9a4929e50`) |
| `files[]` is not empty | **deliberately not enforced** - see below | refuses to export an empty plan |

**The one deliberate exception: an empty `files[]`.** The spec says a pack lists files, but a pack whose
content lives entirely in `overrides` is something real tools produce, and refusing it would break
working packs to satisfy a sentence with no user harm behind it. Import accepts it; export will not
create one.

**One asymmetry worth knowing, and the first task after the first green build:** sha512 is written and
required to exist, but only sha1 is verified on download, because that is what `ModDownloader` checks.
The manifest already carries the sha512, so checking it costs nothing and closes a gap that exists only
because the downloader predates the rule. It is not done here because it changes download behaviour on
a path that cannot be compiled in this environment - but it goes ahead of the import collapse, not
behind it.
