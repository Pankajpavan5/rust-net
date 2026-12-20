//! Host-testable port of the Kotlin Hilt `DatabaseModule` providers.
//!
//! The original module supplies a Room `AppDatabase` as a singleton and a
//! `UsageDao` derived from that database. The platform builder (Room on
//! Android) stays behind [`DatabaseOpener`], so the provider and
//! singleton behaviour can be tested without Android.

use std::error::Error;
use std::fmt::Debug;
use std::sync::{Mutex, OnceLock};

/// Application context handed to the platform database builder.
///
/// The Kotlin original passes an Android `Context`; here it is an opaque
/// marker type supplied by the platform side of [`DatabaseOpener`].
pub trait DatabaseContext: Debug + Send + Sync + 'static {}

/// Usage data access object derived from an [`AppDatabase`].
pub trait UsageDao: Debug + Send + Sync + 'static {}

/// Database instance that can derive its [`UsageDao`](AppDatabase::UsageDao).
pub trait AppDatabase: Debug + Send + Sync + 'static {
    /// DAO type this database hands out.
    type UsageDao: UsageDao;

    /// Returns the usage DAO for this database instance.
    fn usage_dao(&self) -> Self::UsageDao;
}

/// What to do when the on-disk schema no longer matches the expected schema.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
#[non_exhaustive]
pub enum MigrationPolicy {
    /// Discard all tables and recreate the database from scratch.
    ///
    /// Matches the original `fallbackToDestructiveMigration(dropAllTables = true)`:
    /// a schema change destroys existing data instead of migrating it.
    #[default]
    DestructiveDropAllTables,
}

/// Name and migration policy used to open the database.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DatabaseConfig {
    name: String,
    migration_policy: MigrationPolicy,
}

impl DatabaseConfig {
    /// Creates a config with [`MigrationPolicy::DestructiveDropAllTables`].
    ///
    /// The name is stored verbatim; no validation is added beyond what the
    /// original had, because rejecting names is the platform builder's job.
    pub fn new(name: impl Into<String>) -> Self {
        Self::new_with_migration_policy(name, MigrationPolicy::default())
    }

    /// Creates a config with an explicit migration policy.
    pub fn new_with_migration_policy(
        name: impl Into<String>,
        migration_policy: MigrationPolicy,
    ) -> Self {
        Self {
            name: name.into(),
            migration_policy,
        }
    }

    /// Database name, exactly as supplied.
    pub fn name(&self) -> &str {
        &self.name
    }

    /// Migration policy applied when opening the database.
    pub fn migration_policy(&self) -> MigrationPolicy {
        self.migration_policy
    }
}

/// Platform-specific database builder (Room's `databaseBuilder` on Android).
///
/// Implementors receive the context, database name, and migration policy
/// and either return a database or their own error type.
pub trait DatabaseOpener {
    /// Context type consumed when opening a database.
    type Context: DatabaseContext;

    /// Database type produced by opening.
    type Database: AppDatabase;

    /// Error returned when opening fails.
    type Error: Error + Send + Sync + 'static;

    /// Opens (building if needed) the named database for `context`.
    ///
    /// # Errors
    ///
    /// Returns the platform builder's error when the database cannot be built.
    fn open(
        &self,
        context: &Self::Context,
        name: &str,
        policy: MigrationPolicy,
    ) -> Result<Self::Database, Self::Error>;
}

/// Singleton-scoped providers, replacing the Hilt module.
///
/// The database is opened at most once: the first successful
/// [`provide_app_database`](Self::provide_app_database) call builds it and
/// later calls return the same instance. A failed open is not cached, so
/// the next call retries, mirroring a Hilt provider that throws.
#[derive(Debug)]
pub struct DatabaseModule<O: DatabaseOpener> {
    opener: O,
    config: DatabaseConfig,
    database: OnceLock<O::Database>,
    /// Serializes first-open attempts so the database is built once.
    /// `OnceLock::get_or_try_init` is unstable, so retries are handled by
    /// only setting the `OnceLock` after a successful open.
    init_lock: Mutex<()>,
}

