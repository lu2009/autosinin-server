package io.github.luna.autosinin.server.routes

import io.github.luna.autosinin.server.ErrorResponse
import io.github.luna.autosinin.server.PetActionResponse
import io.github.luna.autosinin.server.RunAcceptedResponse
import io.github.luna.autosinin.server.core.AccountLedger
import io.github.luna.autosinin.server.pet.PetFriendRef
import io.github.luna.autosinin.server.pet.PetPolicyConfig
import io.github.luna.autosinin.server.pet.PetService
import io.github.luna.autosinin.server.toDto
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private suspend fun ApplicationCall.requirePetService(petService: PetService?): PetService? {
    if (petService == null) {
        respond(HttpStatusCode.ServiceUnavailable, ErrorResponse("宠物模块未启用"))
        return null
    }
    return petService
}

internal fun Route.registerPetRoutes(
    ledger: AccountLedger,
    petService: PetService?,
) {
    get("/api/accounts/{uin}/pet") {
        val svc = call.requirePetService(petService) ?: return@get
        val uin = call.parameters["uin"].orEmpty()
        val etag = svc.overviewEtag(uin)
            ?: return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        call.response.headers.append(HttpHeaders.ETag, etag)
        call.response.headers.append(HttpHeaders.CacheControl, "no-cache")
        val ifNoneMatch = call.request.headers[HttpHeaders.IfNoneMatch]
        if (ifNoneMatch != null && ifNoneMatch.split(',').any { it.trim() == etag || it.trim() == "*" }) {
            return@get call.respond(HttpStatusCode.NotModified)
        }
        val overview = svc.overview(uin)
            ?: return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        call.respond(overview.toDto())
    }

    post("/api/accounts/{uin}/pet/run") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        val result = svc.runNowAsync(uin, "manual")
        call.respond(
            if (result.accepted) HttpStatusCode.Accepted else HttpStatusCode.Conflict,
            RunAcceptedResponse(result.accepted, result.message),
        )
    }

    post("/api/accounts/{uin}/pet/recall") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        if (!withContext(Dispatchers.IO) { svc.recallNow(uin) }) {
            return@post call.respond(HttpStatusCode.Conflict, ErrorResponse("账号离线、当前无进行中任务或召回未确认生效"))
        }
        call.respond(svc.overview(uin)!!.toDto())
    }

    post("/api/accounts/{uin}/pet/pk") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        val (ok, detail) = withContext(Dispatchers.IO) { svc.pkNow(uin) }
        if (!ok) {
            return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(detail))
        }
        call.respond(svc.overview(uin)!!.toDto())
    }

    post("/api/accounts/{uin}/pet/catalog/refresh") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val snap = withContext(Dispatchers.IO) { svc.refreshCatalog(uin) }
        if (snap == null) {
            call.respond(HttpStatusCode.Conflict, ErrorResponse("账号离线或还没读到目录，请先上线/巡检一次"))
        } else {
            call.respond(snap)
        }
    }

    post("/api/accounts/{uin}/pet/pause") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val body = runCatching { Json.parseToJsonElement(call.receiveText()).jsonObject }.getOrNull()
        val minutes = body?.get("minutes")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 60
        val reason = body?.get("reason")?.jsonPrimitive?.contentOrNull.orEmpty()
        if (!svc.pause(uin, minutes, reason)) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        call.respond(svc.overview(uin)!!.toDto())
    }

    put("/api/accounts/{uin}/pet/friends/meta") {
        val svc = call.requirePetService(petService) ?: return@put
        val uin = call.parameters["uin"].orEmpty()
        val items = runCatching {
            Json.parseToJsonElement(call.receiveText()).jsonObject["friends"]!!.jsonArray.mapNotNull { e ->
                val o = e.jsonObject
                val u = o["uin"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (u.isBlank()) null else PetFriendRef(
                    uin = u,
                    nick = o["nick"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    petId = o["petId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    remark = o["remark"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    group = o["group"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
            }
        }.getOrElse {
            return@put call.respond(HttpStatusCode.BadRequest, ErrorResponse("好友备注 JSON 不合法：${it.message}"))
        }
        if (!svc.updateFriendMeta(uin, items)) {
            return@put call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        call.respond(svc.friendRoster(uin) ?: emptyList())
    }

    get("/api/accounts/{uin}/pet/friends") {
        val svc = call.requirePetService(petService) ?: return@get
        val uin = call.parameters["uin"].orEmpty()
        val force = call.request.queryParameters["refresh"] == "1"
        val friends = withContext(Dispatchers.IO) { svc.friendRoster(uin, force) }
            ?: return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        call.respond(friends)
    }

    post("/api/accounts/{uin}/pet/spark/poke-batch") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val targets = runCatching {
            Json.parseToJsonElement(call.receiveText()).jsonObject["uins"]!!.jsonArray
                .mapNotNull { it.jsonPrimitive.contentOrNull }
        }.getOrElse {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少 uins"))
        }
        val count = withContext(Dispatchers.IO) { svc.pokeSparkBatch(uin, targets) }
            ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        call.respond(mapOf("ok" to (count > 0), "count" to count))
    }

    post("/api/accounts/{uin}/pet/spark/poke") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val target = runCatching {
            Json.parseToJsonElement(call.receiveText()).jsonObject["uin"]?.jsonPrimitive?.contentOrNull
        }.getOrNull().orEmpty()
        if (target.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少好友 uin"))
        }
        if (!withContext(Dispatchers.IO) { svc.pokeSpark(uin, target) }) {
            return@post call.respond(HttpStatusCode.BadGateway, ErrorResponse("补踩失败（服务器拒绝或未就绪）"))
        }
        call.respond(svc.overview(uin)!!.toDto())
    }

    post("/api/accounts/{uin}/pet/alerts/dismiss") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val id = runCatching {
            Json.parseToJsonElement(call.receiveText()).jsonObject["id"]?.jsonPrimitive?.contentOrNull
        }.getOrNull().orEmpty()
        if (id.isBlank() || !svc.dismissAlert(uin, id)) {
            return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("缺少提醒 id 或账号不存在"))
        }
        call.respond(svc.overview(uin)!!.toDto())
    }

    post("/api/accounts/{uin}/pet/pk/unblock") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val target = runCatching {
            Json.parseToJsonElement(call.receiveText()).jsonObject["uin"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        if (!svc.unblockPk(uin, target)) {
            return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        call.respond(svc.overview(uin)!!.toDto())
    }

    get("/api/accounts/{uin}/pet/config") {
        val svc = call.requirePetService(petService) ?: return@get
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        call.respond(svc.overview(uin)?.config ?: PetPolicyConfig())
    }

    put("/api/accounts/{uin}/pet/config") {
        val svc = call.requirePetService(petService) ?: return@put
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@put call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        val body = call.receiveText()
        val updated = runCatching { svc.updateConfigJson(uin, body) }.getOrElse {
            return@put call.respond(HttpStatusCode.BadRequest, ErrorResponse("invalid body: ${it.message}"))
        }
        call.respond(updated)
    }

    get("/api/accounts/{uin}/pet/plan") {
        val svc = call.requirePetService(petService) ?: return@get
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        val plan = withContext(Dispatchers.IO) { svc.dryRunPlan(uin) }
            ?: return@get call.respond(HttpStatusCode.Conflict, ErrorResponse("账号离线或目录读取失败，无法预演"))
        call.respond(plan.toDto())
    }

    post("/api/accounts/{uin}/pet/care") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val (ok, msg) = withContext(Dispatchers.IO) { svc.careNow(uin) }
        if (!ok) return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(msg))
        call.respond(PetActionResponse(true, msg))
    }

    post("/api/accounts/{uin}/pet/care/reset") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        if (!svc.resetCareBlock(uin)) return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        call.respond(svc.overview(uin)!!.toDto())
    }

    post("/api/accounts/{uin}/pet/schedule/reset") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        if (!svc.resetSchedule(uin)) return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        call.respond(svc.overview(uin)!!.toDto())
    }

    post("/api/accounts/{uin}/pet/hire/cancel") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val body = runCatching { Json.parseToJsonElement(call.receiveText()).jsonObject }.getOrNull()
        val petId = body?.get("petId")?.jsonPrimitive?.contentOrNull.orEmpty()
        val (ok, msg) = withContext(Dispatchers.IO) { svc.cancelHireNow(uin, petId) }
        if (!ok) return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(msg))
        call.respond(PetActionResponse(true, msg))
    }

    post("/api/accounts/{uin}/pet/settle") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val body = runCatching { Json.parseToJsonElement(call.receiveText()).jsonObject }.getOrNull()
        val force = body?.get("force")?.jsonPrimitive?.contentOrNull == "true"
        val (ok, msg) = withContext(Dispatchers.IO) { svc.settleNow(uin, force) }
        if (!ok) return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(msg))
        call.respond(PetActionResponse(true, msg))
    }

    post("/api/accounts/{uin}/pet/spark/refresh") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val snaps = withContext(Dispatchers.IO) { svc.refreshSparksNow(uin) }
            ?: return@post call.respond(HttpStatusCode.Conflict, ErrorResponse("账号离线或火花列表读取失败"))
        call.respond(snaps)
    }

    post("/api/accounts/{uin}/pet/coinbag/claim") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val (ok, msg) = withContext(Dispatchers.IO) { svc.claimCoinBagsNow(uin) }
        if (!ok) return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(msg))
        call.respond(PetActionResponse(true, msg))
    }

    post("/api/accounts/{uin}/pet/mail/claim") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val (ok, msg) = withContext(Dispatchers.IO) { svc.claimMailNow(uin) }
        if (!ok) return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(msg))
        call.respond(PetActionResponse(true, msg))
    }

    post("/api/accounts/{uin}/pet/ad/gift") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val (ok, msg) = withContext(Dispatchers.IO) { svc.claimAdGiftNow(uin) }
        if (!ok) return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(msg))
        call.respond(PetActionResponse(true, msg))
    }

    get("/api/accounts/{uin}/pet/ad/sweep/status") {
        val svc = call.requirePetService(petService) ?: return@get
        val uin = call.parameters["uin"].orEmpty()
        if (ledger.getAccount(uin) == null) {
            return@get call.respond(HttpStatusCode.NotFound, ErrorResponse("账号不存在"))
        }
        call.respond(svc.adSweepStatus(uin))
    }

    post("/api/accounts/{uin}/pet/ad/sweep/start") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val raw = runCatching { call.receiveText() }.getOrDefault("")
        val body = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
        val maxScan = body?.get("max")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val kind = body?.get("kind")?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
        val workOnly = kind != "all"
        val (ok, msg) = svc.startAdSweep(uin, maxScan = maxScan, workOnly = workOnly)
        if (!ok) return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(msg))
        call.respond(PetActionResponse(true, msg))
    }

    post("/api/accounts/{uin}/pet/ad/sweep/stop") {
        val svc = call.requirePetService(petService) ?: return@post
        val uin = call.parameters["uin"].orEmpty()
        val (ok, msg) = svc.stopAdSweep(uin)
        if (!ok) return@post call.respond(HttpStatusCode.Conflict, ErrorResponse(msg))
        call.respond(PetActionResponse(true, msg))
    }

    get("/api/pet/scheduler") {
        val svc = call.requirePetService(petService) ?: return@get
        call.respond(svc.schedulerStatus().toDto())
    }
}
