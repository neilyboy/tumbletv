package tv.vanilla.live

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class GameSelectionTest {
    @Test fun lateLookupCannotStealFocusOrOpenAnOldStream() = runBlocking {
        val pending = mutableListOf<String?>()
        val played = mutableListOf<String>()
        val control = GameSelection { pending.add(it) }
        val slow = CompletableDeferred<String>()
        val newer = CompletableDeferred<String>()
        control.start(this, "First", { withContext(NonCancellable) { slow.await() } }) { played.add(it) }
        yield()
        control.start(this, "Second", { newer.await() }) { played.add(it) }
        slow.complete("old")
        yield()
        assertEquals("Second", pending.last())
        newer.complete("new")
        yield()
        assertEquals(listOf("new"), played)
        assertNull(pending.last())
        assertFalse(control.cancel())
    }

    @Test fun backConsumesOnlyThePendingActionEvenIfNoMatchWouldOpenAPicker() = runBlocking {
        var label: String? = null
        val control = GameSelection { label = it }
        val wait = CompletableDeferred<String>()
        control.start(this, "First", { withContext(NonCancellable) { wait.await() } }) { fail("late picker") }
        yield()
        assertTrue(control.cancel())
        assertFalse(control.cancel())
        wait.complete("empty")
        yield()
        assertNull(label)
    }

    @Test fun stoppingOwnerClearsStatusAndImmediateResultIsDeliveredOnce() = runBlocking {
        val pending = mutableListOf<String?>()
        val control = GameSelection { pending.add(it) }
        val owner = CoroutineScope(coroutineContext + Job())
        control.start(owner, "Cancelled", { awaitCancellation() }) { fail() }
        owner.cancel()
        owner.coroutineContext[Job]!!.join()
        assertNull(pending.last())
        control.start(this, "Ready", { "Play" }) { pending.add(it) }
        yield()
        assertEquals(listOf("Cancelled", null, "Ready", null, "Play"), pending)
    }
}
