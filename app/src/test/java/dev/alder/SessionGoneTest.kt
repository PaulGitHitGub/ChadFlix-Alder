package dev.alder

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

// Only Stremio's own "session does not exist" answer (error code 1) may sign a profile out.
class SessionGoneTest {
    private fun answerError(body: String): Throwable = runCatching { Stremio.result(body) }.exceptionOrNull()!!

    @Test fun onlyErrorCodeOneSignsOut() {
        val gone = answerError("""{"error":{"code":1,"message":"Session does not exist"}}""")
        assertEquals(Failure.SIGN_IN, failureOf(gone))
        assertEquals("Session does not exist", gone.message)
    }

    @Test fun networkAndOtherErrorsNeverSignOut() {
        assertNotEquals(Failure.SIGN_IN, failureOf(HttpError(401)))
        assertNotEquals(Failure.SIGN_IN, failureOf(HttpError(500)))
        assertNotEquals(Failure.SIGN_IN, failureOf(SocketTimeoutException("timeout")))
        assertNotEquals(Failure.SIGN_IN, failureOf(answerError("""{"error":{"message":"no code"}}""")))
        assertNotEquals(Failure.SIGN_IN, failureOf(answerError("""{"error":{"code":2,"message":"other"}}""")))
        val notJson = answerError("<html>not json</html>")
        assertTrue(notJson is JSONException)
        assertNotEquals(Failure.SIGN_IN, failureOf(notJson))
    }
}
