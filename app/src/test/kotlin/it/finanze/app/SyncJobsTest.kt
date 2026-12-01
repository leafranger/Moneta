package it.finanze.app

import it.finanze.app.sync.SyncJobs
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Prima di chiudere il database bisogna aspettare che la sync in corso sia davvero finita
class SyncJobsTest {

    @Test
    fun stopAspettaLaFineDellaSync() = runTest {
        val jobs = SyncJobs(backgroundScope)
        var finita = false
        jobs.launch {
            try {
                awaitCancellation()
            } finally {
                finita = true
            }
        }
        yield()
        assertFalse(finita)
        jobs.stopAndJoin()
        assertTrue("la sync deve essere terminata prima che stop ritorni", finita)
    }

    @Test
    fun dopoStopNonParteNulla() = runTest {
        val jobs = SyncJobs(backgroundScope)
        jobs.stopAndJoin()
        var partita = false
        jobs.launch { partita = true }
        yield()
        assertFalse(partita)
        jobs.resume()
        jobs.launch { partita = true }
        yield()
        assertTrue(partita)
    }
}
