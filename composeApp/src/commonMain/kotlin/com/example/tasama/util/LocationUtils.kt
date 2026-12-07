package com.example.tasama.util

import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

data class Location(val latitude: Double, val longitude: Double)

fun calculateDistance(first: Location, second: Location): Double {
    val earthRadiusMeters = 6_371_000.0
    val latitudeDelta = (second.latitude - first.latitude) * PI / 180.0
    val longitudeDelta = (second.longitude - first.longitude) * PI / 180.0
    val firstLatitude = first.latitude * PI / 180.0
    val secondLatitude = second.latitude * PI / 180.0

    val haversine = sin(latitudeDelta / 2).pow(2) +
        cos(firstLatitude) * cos(secondLatitude) * sin(longitudeDelta / 2).pow(2)
    return 2 * earthRadiusMeters * asin(sqrt(haversine.coerceIn(0.0, 1.0)))
}

fun Double.format(decimalPlaces: Int): String {
    val factor = 10.0.pow(decimalPlaces.coerceAtLeast(0))
    val rounded = (this * factor).roundToLong()
    val scale = factor.toLong().coerceAtLeast(1L)
    val whole = rounded / scale
    if (decimalPlaces <= 0) return whole.toString()

    val fraction = (rounded % scale).absoluteValue.toString().padStart(decimalPlaces, '0')
    return "$whole.$fraction"
}
