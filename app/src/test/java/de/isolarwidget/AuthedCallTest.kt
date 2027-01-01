package de.isolarwidget

import de.isolarwidget.data.api.ApiException
import de.isolarwidget.data.api.AuthException
import de.isolarwidget.data.api.unwrap
import de.isolarwidget.data.auth.callWithToken
import de.isolarwidget.data.auth.optionalCall
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class AuthedCallTest {
    private var refreshes = 0
    private val refresh: suspend (String) -> String = { refreshes++; "neu" }

    /** Antwort von iSolarCloud, wenn die Developer-App eine Schnittstelle nicht nutzen darf. */
    private fun denied(): Nothing {
        Response.success(Json.parseToJsonElement("""{"result_code":"E900","result_msg":"Unauthorized access","result_data":null}""").jsonObject).unwrap()
        error("unwrap hätte werfen müssen")
    }

    @Test fun expiredTokenIsRefreshedOnceAndRetried() = runBlocking {
        val used = mutableListOf<String>()
        val r = callWithToken("alt", refresh) { used += it; if (it == "alt") throw AuthException("er_token_login_invalid") else "Werte" }
        assertEquals("Werte", r)
        assertEquals(listOf("alt", "neu"), used)
        assertEquals(1, refreshes)
    }

    @Test fun rejectionWithFreshTokenIsNotALoginError() {
        val e = assertThrows(ApiException::class.java) { runBlocking { callWithToken("alt", refresh) { denied() } } }
        assertTrue(e.message!!, "Unauthorized access" in e.message!!)
        assertEquals(1, refreshes)
    }

    @Test fun failedRefreshStaysALoginError() {
        assertThrows(AuthException::class.java) {
            runBlocking { callWithToken<String>("alt", { throw AuthException("Anmeldung abgelaufen") }) { denied() } }
        }
    }

    /** Live-Prüfung vom 24.12.2026: Die gesperrte Messpunkt-Liste brach alles mit „Anmeldung: Unauthorized access“ ab. */
    @Test fun deniedPointListDoesNotAbortTheLiveCheck() = runBlocking {
        val notes = mutableListOf<String?>()
        val r = callWithToken("alt", refresh) {
            val points: List<String>? = optionalCall({ notes += it.message }) { denied() }
            assertNull(points)
            "Rest der Prüfung"
        }
        assertEquals("Rest der Prüfung", r)
        assertEquals(listOf<String?>("Unauthorized access"), notes)
        assertEquals(0, refreshes)
    }
}
