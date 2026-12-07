package com.example.tasama.domain.repository

import com.example.tasama.domain.model.User
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface AuthRepository {
    val userId: Flow<String?>
    val isLoggingOut: StateFlow<Boolean>
    val sessionScope: CoroutineScope
    suspend fun signInAnonymously()
    suspend fun signUp(email: String, password: String, name: String)
    suspend fun signIn(email: String, password: String)
    suspend fun signInWithGoogle(idToken: String)
    suspend fun signOut()
    suspend fun sendPasswordResetEmail(email: String)
    fun getCurrentUserId(): String?
    suspend fun getUserName(uid: String): String?
    suspend fun getUserShortId(uid: String): String?
    suspend fun getUserIdFromShortId(shortId: String): String?
    suspend fun getUserIdByName(name: String): String?
    suspend fun updateFcmToken(uid: String, token: String?)
    suspend fun isGuest(): Boolean
    suspend fun getUser(uid: String): User?
    fun getUserFlow(uid: String): Flow<User?>
    suspend fun uploadProfilePicture(uid: String, bytes: ByteArray): String
    suspend fun updateProfilePicture(uid: String, url: String?)
    suspend fun updateDisplayName(uid: String, name: String)
    suspend fun addContact(uid: String, contactUid: String): Result<Unit>
    suspend fun removeContact(uid: String, contactUid: String): Result<Unit>
    suspend fun cleanupRepositories()
    suspend fun sendNotification(
        targetUid: String,
        title: String,
        body: String,
        type: String,
        senderName: String? = null,
        senderPhoto: String? = null,
        senderAvatar: String? = null
    ): Result<Unit>
}
