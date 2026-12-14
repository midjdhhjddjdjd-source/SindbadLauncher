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
