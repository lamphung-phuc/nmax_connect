package com.lampp.nmaxconnect.core.gmaps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavListenerUsersTest {
    @Test
    fun `single holder leaving clears listener`() {
        val users = NavListenerUsers()
        val nav = Any()
        users.register(nav)
        assertTrue(users.unregister(nav))
    }

    @Test
    fun `closing session keeps listener alive while navigating stays bound`() {
        val users = NavListenerUsers()
        val nav = Any()
        val session = Any()
        users.register(nav)
        users.register(session)

        assertFalse(users.unregister(session))
        assertTrue(users.unregister(nav))
    }

    @Test
    fun `closing navigating keeps listener alive while session stays bound`() {
        val users = NavListenerUsers()
        val nav = Any()
        val session = Any()
        users.register(nav)
        users.register(session)

        assertFalse(users.unregister(nav))
        assertTrue(users.unregister(session))
    }

    @Test
    fun `re-registering the same holder across rebind does not leak count`() {
        val users = NavListenerUsers()
        val nav = Any()
        users.register(nav)
        users.register(nav)

        assertTrue(users.unregister(nav))
    }

    @Test
    fun `unregistering a holder that never registered does not clear listener`() {
        val users = NavListenerUsers()
        val active = Any()
        val failed = Any()

        assertFalse(users.unregister(failed))
        users.register(active)
        assertFalse(users.unregister(failed))
        assertTrue(users.unregister(active))
        assertFalse(users.unregister(active))
    }
}
