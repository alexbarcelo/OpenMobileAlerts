package io.github.alexbarcelo.openmobilealerts.alerts

import androidx.room.TypeConverter
import io.github.alexbarcelo.openmobilealerts.protocol.AlertStatus
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

class Converters {
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())

    @TypeConverter
    fun mapToString(value: Map<String, String>): String = Json.encodeToString(mapSerializer, value)

    @TypeConverter
    fun stringToMap(value: String): Map<String, String> =
        runCatching { Json.decodeFromString(mapSerializer, value) }.getOrDefault(emptyMap())

    @TypeConverter
    fun statusToString(value: AlertStatus): String = value.wire

    @TypeConverter
    fun stringToStatus(value: String): AlertStatus = AlertStatus.fromWire(value) ?: AlertStatus.RESOLVED
}
