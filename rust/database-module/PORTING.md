# Porting notes: `DatabaseModule.kt` → Rust

Source (read-only, unmodified):
`/data/user/0/ai.antigem/files/home/.antigem/uploads/4b9a790a9a0f473f/DatabaseModule.kt.txt`

## Behavior list (characterized before implementing)

Original public surface — every observable behaviour:

| # | Behaviour | Detail |
|---|---|---|
| 1 | `provideAppDatabase(context)` builds a Room database | Builder keyed by application `Context`, `AppDatabase::class.java`, and `AppDatabase.DATABASE_NAME` |
| 2 | Destructive migration fallback | `.fallbackToDestructiveMigration(dropAllTables = true)` — on schema change all tables are dropped and recreated; existing data is lost |
| 3 | Singleton scope for the database | `@Singleton` in `SingletonComponent`: one `AppDatabase` per app/component; later requests return the same instance |
| 4 | `provideUsageDao(database)` | Returns `database.usageDao()`, derived from the exact `AppDatabase` instance passed in |
| 5 | Singleton scope for the DAO | `@Singleton` on `provideUsageDao` too: Hilt caches the DAO it creates |
| 6 | No error handling in the module | Builder failures propagate to the caller as exceptions; the module itself catches nothing |
| 7 | No name validation in this file | `DATABASE_NAME` is used verbatim; if Room rejects a name, that happens inside Room, not here |

Incidental Kotlin/Hilt traits dropped (not behaviour):

- `@Module`, `@InstallIn(SingletonComponent::class)`, `@Provides`,
  `@ApplicationContext`, `object DatabaseModule` — Hilt graph mechanics.
  In Rust the caller owns and stores a [`DatabaseModule`]; no global
  component is needed.
- `Room.databaseBuilder(...).build()` call chain and Android types
  (`Context`, Room builder) — platform mechanics, kept behind the
  `DatabaseOpener` trait instead of being faked in Rust.
- Package/imports (`com.englesoft.netspeedindicator...`) — no Rust equivalent needed.

Quiet edges:

- Empty or odd `DATABASE_NAME` values: unspecified by this file; the port
  stores and forwards the name verbatim (opener decides validity).
- Failed first open: Kotlin/Hilt does not cache a failed provider call;
  the next request retries the builder. Preserved (see tests).
- Repeated `provideAppDatabase` calls with a different `Context`: Hilt
  singleton means the new context is never used. Preserved by `OnceLock`.

## API mapping

| Kotlin / Hilt | Rust equivalent |
|---|---|
| `object DatabaseModule` in `SingletonComponent` | `DatabaseModule<O: DatabaseOpener>` — caller-owned struct; no global state |
| `@Provides @Singleton fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase` | `DatabaseModule::provide_app_database(&self, context: &O::Context) -> Result<&O::Database, O::Error>`; instance cached in `std::sync::OnceLock` |
| `Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.DATABASE_NAME).fallbackToDestructiveMigration(dropAllTables = true).build()` | `DatabaseOpener::open(&self, context, name: &str, policy: MigrationPolicy) -> Result<Database, Error>` — implemented by the platform side (Room on Android); tests use a fake |
| `AppDatabase.DATABASE_NAME` (value not in this file) | `DatabaseConfig.name: String` supplied by the caller — see Open questions |
| `fallbackToDestructiveMigration(dropAllTables = true)` | `MigrationPolicy::DestructiveDropAllTables`, the default in `DatabaseConfig::new` |
| `@Provides @Singleton fun provideUsageDao(database: AppDatabase): UsageDao` (`return database.usageDao()`) | `DatabaseModule::provide_usage_dao(&self, database: &O::Database) -> O::Database::UsageDao`, delegates to the given instance |
| `AppDatabase` (Room class) | `trait AppDatabase { type UsageDao: UsageDao; fn usage_dao(&self) -> Self::UsageDao; }` |
| `UsageDao` (Room DAO) | `trait UsageDao` (marker; DAO methods belong to the platform impl) |
| `android.content.Context` (`@ApplicationContext`) | `trait DatabaseContext` (marker); concrete type chosen by the platform opener |
| Provider exceptions propagate | `O::Error` returned via `Result`; opener errors are never swallowed or cached |

## Test mapping

