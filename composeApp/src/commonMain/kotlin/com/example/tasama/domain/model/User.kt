package com.example.tasama.domain.model

import kotlinx.serialization.Serializable
import com.example.tasama.util.FlexibleLongSerializer

@Serializable
data class PublicUser(
    val id: String = "",
    val shortId: String = "",
    val name: String = "",
    val avatarUrl: String? = null
)

@Serializable
data class User(
    val id: String = "",
    val shortId: String = "",
    val email: String = "",
    val name: String = "",
    val avatarUrl: String? = null,
    val fcmToken: String? = null,
    val partnerId: String? = null,
    val partnerRequestFrom: String? = null, // UID of user who sent a request
    val partnerRequestTo: String? = null,   // UID of user to whom request was sent
    @Serializable(with = FlexibleLongSerializer::class)
    val anniversaryDate: Long? = null,      // Anniversary timestamp
    val latitude: Double? = null,
    val longitude: Double? = null,
    @Serializable(with = FlexibleLongSerializer::class)
    val lastLocationUpdate: Long? = null,
    val batteryLevel: Float? = null,
    val isCharging: Boolean? = null,
    val connectionType: String? = null, // "Wi-Fi", "Cellular", "Offline"
    val speed: Float? = null, // speed in m/s
    val accuracy: Float? = null, // accuracy in meters
    val contactIds: List<String> = emptyList(),
    val activeChannelId: String? = null
)
