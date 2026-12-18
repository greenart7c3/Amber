package com.greenart7c3.nostrsigner.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalRouteTest {
    @Test
    fun amberOwnNotificationRoutesAreAllowed() {
        assertEquals(Route.IncomingRequest.route, externalRoute(Route.IncomingRequest.route))
        assertEquals(Route.UpdateSettings.route, externalRoute(Route.UpdateSettings.route))
        assertEquals(Route.Activities.route, externalRoute(Route.Activities.route))
        assertEquals(Route.Applications.route, externalRoute(Route.Applications.route))
    }

    @Test
    fun theLauncherShortcutRouteIsAllowed() {
        assertEquals(Route.NewApplication.route, externalRoute(Route.NewApplication.route))
    }

    @Test
    fun anyOtherRouteIsIgnored() {
        listOf(
            "QrCode/nsec1attackerchosencontent",
            "NewNsecBunkerCreated/attacker",
            Route.Settings.route,
            Route.AccountBackup.route,
            "",
            null,
        ).forEach { assertNull(it, externalRoute(it)) }
    }
}
