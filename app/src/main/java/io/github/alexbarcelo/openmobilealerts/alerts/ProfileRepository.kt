package io.github.alexbarcelo.openmobilealerts.alerts

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** A profile together with its runtime state. */
data class ProfileWithState(val profile: ProfileEntity, val state: ProfileStateEntity)

class ProfileRepository(
    private val dao: ProfileDao,
    private val tx: TransactionRunner,
) {
    fun observeProfiles(): Flow<List<ProfileEntity>> = dao.observeAll()

    fun observeWithState(): Flow<List<ProfileWithState>> =
        combine(dao.observeAll(), dao.observeStates()) { profiles, states ->
            val byId = states.associateBy { it.profileId }
            profiles.map { ProfileWithState(it, byId[it.id] ?: ProfileStateEntity(it.id)) }
        }

    suspend fun getAll(): List<ProfileEntity> = dao.getAll()

    suspend fun get(id: String): ProfileEntity? = dao.get(id)

    suspend fun getState(id: String): ProfileStateEntity = dao.getState(id) ?: ProfileStateEntity(id)

    suspend fun getAllWithState(): List<ProfileWithState> {
        val states = dao.getAllStates().associateBy { it.profileId }
        return dao.getAll().map { ProfileWithState(it, states[it.id] ?: ProfileStateEntity(it.id)) }
    }

    suspend fun save(profile: ProfileEntity) = tx.run {
        dao.upsert(profile)
        if (dao.getState(profile.id) == null) dao.upsertState(ProfileStateEntity(profile.id))
    }

    suspend fun delete(profile: ProfileEntity) = dao.delete(profile)

    /** Atomically updates the state of a profile. Returns the new state, or null if the profile is gone. */
    suspend fun updateState(id: String, transform: (ProfileStateEntity) -> ProfileStateEntity): ProfileStateEntity? =
        tx.run {
            if (dao.get(id) == null) return@run null
            val updated = transform(dao.getState(id) ?: ProfileStateEntity(id))
            dao.upsertState(updated)
            updated
        }
}