impl<O: DatabaseOpener> DatabaseModule<O> {
    /// Creates a module that opens databases through `opener`.
    pub fn new(opener: O, config: DatabaseConfig) -> Self {
        Self {
            opener,
            config,
            database: OnceLock::new(),
            init_lock: Mutex::new(()),
        }
    }

    /// Configuration this module opens its database with.
    pub fn config(&self) -> &DatabaseConfig {
        &self.config
    }

    /// Returns the singleton database, opening it on first use.
    ///
    /// Repeated calls return the same instance; the `context` of later
    /// calls is ignored, as with a Hilt `@Singleton` provider.
    ///
    /// # Errors
    ///
    /// Returns the opener's error when the database cannot be built.
    pub fn provide_app_database(&self, context: &O::Context) -> Result<&O::Database, O::Error> {
        if let Some(database) = self.database.get() {
            return Ok(database);
        }
        // T03-BUG-001: a panicking opener poisons this mutex, but the guarded
        // data is `()` and the double-check below re-establishes the
        // invariant, so recover instead of failing every later call.
        // T03-BUG-001: a panicking opener poisons this mutex, but the guarded
        // data is `()` and the double-check below re-establishes the
        // invariant, so recover instead of failing every later call.
        let _guard = self
            .init_lock
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        if let Some(database) = self.database.get() {
            return Ok(database);
        }
        let database =
            self.opener
                .open(context, self.config.name(), self.config.migration_policy())?;
        // Holding `init_lock` after the re-check means no other caller can
        // have set the instance, so `set` succeeds; ignore the result to
        // stay correct if that ever changes.
        let _ = self.database.set(database);
        Ok(self.database.get().expect("database was just initialized"))
    }

    /// Returns the usage DAO derived from `database`.
    ///
    /// Delegates to the exact instance given, mirroring
    /// `database.usageDao()` in the original.
    pub fn provide_usage_dao(
        &self,
        database: &O::Database,
    ) -> <<O as DatabaseOpener>::Database as AppDatabase>::UsageDao {
        database.usage_dao()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fmt;
    use std::sync::Mutex;

    #[derive(Debug)]
    struct FakeContext {
        id: u32,
    }

    impl DatabaseContext for FakeContext {}

    #[derive(Debug, PartialEq, Eq)]
    struct FakeUsageDao {
        database_id: u32,
    }

    impl UsageDao for FakeUsageDao {}

    #[derive(Debug)]
    struct FakeDatabase {
        id: u32,
    }

    impl AppDatabase for FakeDatabase {
        type UsageDao = FakeUsageDao;

        fn usage_dao(&self) -> FakeUsageDao {
            FakeUsageDao {
                database_id: self.id,
            }
        }
    }

    #[derive(Debug)]
    struct FakeOpenError;

    impl fmt::Display for FakeOpenError {
        fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
            f.write_str("fake open failed")
        }
    }

    impl Error for FakeOpenError {}

    #[derive(Debug, Clone, PartialEq, Eq)]
    struct RecordedCall {
        context_id: u32,
        name: String,
        policy: MigrationPolicy,
    }

    #[derive(Debug, Default)]
    struct FakeOpener {
        calls: Mutex<Vec<RecordedCall>>,
        fail_first_call: bool,
        panic_first_call: bool,
    }

    impl FakeOpener {
        fn calls(&self) -> Vec<RecordedCall> {
            self.calls
                .lock()
                .expect("fake opener lock poisoned")
                .clone()
        }
    }

    impl DatabaseOpener for FakeOpener {
        type Context = FakeContext;
        type Database = FakeDatabase;
        type Error = FakeOpenError;

        fn open(
            &self,
            context: &FakeContext,
            name: &str,
            policy: MigrationPolicy,
        ) -> Result<FakeDatabase, FakeOpenError> {
            // Release the fixture lock before any panic/error return so the
            // test only exercises production-lock poisoning.
            let call_index = {
                let mut calls = self.calls.lock().expect("fake opener lock poisoned");
                calls.push(RecordedCall {
                    context_id: context.id,
                    name: name.to_owned(),
                    policy,
                });
                calls.len()
            };
            if self.fail_first_call && call_index == 1 {
                return Err(FakeOpenError);
            }
            if self.panic_first_call && call_index == 1 {
                panic!("fake opener panic");
            }
            Ok(FakeDatabase {
                id: call_index as u32,
            })
        }
    }

