package com.n4r.earpilot.transport

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveSessionSlotTest {
    @Test
    fun `stale failure cannot clear replacement session`() {
        val slot = ActiveSessionSlot<Any>()
        val stale = Any()
        val replacement = Any()

        slot.replace(stale)
        slot.replace(replacement)

        assertFalse(slot.clearIfCurrent(stale))
        assertSame(replacement, slot.current())
    }

    @Test
    fun `current failure clears exactly its own session`() {
        val slot = ActiveSessionSlot<Any>()
        val current = Any()
        slot.replace(current)

        assertTrue(slot.clearIfCurrent(current))
        assertNull(slot.current())
    }

    @Test
    fun `replace returns the session that lost ownership`() {
        val slot = ActiveSessionSlot<Any>()
        val first = Any()
        val second = Any()

        assertNull(slot.replace(first))
        assertSame(first, slot.replace(second))
        assertTrue(slot.isCurrent(second))
    }
}
