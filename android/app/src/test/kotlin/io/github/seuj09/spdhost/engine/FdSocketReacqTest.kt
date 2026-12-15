package io.github.seuj09.spdhost.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class FdSocketReacqTest {
    @Test fun parsesValidAndRejectsMalformedReacqLines() {
        assertEquals(0x1782, FdSocketServer.parseReacqVid("REACQ vid=1782"))
        assertEquals(0x1782, FdSocketServer.parseReacqVid("REACQ vid=1782\n"))
        assertEquals(0x0abc, FdSocketServer.parseReacqVid("REACQ  vid=0AbC"))
        assertNull(FdSocketServer.parseReacqVid("REACQ"))
        assertNull(FdSocketServer.parseReacqVid("REACQ vid="))
        assertNull(FdSocketServer.parseReacqVid("REACQ vid=17820"))
        assertNull(FdSocketServer.parseReacqVid("REACQ vid=zzzz"))
        assertNull(FdSocketServer.parseReacqVid("HELLO 1"))
    }

    @Test fun dispatchesFdOnSuccessAndNoOnFailureOrException() {
        val sentFds = ArrayList<Int>()
        var nos = 0
        val logs = ArrayList<String>()

        // Success: valid vid + positive fd -> sendFd called, no 'N'
        var seenVid: Int? = null
        FdSocketServer.dispatchReacq(
            line = "REACQ vid=1782",
            onReacquire = { vid -> seenVid = vid; 77 },
            sendFd = { sentFds += it },
            sendNo = { nos++ },
            log = { logs += it },
        )
        assertEquals(0x1782, seenVid)
        assertEquals(listOf(77), sentFds)
        assertEquals(0, nos)

        // Refusal (< 0) -> 'N'
        FdSocketServer.dispatchReacq(
            line = "REACQ vid=1782",
            onReacquire = { -1 },
            sendFd = { sentFds += it },
            sendNo = { nos++ },
            log = { logs += it },
        )
        assertEquals(1, nos)

        // Callback exception -> 'N'
        FdSocketServer.dispatchReacq(
            line = "REACQ vid=1782",
            onReacquire = { throw IllegalStateException("usb busy") },
            sendFd = { sentFds += it },
            sendNo = { nos++ },
            log = { logs += it },
        )
        assertEquals(2, nos)

        // Null handler -> 'N'
        FdSocketServer.dispatchReacq(
            line = "REACQ vid=1782",
            onReacquire = null,
            sendFd = { sentFds += it },
            sendNo = { nos++ },
            log = { logs += it },
        )
        assertEquals(3, nos)

        // Malformed request -> 'N'
        FdSocketServer.dispatchReacq(
            line = "REACQ bogus",
            onReacquire = { 99 },
            sendFd = { sentFds += it },
            sendNo = { nos++ },
            log = { logs += it },
        )
        assertEquals(4, nos)

        // sendFd throws -> falls back to 'N'
        FdSocketServer.dispatchReacq(
            line = "REACQ vid=1782",
            onReacquire = { 55 },
            sendFd = { throw IOException("dup failed") },
            sendNo = { nos++ },
            log = { logs += it },
        )
        assertEquals(5, nos)
        assertEquals(listOf(77), sentFds)
    }
}
