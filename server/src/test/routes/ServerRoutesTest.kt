package io.github.luna.autosinin.server.routes

import io.github.luna.autosinin.server.configureAutoSininModule

import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import io.github.luna.autosinin.server.engine.TaskEngine
import io.github.luna.autosinin.server.engine.TaskScheduler
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.delete
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerRoutesTest {

    @Test
    fun accountTicketAndRunRoutesWork() = testApplication {
        val ledger = SqliteAccountLedger(":memory:")
        val transport = StubProtoTransport()
        val engine = TaskEngine(ledger, transport, ledger, gapRangeMs = 0L..0L)
        val scheduler = TaskScheduler(ledger, engine, enabled = false)

        application {
            configureAutoSininModule(ledger, transport, engine, scheduler)
        }

        val healthResp = client.get("/health")
        assertEquals(HttpStatusCode.OK, healthResp.status)
        assertTrue(healthResp.bodyAsText().contains("StubProtoTransport"))

        val createAcc = client.post("/api/accounts") {
            contentType(ContentType.Application.Json)
            setBody("""{"uin":"987654321","nickname":"Tester","enabled":true}""")
        }
        assertEquals(HttpStatusCode.OK, createAcc.status)

        val addTicket = client.post("/api/accounts/987654321/tickets") {
            contentType(ContentType.Application.Json)
            setBody("""{"domain":"vip.qq.com","pskey":"secret_pskey_123"}""")
        }
        assertEquals(HttpStatusCode.OK, addTicket.status)

        val ticketsResp = client.get("/api/accounts/987654321/tickets")
        assertEquals(HttpStatusCode.OK, ticketsResp.status)
        assertTrue(ticketsResp.bodyAsText().contains("sec***123"))

        val runResp = client.post("/api/accounts/987654321/run") {
            contentType(ContentType.Application.Json)
            setBody("""{"tasks":["vip_sign"],"force":true}""")
        }
        assertEquals(HttpStatusCode.OK, runResp.status)
        assertTrue(runResp.bodyAsText().contains("accepted"))

        engine.runAccount("987654321", setOf("vip_sign"), force = true)

        val ledgerResp = client.get("/api/accounts/987654321/ledger")
        assertEquals(HttpStatusCode.OK, ledgerResp.status)
        assertTrue(ledgerResp.bodyAsText().contains("FAILED"))

        val signHealth = client.get("/api/sign/health")
        assertEquals(HttpStatusCode.OK, signHealth.status)
        assertTrue(signHealth.bodyAsText().contains("configured"))

        val dashboard = client.get("/")
        assertEquals(HttpStatusCode.OK, dashboard.status)
        assertTrue(dashboard.bodyAsText().contains("autosinin", ignoreCase = true))
    }

    @Test
    fun accountUpsertKeepsTaskToggleAndDeleteRemovesRow() = testApplication {
        val ledger = SqliteAccountLedger(":memory:")
        val transport = StubProtoTransport()
        val engine = TaskEngine(ledger, transport, ledger, gapRangeMs = 0L..0L)
        val scheduler = TaskScheduler(ledger, engine, enabled = false)

        application {
            configureAutoSininModule(ledger, transport, engine, scheduler)
        }

        val create = client.post("/api/accounts") {
            contentType(ContentType.Application.Json)
            setBody("""{"uin":"555000111","nickname":"A","enabled":true}""")
        }
        assertEquals(HttpStatusCode.OK, create.status)

        val toggle = client.patch("/api/accounts/555000111/tasks-enabled") {
            contentType(ContentType.Application.Json)
            setBody("""{"enabled":false}""")
        }
        assertEquals(HttpStatusCode.OK, toggle.status)

        // 再次 upsert（昵称留空）：不能把用户关掉的任务开关冲回默认 true，也不能清掉昵称
        val again = client.post("/api/accounts") {
            contentType(ContentType.Application.Json)
            setBody("""{"uin":"555000111","enabled":true}""")
        }
        assertEquals(HttpStatusCode.OK, again.status)
        val list = client.get("/api/accounts").bodyAsText()
        assertTrue(Regex(""""tasksEnabled"\s*:\s*false""").containsMatchIn(list))
        assertTrue(Regex(""""nickname"\s*:\s*"A"""").containsMatchIn(list))

        val deleted = client.delete("/api/accounts/555000111")
        assertEquals(HttpStatusCode.OK, deleted.status)
        assertFalse(client.get("/api/accounts").bodyAsText().contains("555000111"))
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/accounts/555000111").status)
    }

    @Test
    fun staticRootFilesServeWithProperContentTypesAndSpaFallback() = testApplication {
        val ledger = SqliteAccountLedger(":memory:")
        val transport = StubProtoTransport()
        val engine = TaskEngine(ledger, transport, ledger, gapRangeMs = 0L..0L)
        val scheduler = TaskScheduler(ledger, engine, enabled = false)

        application {
            configureAutoSininModule(ledger, transport, engine, scheduler)
        }

        val sw = client.get("/sw.js")
        assertEquals(HttpStatusCode.OK, sw.status)
        assertTrue(sw.contentType()?.match(ContentType.Application.JavaScript) == true)
        assertTrue(sw.bodyAsText().contains("autosinin-shell"))

        val manifest = client.get("/manifest.webmanifest")
        assertEquals(HttpStatusCode.OK, manifest.status)
        assertTrue(manifest.contentType()?.match(ContentType("application", "manifest+json")) == true)
        assertTrue(manifest.bodyAsText().trimStart().startsWith("{"))

        val icon = client.get("/icon.svg")
        assertEquals(HttpStatusCode.OK, icon.status)
        assertTrue(icon.contentType()?.match(ContentType.Image.SVG) == true)

        val spa = client.get("/pet/dashboard")
        assertEquals(HttpStatusCode.OK, spa.status)
        assertTrue(spa.contentType()?.match(ContentType.Text.Html) == true)

        val missingApi = client.get("/api/does-not-exist")
        assertEquals(HttpStatusCode.NotFound, missingApi.status)
    }
}
