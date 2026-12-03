package io.github.luna.autosinin.server.routes

import io.github.luna.autosinin.server.configureAutoSininModule

import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import io.github.luna.autosinin.server.engine.TaskEngine
import io.github.luna.autosinin.server.engine.TaskScheduler
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4ObservabilityAndAuthTest {

    @Test
    fun runtimeMetricsEndpointReturnsExpectedFields() = testApplication {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "metrics-user"))
        val transport = StubProtoTransport()
        val engine = TaskEngine(ledger, transport, ledger)
        val scheduler = TaskScheduler(ledger, engine, enabled = false)

        application {
            configureAutoSininModule(
                ledger = ledger,
                transport = transport,
                engine = engine,
                scheduler = scheduler,
                apiToken = "",
            )
        }

        val resp = client.get("/api/metrics/runtime")
        assertEquals(HttpStatusCode.OK, resp.status)
        val body = resp.bodyAsText()
        assertTrue(body.contains("\"totalAccounts\":1"))
        assertTrue(body.contains("\"activeThreads\":"))
        assertTrue(body.contains("\"heapUsedMb\":"))
    }

    @Test
    fun optionalApiTokenProtectsApiWhileAllowingHealth() = testApplication {
        val ledger = SqliteAccountLedger(":memory:")
        val transport = StubProtoTransport()
        val engine = TaskEngine(ledger, transport, ledger)
        val scheduler = TaskScheduler(ledger, engine, enabled = false)

        application {
            configureAutoSininModule(
                ledger = ledger,
                transport = transport,
                engine = engine,
                scheduler = scheduler,
                apiToken = "secret-token-123",
            )
        }

        val healthResp = client.get("/health")
        assertEquals(HttpStatusCode.OK, healthResp.status)

        val unauthResp = client.get("/api/accounts")
        assertEquals(HttpStatusCode.Unauthorized, unauthResp.status)

        val wrongResp = client.get("/api/accounts") {
            header(HttpHeaders.Authorization, "Bearer wrong-token")
        }
        assertEquals(HttpStatusCode.Unauthorized, wrongResp.status)

        val okResp = client.get("/api/accounts") {
            header(HttpHeaders.Authorization, "Bearer secret-token-123")
        }
        assertEquals(HttpStatusCode.OK, okResp.status)
    }
}
