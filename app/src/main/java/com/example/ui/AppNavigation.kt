package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
sealed interface AppRoute {
    @Serializable
    data object Home : AppRoute

    @Serializable
    data object HardwareSettings : AppRoute

    @Serializable
    data object Licenses : AppRoute
}

@Stable
class AppNavigationController(
    initialBackStack: List<AppRoute> = listOf(AppRoute.Home)
) {
    var backStack by mutableStateOf(normalizeStack(initialBackStack))
        private set

    val currentRoute: AppRoute
        get() = backStack.lastOrNull() ?: AppRoute.Home

    val canNavigateBack: Boolean
        get() = backStack.size > 1

    fun navigateTo(route: AppRoute) {
        if (route == AppRoute.Home) {
            backStack = listOf(AppRoute.Home)
            return
        }
        if (backStack.lastOrNull() != route) {
            backStack = backStack + route
        }
    }

    fun popBack(): Boolean {
        if (backStack.size <= 1) return false
        backStack = backStack.dropLast(1)
        return true
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        private fun normalizeStack(stack: List<AppRoute>): List<AppRoute> {
            return if (stack.isEmpty() || stack.first() != AppRoute.Home) {
                listOf(AppRoute.Home) + stack.filter { it != AppRoute.Home }
            } else {
                stack
            }
        }

        val Saver: Saver<AppNavigationController, String> = Saver(
            save = { controller ->
                runCatching { json.encodeToString(controller.backStack) }.getOrDefault("[]")
            },
            restore = { encoded ->
                val restored = runCatching {
                    json.decodeFromString<List<AppRoute>>(encoded)
                }.getOrDefault(listOf(AppRoute.Home))
                AppNavigationController(restored)
            }
        )
    }
}

@Composable
fun rememberAppNavigation(): AppNavigationController {
    return rememberSaveable(saver = AppNavigationController.Saver) {
        AppNavigationController()
    }
}
