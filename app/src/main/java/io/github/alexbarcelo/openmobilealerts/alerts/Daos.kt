package io.github.alexbarcelo.openmobilealerts.alerts

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AlertDao {
    @Query("SELECT * FROM alerts WHERE profileId = :profileId AND fingerprint = :fingerprint")
    suspend fun get(profileId: String, fingerprint: String): AlertEntity?

    @Upsert
    suspend fun upsert(alert: AlertEntity)

    @Query("SELECT * FROM alerts WHERE profileId = :profileId AND status = 'firing'")
    suspend fun firing(profileId: String): List<AlertEntity>

    @Query("SELECT * FROM alerts ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<AlertEntity>>

    @Query("SELECT * FROM alerts WHERE profileId = :profileId AND fingerprint = :fingerprint")
    fun observe(profileId: String, fingerprint: String): Flow<AlertEntity?>

    @Query("DELETE FROM alerts WHERE status = 'resolved' AND updatedAt < :cutoff")
    suspend fun deleteResolvedBefore(cutoff: Long): Int
}

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY createdAt")
    fun observeAll(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles ORDER BY createdAt")
    suspend fun getAll(): List<ProfileEntity>

    @Query("SELECT * FROM profiles WHERE id = :id")
    suspend fun get(id: String): ProfileEntity?

    @Upsert
    suspend fun upsert(profile: ProfileEntity)

    @Delete
    suspend fun delete(profile: ProfileEntity)

    @Query("SELECT * FROM profile_state WHERE profileId = :profileId")
    suspend fun getState(profileId: String): ProfileStateEntity?

    @Query("SELECT * FROM profile_state")
    suspend fun getAllStates(): List<ProfileStateEntity>

    @Query("SELECT * FROM profile_state")
    fun observeStates(): Flow<List<ProfileStateEntity>>

    @Upsert
    suspend fun upsertState(state: ProfileStateEntity)
}
