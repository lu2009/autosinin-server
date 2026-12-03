package io.github.luna.autosinin.server.routes

import io.github.luna.autosinin.server.configureAutoSininModule

import io.github.luna.autosinin.server.core.AccountInfo
import io.github.luna.autosinin.server.core.SqliteAccountLedger
import io.github.luna.autosinin.server.core.StubProtoTransport
import io.github.luna.autosinin.server.engine.TaskEngine
import io.github.luna.autosinin.server.engine.TaskScheduler
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskAllowlistApiTest {

    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

    @Test
    fun allowlistDefaultsCustomAndReset() = testApplication {
        val ledger = SqliteAccountLedger(":memory:")
        ledger.upsertAccount(AccountInfo("10001", "tester"))
        val engine = TaskEngine(ledger, StubProtoTransport(), ledger)
        val scheduler = TaskScheduler(ledger, engine, enabled = false)
        application { configureAutoSininModule(ledger, StubProtoTransport(), engine, scheduler) }

        val defaults = JSONObject(client.get("/api/accounts/10001/task-allowlist").bodyAsText())
        assertTrue("song_exchange 默认开", "song_exchange" in defaults.getJSONArray("allowed").strings())
        assertFalse("yuanbao_try 默认关", "yuanbao_try" in defaults.getJSONArray("allowed").strings())
        assertEquals(false, defaults.getBoolean("customized"))

        val custom = JSONObject(
            client.put("/api/accounts/10001/task-allowlist") {
                contentType(ContentType.Application.Json)
                setBody("""{"allowed":["song_exchange","yuanbao_try"]}""")
            }.bodyAsText(),
        )
        assertEquals(true, custom.getBoolean("customized"))
        assertEquals(
            setOf("song_exchange", "yuanbao_try"),
            custom.getJSONArray("allowed").strings().toSet(),
        )

        val reset = JSONObject(
            client.put("/api/accounts/10001/task-allowlist") {
                contentType(ContentType.Application.Json)
                setBody("""{"allowed":[]}""")
            }.bodyAsText(),
        )
        assertEquals(false, reset.getBoolean("customized"))

        val missing = client.get("/api/accounts/99999/task-allowlist")
        assertEquals(HttpStatusCode.NotFound, missing.status)
    }
}
