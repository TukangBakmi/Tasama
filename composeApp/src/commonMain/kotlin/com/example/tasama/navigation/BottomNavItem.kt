package com.example.tasama.navigation

sealed class BottomNavItem(
    val title: String,
    val emoji: String
) {
    data object Home : BottomNavItem("Home", "⌂")
    data object Transactions : BottomNavItem("Transactions", "↕")
    data object Savings : BottomNavItem("Savings", "$")
    data object Assistant : BottomNavItem("AI Assistant", "✦")
    data object Profile : BottomNavItem("Profile", "○")
}
