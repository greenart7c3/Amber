package com.greenart7c3.nostrsigner.ui

import com.greenart7c3.nostrsigner.commonsui.Res
import com.greenart7c3.nostrsigner.commonsui.applications
import com.greenart7c3.nostrsigner.commonsui.getStringBlocking
import com.greenart7c3.nostrsigner.ui.components.backButtonTitle
import com.greenart7c3.nostrsigner.ui.navigation.Route
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScreenViewModelTest {
    @Test
    fun `isStaticRoute accepts static routes and rejects parameterized routes`() {
        assertTrue(isStaticRoute(Route.Settings.route))
        assertTrue(isStaticRoute(Route.Applications.route))
        assertFalse(isStaticRoute("EditConfiguration/app-key-123"))
        assertFalse(isStaticRoute(Route.EditConfiguration.route))
    }

    @Test
    fun `startRoute falls back to Applications for parameterized pending routes`() {
        assertEquals(Route.Settings.route, startRoute(isExternalRequest = false, pendingRoute = Route.Settings.route, hasRequests = false))
        assertEquals(Route.Applications.route, startRoute(isExternalRequest = false, pendingRoute = "EditConfiguration/app-key-123", hasRequests = false))
        assertEquals(Route.IncomingRequest.route, startRoute(isExternalRequest = true, pendingRoute = Route.Settings.route, hasRequests = false))
        assertEquals(Route.IncomingRequest.route, startRoute(isExternalRequest = false, pendingRoute = null, hasRequests = true))
    }

    @Test
    fun `backButtonTitle resolves previous route title and ignores duplicate current route`() {
        mockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
        try {
            every { getStringBlocking(Res.string.applications) } returns "Applications"
            assertEquals("Applications", backButtonTitle(Route.EditConfiguration.route, Route.Applications.route))
            assertEquals("", backButtonTitle(Route.EditConfiguration.route, Route.EditConfiguration.route))
            assertEquals("", backButtonTitle(Route.EditConfiguration.route, null))
        } finally {
            unmockkStatic("com.greenart7c3.nostrsigner.commonsui.StringsKt")
        }
    }
}
