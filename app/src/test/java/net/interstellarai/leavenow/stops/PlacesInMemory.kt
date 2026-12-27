package net.interstellarai.leavenow.stops

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class PlacesInMemory(vararg places: SavedPlace) : SavedPlaceDao {
    private val stored = MutableStateFlow(places.associateBy { it.id })

    override fun observeAll(): Flow<List<SavedPlace>> = stored.map { it.values.toList() }
    override suspend fun all() = stored.value.values.toList()
    override suspend fun put(place: SavedPlace) = stored.update { it + (place.id to place) }
    override suspend fun remove(id: String) = stored.update { it - id }
}
