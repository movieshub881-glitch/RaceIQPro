package com.raceiq.pro.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.raceiq.pro.engine.EngineSnapshot
import com.raceiq.pro.engine.RoundHistoryEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.raceIQDataStore: DataStore<Preferences> by preferencesDataStore(name = "raceiq_pro_prefs")

data class PersistedEngineData(
    val snapshot: EngineSnapshot = EngineSnapshot(),
    val history: List<RoundHistoryEntry> = emptyList()
)

interface EngineStorage {
    val dataFlow: Flow<PersistedEngineData>
    suspend fun save(snapshot: EngineSnapshot, history: List<RoundHistoryEntry>)
}

class EnginePreferencesRepository(private val context: Context) : EngineStorage {

    private val keySnapshot = stringPreferencesKey("engine_snapshot_v1")
    private val keyHistory = stringPreferencesKey("round_history_v1")

    override val dataFlow: Flow<PersistedEngineData> = context.raceIQDataStore.data.map { prefs ->
        PersistedEngineData(
            snapshot = EngineStateCodec.decodeSnapshot(prefs[keySnapshot]),
            history = EngineStateCodec.decodeHistory(prefs[keyHistory])
        )
    }

    override suspend fun save(snapshot: EngineSnapshot, history: List<RoundHistoryEntry>) {
        val cappedHistory = history.take(MAX_HISTORY_ITEMS)
        context.raceIQDataStore.edit { prefs ->
            prefs[keySnapshot] = EngineStateCodec.encodeSnapshot(snapshot)
            prefs[keyHistory] = EngineStateCodec.encodeHistory(cappedHistory)
        }
    }

    companion object {
        const val MAX_HISTORY_ITEMS = 100
    }
}
