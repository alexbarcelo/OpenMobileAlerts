package io.github.alexbarcelo.openmobilealerts.alerts

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.DeleteColumn
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.AutoMigrationSpec
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ProfileEntity::class, ProfileStateEntity::class, AlertEntity::class],
    version = 4,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2, spec = OmaDatabase.Migration1To2::class),
        // v3: profile_state.bridgeLeaseExpiresAt (nullable, no spec needed).
        AutoMigration(from = 2, to = 3),
        // v4 (0.3.0): bridge check replaces the heartbeat dead man's switch; alerts.generatorUrl.
        AutoMigration(from = 3, to = 4, spec = OmaDatabase.Migration3To4::class),
    ],
)
@TypeConverters(Converters::class)
abstract class OmaDatabase : RoomDatabase() {
    abstract fun alertDao(): AlertDao

    abstract fun profileDao(): ProfileDao

    /** v2: Watchdog state moved out of the heartbeat state into its own columns. */
    class Migration1To2 : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "UPDATE profile_state SET heartbeatState = 'OK', watchdogState = 'NOT_REPORTING' " +
                    "WHERE heartbeatState = 'NOT_REPORTING'",
            )
        }
    }

    /**
     * v4: the grace factor and the periodic-heartbeat state are gone. New columns get their defaults,
     * so every profile starts with a check due ([CheckState.NEVER], `nextCheckAt` null).
     */
    @DeleteColumn.Entries(
        DeleteColumn(tableName = "profiles", columnName = "heartbeatGrace"),
        DeleteColumn(tableName = "profile_state", columnName = "heartbeatState"),
        DeleteColumn(tableName = "profile_state", columnName = "heartbeatIntervalSeconds"),
    )
    class Migration3To4 : AutoMigrationSpec

    companion object {
        fun create(context: Context): OmaDatabase =
            Room.databaseBuilder(context, OmaDatabase::class.java, "openmobilealerts.db").build()
    }
}

/** Runs a block atomically. Abstracted so repositories can be tested without Room. */
interface TransactionRunner {
    suspend fun <R> run(block: suspend () -> R): R
}

class RoomTransactionRunner(private val db: OmaDatabase) : TransactionRunner {
    override suspend fun <R> run(block: suspend () -> R): R = db.withTransaction { block() }
}
