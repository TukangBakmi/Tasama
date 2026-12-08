package com.example.tasama.data.repository

import com.example.tasama.domain.model.PublicUser
import com.example.tasama.domain.model.User
import com.example.tasama.domain.repository.*
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.auth.auth
import dev.gitlive.firebase.firestore.firestore
import dev.gitlive.firebase.storage.storage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class FirebaseAuthRepository(
    private val chatRepository: Lazy<ChatRepository>,
    private val savingsRepository: Lazy<SavingsRepository>,
    private val transactionRepository: Lazy<TransactionRepository>,
    private val presenceRepository: Lazy<PresenceRepository>,
    private val aiChatRepository: Lazy<AIChatRepository>
) : AuthRepository {
    private val auth = Firebase.auth
    private val firestore = Firebase.firestore
    private val repositoryScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var _sessionScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    override val sessionScope: CoroutineScope get() = _sessionScope
    val applicationScope: CoroutineScope get() = repositoryScope

    private val _userId = MutableStateFlow<String?>(null)
    private val _isLoggingOut = MutableStateFlow(false)
    private val _isInitialized = MutableStateFlow(false)
    override val isLoggingOut = _isLoggingOut.asStateFlow()

    override val userId: Flow<String?> = _isInitialized
        .filter { it }
        .flatMapLatest {
            combine(_userId, _isLoggingOut) { uid, loggingOut ->
                if (loggingOut) null else uid
            }
        }.distinctUntilChanged()

    init {
        repositoryScope.launch {
            auth.authStateChanged.collect { user ->
                println("DEBUG: [AUTH] AuthState changed: ${user?.uid}")
                _userId.value = user?.uid
                if (user != null && !user.isAnonymous) {
                    runCatching { ensurePublicProfile(user.uid) }
                }
                if (!_isInitialized.value) {
                    _isInitialized.value = true
                }
            }
        }
    }

    override suspend fun signInAnonymously() {
        try {
            if (auth.currentUser == null) {
                auth.signInAnonymously()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun getCurrentUserId(): String? {
        return auth.currentUser?.uid
    }

    override suspend fun signUp(email: String, password: String, name: String) {
        val result = auth.createUserWithEmailAndPassword(email, password)
        val user = result.user
        if (user != null) {
            val shortId = generateShortId()
            val userData = User(
                id = user.uid,
                shortId = shortId,
                email = email,
                name = name
            )
            firestore.collection("users").document(user.uid).set(userData)
            ensurePublicProfile(user.uid)
        }
    }

    private fun generateShortId(): String {
        return (1..12).map { (0..9).random() }.joinToString("")
    }

    override suspend fun signIn(email: String, password: String) {
        auth.signInWithEmailAndPassword(email, password)
        getCurrentUserId()?.let { ensurePublicProfile(it) }
    }

    override suspend fun signInWithGoogle(idToken: String) {
        println("[GOOGLE] FirebaseAuthRepository.signInWithGoogle called")
        try {
            val credential = dev.gitlive.firebase.auth.GoogleAuthProvider.credential(idToken, null)
            val result = auth.signInWithCredential(credential)
            val user = result.user
            println("[GOOGLE] Firebase signInWithCredential successful. User UID: ${user?.uid}")
            if (user != null) {
                val doc = firestore.collection("users").document(user.uid).get()
                if (!doc.exists) {
                    println("[GOOGLE] Creating new user document in Firestore")
                    val userData = User(
                        id = user.uid,
                        shortId = generateShortId(),
                        email = user.email ?: "",
                        name = user.displayName ?: "User"
                    )
                    firestore.collection("users").document(user.uid).set(userData)
                }
                ensurePublicProfile(user.uid)
            }
        } catch (e: Exception) {
            println("[GOOGLE] Firebase signInWithCredential failed: ${e.message}")
            throw e
        }
    }

    override suspend fun cleanupRepositories() {
        presenceRepository.value.cleanup()
        chatRepository.value.cleanup()
        savingsRepository.value.cleanup()
        transactionRepository.value.cleanup()
        aiChatRepository.value.cleanup()
    }

    override suspend fun signOut() {
        println("DEBUG: [SESSION] Logout started")
        _isLoggingOut.value = true
        val uid = auth.currentUser?.uid
        if (uid != null) {
            try {
                println("DEBUG: [SESSION] Updating FCM token to null for $uid")
                updateFcmToken(uid, null)
            } catch (e: Exception) {
                println("DEBUG: [SESSION] Failed to update FCM token: ${e.message}")
            }
        }

        // 1. Cancel all user-scoped collectors by cancelling the session scope
        println("DEBUG: [SESSION] Cancelling Firestore listeners (via sessionScope)")
        _sessionScope.cancel()
        
        // 2. Coordinate cleanup of all repositories (RTDB, Presence, etc.)
        println("DEBUG: [SESSION] Calling cleanupRepositories()")
        cleanupRepositories()
        
        // 3. Create a new session scope for the next user
        _sessionScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        
        // 4. Manually emit null to signal any remaining observers to stop
        println("DEBUG: [SESSION] Emitting null to userId flow")
        _userId.value = null

        // 5. Delay to ensure all listeners are removed and flows are cancelled
        println("DEBUG: [SESSION] Delaying to allow async cleanup and listener removal")
        kotlinx.coroutines.delay(500)
        println("DEBUG: [SESSION] Firestore listeners cancelled")

        // 6. Actual Firebase signOut
        try {
            println("DEBUG: [SESSION] Signing out Firebase Auth")
            auth.signOut()
            println("DEBUG: [SESSION] Sign out completed")
        } catch (e: Exception) {
            println("DEBUG: [SESSION] Firebase auth.signOut() failed: ${e.message}")
        } finally {
            _isLoggingOut.value = false
        }
    }

    override suspend fun sendPasswordResetEmail(email: String) {
        auth.sendPasswordResetEmail(email)
    }

    override suspend fun getUserName(uid: String): String? = getUser(uid)?.name

    override suspend fun getUserShortId(uid: String): String? {
        return try {
            val user = getUser(uid) ?: return null
            if (user.shortId.isNotBlank()) return user.shortId
            if (uid != getCurrentUserId()) return null
            val newShortId = generateShortId()
            firestore.collection("users").document(uid).updateFields { "shortId" to newShortId }
            ensurePublicProfile(uid)
            newShortId
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun getUserIdFromShortId(shortId: String): String? {
        return try {
            val query = firestore.collection("users_public")
                .where { "shortId" equalTo shortId }
                .get()
            query.documents.firstOrNull()?.data<PublicUser>()?.id
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun getUserIdByName(name: String): String? {
        return try {
            val query = firestore.collection("users_public")
                .where { "name" equalTo name }
                .get()
            query.documents.firstOrNull()?.data<PublicUser>()?.id
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun updateFcmToken(uid: String, token: String?) {
        try {
            firestore.collection("users")
                .document(uid)
                .updateFields {
                    "fcmToken" to token
                }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override suspend fun isGuest(): Boolean {
        return auth.currentUser?.isAnonymous ?: false
    }

    override suspend fun getUser(uid: String): User? {
        return try {
            if (uid == getCurrentUserId()) {
                firestore.collection("users").document(uid).get().data<User>()
            } else {
                firestore.collection("users_public").document(uid).get().data<PublicUser>().toUser()
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun getUserFlow(uid: String): Flow<User?> {
        val profileFlow = if (uid == getCurrentUserId()) {
            firestore.collection("users").document(uid).snapshots.map { snapshot ->
                runCatching { snapshot.data<User>() }.getOrNull()
            }
        } else {
            firestore.collection("users_public").document(uid).snapshots.map { snapshot ->
                runCatching { snapshot.data<PublicUser>().toUser() }.getOrNull()
            }
        }
        return profileFlow.catch { e ->
            if (e.message?.contains("permission", ignoreCase = true) == true) {
                println("DEBUG: [AUTH] getUserFlow: Permission denied for $uid")
            } else {
                println("ERROR: [AUTH] getUserFlow error for $uid: ${e.message}")
            }
            emit(null)
        }
    }

    private suspend fun ensurePublicProfile(uid: String) {
        val user = firestore.collection("users").document(uid).get().data<User>()
        firestore.collection("users_public").document(uid).set(
            PublicUser(
                id = user.id,
                shortId = user.shortId,
                name = user.name,
                avatarUrl = user.avatarUrl
            )
        )
    }

    private fun PublicUser.toUser() = User(
        id = id,
        shortId = shortId,
        name = name,
        avatarUrl = avatarUrl
    )

    override suspend fun uploadProfilePicture(uid: String, bytes: ByteArray): String {
        try {
            // Using the default storage bucket from google-services.json
            val storage = Firebase.storage
            val ref = storage.reference.child("profile_pictures/${uid}.jpg")
            val data = createStorageData(bytes)
            
            println("Starting upload to: ${ref.path}")
            
            // GitLive Firebase: putData returns a Flow<UploadState>.
            // We must collect the flow to await the upload's completion.
            ref.putData(data)
            
            println("Upload completed successfully. Fetching download URL...")
            return ref.getDownloadUrl()
        } catch (e: Exception) {
            println("Firebase Storage Error: ${e.message}")
            if (e.message?.contains("404") == true) {
                println("HINT: A 404 error usually means the Storage bucket is not initialized.")
                println("Go to Firebase Console -> Storage and click 'Get Started' to initialize it.")
            }
            throw e
        }
    }

    override suspend fun updateProfilePicture(uid: String, url: String?) {
        try {
            firestore.collection("users")
                .document(uid)
                .updateFields {
                    "avatarUrl" to url
                }
            ensurePublicProfile(uid)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override suspend fun updateDisplayName(uid: String, name: String) {
        try {
            firestore.collection("users")
                .document(uid)
                .updateFields {
                    "name" to name
                }
            ensurePublicProfile(uid)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }



    override suspend fun addContact(uid: String, contactUid: String): Result<Unit> {
        return try {
            if (uid == contactUid) return Result.failure(Exception("You cannot add yourself as a contact"))
            
            val userRef = firestore.collection("users").document(uid)
            val user = userRef.get().data<User>()
            
            if (!user.contactIds.contains(contactUid)) {
                val newContacts = user.contactIds + contactUid
                userRef.updateFields {
                    "contactIds" to newContacts
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun removeContact(uid: String, contactUid: String): Result<Unit> {
        return try {
            val userRef = firestore.collection("users").document(uid)
            val user = userRef.get().data<User>()
            
            if (user.contactIds.contains(contactUid)) {
                val newContacts = user.contactIds.filter { it != contactUid }
                userRef.updateFields {
                    "contactIds" to newContacts
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }






    override suspend fun sendNotification(
        targetUid: String,
        title: String,
        body: String,
        type: String,
        senderName: String?,
        senderPhoto: String?,
        senderAvatar: String?
    ): Result<Unit> {
        return try {
            val notificationData = mutableMapOf<String, Any?>(
                "targetUid" to targetUid,
                "title" to title,
                "body" to body,
                "timestamp" to Clock.System.now().toEpochMilliseconds(),
                "read" to false,
                "type" to type
            )
            senderName?.let { notificationData["sender_name"] = it }
            senderPhoto?.let { notificationData["sender_photo"] = it }
            senderAvatar?.let { notificationData["sender_avatar"] = it }

            firestore.collection("notifications").add(notificationData)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