No original tests exist for this file. Characterization tests (all in
`src/lib.rs`, module `tests`):

| Behaviour # | Rust test |
|---|---|
| 2 | `default_migration_policy_is_destructive_drop_all_tables` |
| 1, 2 | `provide_app_database_passes_name_and_policy_to_opener` |
| 3 | `singleton_provider_returns_same_instance_and_opens_once` |
| 6 | `opener_error_propagates_and_is_not_cached` |
| 4 | `provide_usage_dao_delegates_to_given_database` |
| 7 | `empty_and_whitespace_names_pass_through_without_validation` |

Test doubles: `FakeOpener` records every `(context_id, name, policy)` call
and can fail its first open; `FakeDatabase`/`FakeUsageDao` carry the owning
database id so delegation is observable.

## Deliberate differences

- **No Android/Room code.** Per the task constraints the platform builder is
  behind `DatabaseOpener`. A production Android build would implement that
  trait (e.g. via a thin Kotlin/JNI bridge or a native opener); this crate
  intentionally ships no such impl. The rust-port skill's Kotlin→Rust
  guidance (keep Android SDK in Kotlin, port pure logic host-side) is
  followed in spirit: only the provider logic is ported.
- **DAO singleton caching dropped, delegation kept.** Hilt's `@Singleton`
  on `provideUsageDao` caches the DAO object app-wide. The Rust provider
  delegates to the database instance it is given on every call and does
  not cache. Observable difference: repeated calls may return distinct DAO
  handles, and a call with a different database returns that database's
  DAO. In the real graph the database is itself a singleton, so results
  are equivalent; callers needing DAO identity can store the returned DAO.
  The database singleton (the guarantee that matters) is preserved with
  `OnceLock`.
- **Ownership instead of Hilt injection.** Kotlin callers receive instances
  from the DI graph; Rust callers own the `DatabaseModule` and pass
  `&Context`/`&Database`. No `unsafe`, no globals.
- **No name validation added.** `DatabaseConfig` stores the name verbatim
  (including empty). Any rejection is the opener's/platform's decision,
  matching the original file.

## Preserved quirks

- **Destructive migration is the default policy.** A schema mismatch drops
  all tables and loses data, exactly as
  `fallbackToDestructiveMigration(dropAllTables = true)` does. Kept on
  purpose; see `MigrationPolicy`.
- **Failed opens are not cached.** First-call failure propagates and the
  next call retries the opener (Hilt provider-throws semantics).
- **Later contexts are ignored** once the singleton exists.
- **Names are forwarded verbatim**, including empty/whitespace values.

## Open questions

1. **What is `AppDatabase.DATABASE_NAME`?** The constant's value is not in
   `DatabaseModule.kt`. It must be supplied by the caller when building
   `DatabaseConfig::new(...)`. Do not guess it here; tests use the
   placeholder `"test-database-name"`, which is asserted nowhere as the
   real name.
2. Should the production opener be a JNI/Kotlin bridge, a native Rust
   database, or something else? Out of scope for this port; `DatabaseOpener`
   is the seam.
3. Are there other migration policies callers need (e.g. fail-on-mismatch)?
   The original uses only destructive-drop-all; `MigrationPolicy` is
   `#[non_exhaustive]` so variants can be added without breaking matches.

## Verification

Run in this crate directory (toolchain: cargo/rustc 1.100.1):

```bash
cargo build
cargo test
cargo clippy --all-targets -- -D warnings
cargo fmt
```

Results:

- `cargo build` — `Finished dev profile`, exit 0.
- `cargo test` — 6 passed, 0 failed (plus 0 doc-tests).
- `cargo clippy --all-targets -- -D warnings` — clean, exit 0.
- `cargo fmt` — applied, exit 0; build/test/clippy re-run clean afterwards.

Environment note: phone storage (`/storage/emulated/0`) is mounted
`noexec`, so the test binary cannot execute from the default `target/`
(`Permission denied (os error 13)`). Tests were run with
`CARGO_TARGET_DIR="$TMPDIR/database-module-target"`; the crate source is
unaffected. Also note `OnceLock::get_or_try_init` is still unstable on
this toolchain, so the singleton uses `OnceLock::set` under a `Mutex`
(see `init_lock` in `src/lib.rs`).
