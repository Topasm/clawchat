package com.clawchat.android.navigation

import com.clawchat.android.core.data.WorkspaceMode

/**
 * One policy for every navigation surface. Keeping route availability out of
 * the composables prevents a local-only workspace from accidentally exposing a
 * server feature through the home list, a search hit, or a deep link.
 */
internal object NavigationCapabilities {
    /**
     * The rows of the home list in the drawer, top to bottom: where work comes in, the
     * day and the calendar, the tasks, then what is being followed and set up.
     * Settings is always last.
     */
    fun homeRoutes(mode: WorkspaceMode): List<String> = when (mode) {
        WorkspaceMode.SERVER -> listOf(
            NavRoute.Inbox.route,
            NavRoute.Today.route,
            NavRoute.Calendar.route,
            NavRoute.Tasks.route,
            NavRoute.Progress.route,
            NavRoute.Sessions.route,
            NavRoute.Projects.route,
            NavRoute.Chat.route,
            NavRoute.Devices.route,
            NavRoute.Settings.route,
        )
        WorkspaceMode.LOCAL -> listOf(
            NavRoute.Today.route,
            NavRoute.Calendar.route,
            NavRoute.Tasks.route,
            NavRoute.Settings.route,
        )
        WorkspaceMode.UNCONFIGURED -> emptyList()
    }

    /**
     * The places in the floating tab bar, in the order of the daily loop: see
     * the day, work the tasks, answer what the agents ask, talk. Everything
     * else is a row of the drawer.
     */
    fun tabRoutes(mode: WorkspaceMode): List<String> = when (mode) {
        WorkspaceMode.SERVER -> listOf(
            NavRoute.Today.route,
            NavRoute.Tasks.route,
            NavRoute.Progress.route,
            NavRoute.Chat.route,
        )
        WorkspaceMode.LOCAL -> listOf(NavRoute.Today.route, NavRoute.Tasks.route)
        WorkspaceMode.UNCONFIGURED -> emptyList()
    }

    /** The tab a destination belongs to, or null where the tab bar stays away. */
    fun tabOf(mode: WorkspaceMode, route: String?): String? {
        val base = route?.substringBefore('?') ?: return null
        // The schedule is a page of the same planner as Today.
        val tab = if (base == NavRoute.Calendar.route) NavRoute.Today.route else base
        return tab.takeIf { it in tabRoutes(mode) }
    }

    /** Reached from every workspace that has a home list. */
    private val commonRoutes = listOf(
        NavRoute.Search.route,
        NavRoute.Onboarding.route,
    )

    /** Detail routes opened from attention rows or existing deep links. */
    private val serverInternalRoutes = listOf(
        NavRoute.Review.route,
        NavRoute.Runs.route,
    )

    /**
     * Pages that cover the screen from below and close by being pulled down.
     * Runs and Review stay out: pulling those lists refreshes them, and Back
     * in an open review returns to its list.
     */
    private val pullDownRoutes = setOf(
        NavRoute.Sessions.route,
        NavRoute.Search.route,
        NavRoute.Devices.route,
        NavRoute.Settings.route,
    )

    fun closesByPullDown(route: String?): Boolean = route?.substringBefore('?') in pullDownRoutes

    private val localAllowedRoutes = (homeRoutes(WorkspaceMode.LOCAL) + commonRoutes).toSet()

    private val serverAllowedRoutes =
        (homeRoutes(WorkspaceMode.SERVER) + serverInternalRoutes + commonRoutes).toSet()

    fun startRoute(mode: WorkspaceMode): String = when (mode) {
        WorkspaceMode.UNCONFIGURED -> NavRoute.Onboarding.route
        WorkspaceMode.LOCAL, WorkspaceMode.SERVER -> NavRoute.Today.route
    }

    fun canOpen(mode: WorkspaceMode, route: String): Boolean {
        val baseRoute = route.substringBefore('?')
        return when (mode) {
            WorkspaceMode.UNCONFIGURED -> baseRoute == NavRoute.Onboarding.route
            WorkspaceMode.LOCAL -> baseRoute in localAllowedRoutes
            WorkspaceMode.SERVER -> baseRoute in serverAllowedRoutes
        }
    }
}
