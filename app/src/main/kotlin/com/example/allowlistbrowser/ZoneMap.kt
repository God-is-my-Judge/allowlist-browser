package com.example.allowlistbrowser

import java.io.DataInputStream
import java.io.InputStream
import java.time.ZoneId
import kotlin.math.cos

/** Read the run-length encoded rows produced by tools/build-zone-map.py. No geocoder or network. */
internal class ZoneMap(input: InputStream) {
    private val data = DataInputStream(input.buffered())
    private val scale = data.readUnsignedShort()
    private val zones = List(data.readUnsignedShort()) { data.readUTF() }
    private val rows = Array(180 * scale) {
        ShortArray(data.readUnsignedShort() * 2) { data.readShort() }
    }

    /** Keep the previous zone if the accuracy box touches a boundary, open water, or unknown data. */
    fun lookup(lat: Double, lon: Double, accuracy: Float): ZoneId? {
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || accuracy !in 0f..50_000f) return null
        val dy = accuracy.coerceAtLeast(2_000f) / 110_000.0
        val dx = dy / cos(Math.toRadians(lat)).coerceAtLeast(0.01)
        if (lon - dx < -180 || lon + dx >= 180 || lat + dy > 90 || lat - dy <= -90) return null
        val left = ((180 + lon - dx) * scale).toInt()
        val right = ((180 + lon + dx) * scale).toInt()
        var found = 0
        for (y in ((90 - lat - dy) * scale).toInt()..((90 - lat + dy) * scale).toInt()) {
            val row = rows[y]
            val index = (row.indices step 2).first { row[it] > left }
            if (row[index] <= right) return null
            val id = row[index + 1].toInt()
            if (id == 0 || found != 0 && id != found) return null
            found = id
        }
        return runCatching { ZoneId.of(zones[found]) }.getOrNull()
    }
}
