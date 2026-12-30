package app.resound.location
import org.junit.Test
import org.junit.Assert.*
class FenceTest {
    @Test fun entryAndExit() {
        val initial = FenceState(enabled=true,enter=30,exit=60)
        val waiting = initial.afterFix(true,29999)
        assertTrue(waiting.blocked)
        assertFalse(waiting.paused)
        val inside = waiting.afterFix(true,30000)
        assertTrue(inside.paused)
        assertTrue(inside.afterFix(false,59999).paused)
        val outside = inside.afterFix(false,60000)
        assertFalse(outside.paused)
        assertTrue(outside.blocked)
    }
    @Test fun conservativeBoundary() {
        assertTrue(boundary(220.0,25f,200,false))
        assertTrue(boundary(255.0,25f,200,true))
        assertFalse(boundary(270.0,25f,200,true))
        val s = FenceState(enabled = true)
        assertTrue(s.blocked && s.paused)
        assertFalse(s.copy(stop=false).paused)
        assertTrue(s.copy(enabled=false,locked=true).blocked)
        assertFalse(FenceState().blocked)
    }
}
