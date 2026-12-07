package com.example.tasama.presentation.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.tasama.domain.model.Activity
import com.example.tasama.domain.model.ActivityCategory
import com.example.tasama.domain.repository.ActivityRepository
import com.example.tasama.domain.repository.AuthRepository
import com.example.tasama.domain.repository.SavingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

data class NotificationsUiState(
    val savingsActivities: List<Activity> = emptyList(),
    val hasUnreadSavings: Boolean = false,
    val selectedTab: Int = 0,
    val currentUserId: String? = null
)

class NotificationsViewModel(
    private val activityRepository: ActivityRepository,
    private val authRepository: AuthRepository,
    private val savingsRepository: SavingsRepository
) : ViewModel() {
    val uiState: StateFlow<NotificationsUiState> = combine(
        activityRepository.getActivities(ActivityCategory.SAVINGS),
        authRepository.userId
    ) { activities, uid ->
        val filtered = activities.filter {
            it.type in SAVINGS_NOTIFICATION_TYPES && uid != null && it.userId != uid
        }
        NotificationsUiState(
            savingsActivities = filtered,
            hasUnreadSavings = filtered.any { it.isUnreadFor(uid) },
            selectedTab = 0,
            currentUserId = uid
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NotificationsUiState())

    companion object {
        val SAVINGS_NOTIFICATION_TYPES = setOf(
            "INVITATION_SENT",
            "MEMBER_JOINED",
            "INVITATION_ACCEPTED",
            "MEMBER_REMOVED",
            "MEMBER_LEFT",
            "OWNERSHIP_TRANSFERRED",
            "SPACE_CREATED",
            "SPACE_UPDATED",
            "SPACE_DELETED"
        )
    }

    fun markAllAsReadForCategory(category: ActivityCategory) {
        if (category != ActivityCategory.SAVINGS) return
        viewModelScope.launch { activityRepository.markAllAsRead(ActivityCategory.SAVINGS) }
    }

    fun onActivityClicked(activity: Activity, onNavigate: (String) -> Unit) {
        viewModelScope.launch {
            val currentUid = authRepository.getCurrentUserId() ?: return@launch
            activityRepository.markAsRead(listOf(activity.id))

            val spaceId = activity.metadata["spaceId"] ?: return@launch
            if (activity.type == "INVITATION_SENT" && activity.affectedUserId == currentUid) {
                try {
                    val invitations = savingsRepository.getMyInvitations().first()
                    if (invitations.any { it.spaceId == spaceId }) {
                        onNavigate("tabs/savings")
                        return@launch
                    }
                } catch (_: Exception) {
                    // Continue to the membership check below.
                }
            }

            try {
                val space = savingsRepository.getSavingsSpace(spaceId).first()
                if (space != null && space.memberIds.contains(currentUid)) {
                    onNavigate("savings_detail/$spaceId")
                }
            } catch (_: Exception) {
                // The notification remains read if its space is no longer available.
            }
        }
    }
}