    fn module_with(name: &str) -> DatabaseModule<FakeOpener> {
        DatabaseModule::new(FakeOpener::default(), DatabaseConfig::new(name))
    }

    #[test]
    fn default_migration_policy_is_destructive_drop_all_tables() {
        assert_eq!(
            MigrationPolicy::default(),
            MigrationPolicy::DestructiveDropAllTables
        );
        assert_eq!(
            DatabaseConfig::new("test-database-name").migration_policy(),
            MigrationPolicy::DestructiveDropAllTables
        );
    }

    #[test]
    fn provide_app_database_passes_name_and_policy_to_opener() {
        let module = module_with("test-database-name");
        let context = FakeContext { id: 7 };

        let database = module
            .provide_app_database(&context)
            .expect("fake opener must succeed");

        assert_eq!(database.id, 1);
        assert_eq!(
            module.opener.calls(),
            vec![RecordedCall {
                context_id: 7,
                name: "test-database-name".to_owned(),
                policy: MigrationPolicy::DestructiveDropAllTables,
            }]
        );
    }

    #[test]
    fn singleton_provider_returns_same_instance_and_opens_once() {
        let module = module_with("test-database-name");
        let first_context = FakeContext { id: 1 };
        let second_context = FakeContext { id: 2 };

        let first = module
            .provide_app_database(&first_context)
            .expect("fake opener must succeed");
        let second = module
            .provide_app_database(&second_context)
            .expect("cached database must be returned");

        assert!(
            std::ptr::eq(first, second),
            "singleton must be one instance"
        );
        assert_eq!(module.opener.calls().len(), 1, "opener must run once");
        assert_eq!(module.opener.calls()[0].context_id, 1);
    }

    #[test]
    fn opener_error_propagates_and_is_not_cached() {
        let module = DatabaseModule::new(
            FakeOpener {
                calls: Mutex::new(Vec::new()),
                fail_first_call: true,
                panic_first_call: false,
            },
            DatabaseConfig::new("test-database-name"),
        );
        let context = FakeContext { id: 3 };

        let error = module
            .provide_app_database(&context)
            .expect_err("first open must fail");
        assert_eq!(error.to_string(), "fake open failed");

        let database = module
            .provide_app_database(&context)
            .expect("retry after failure must open the database");
        assert_eq!(database.id, 2);
        assert_eq!(module.opener.calls().len(), 2);
    }

    #[test]
    fn opener_panic_does_not_poison_later_open_attempts() {
        let module = DatabaseModule::new(
            FakeOpener {
                calls: Mutex::new(Vec::new()),
                fail_first_call: false,
                panic_first_call: true,
            },
            DatabaseConfig::new("test-database-name"),
        );
        let context = FakeContext { id: 9 };

        let first = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            module.provide_app_database(&context)
        }));
        assert!(first.is_err(), "first open must panic");

        let database = module
            .provide_app_database(&context)
            .expect("retry after a panicking opener must open the database");
        assert_eq!(database.id, 2);
    }

    #[test]
    fn provide_usage_dao_delegates_to_given_database() {
        let module = module_with("test-database-name");
        let first = FakeDatabase { id: 10 };
        let second = FakeDatabase { id: 20 };

        assert_eq!(module.provide_usage_dao(&first).database_id, 10);
        assert_eq!(module.provide_usage_dao(&second).database_id, 20);
    }

    #[test]
    fn empty_and_whitespace_names_pass_through_without_validation() {
        for name in ["", "  spaced-name  "] {
            let module = module_with(name);
            assert_eq!(module.config().name(), name, "input {name:?}");

            let context = FakeContext { id: 5 };
            module
                .provide_app_database(&context)
                .expect("no config validation may reject the name here");

            assert_eq!(module.opener.calls()[0].name, name, "input {name:?}");
        }
    }
}
