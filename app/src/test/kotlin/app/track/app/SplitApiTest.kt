package app.track.app

import com.google.gson.JsonParser
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class SplitApiTest {

    private class FakeHttp : SplitHttp {
        data class Call(
            val method: String,
            val url: String,
            val headers: Map<String, String>,
            val body: String?,
        )

        val calls = ArrayList<Call>()
        var responder: (Call) -> SplitHttpResponse = { SplitHttpResponse(200, "{}") }

        override fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String?,
        ): SplitHttpResponse {
            val call = Call(method, url, headers, body)
            calls += call
            return responder(call)
        }
    }

    private val sampleCode = "AbCdEfGhIjKlMnOpQrStUv"
    private val expenseRecord = SplitServerRecord.Expense(
        id = "e1",
        updatedAtMs = 2_000,
        deleted = false,
        title = "Dinner",
        amountPaise = 120_000,
        dateMs = 1_000,
        method = "EQUAL",
        payers = mapOf("m1" to 120_000),
        parts = mapOf("m1" to 0L, "m2" to 0L),
    )
    private val paymentRecord = SplitServerRecord.Payment(
        id = "p1",
        updatedAtMs = 3_000,
        deleted = false,
        fromId = "m2",
        toId = "m1",
        amountPaise = 50_000,
        dateMs = 1_500,
    )

    @Test
    fun `account endpoints send json over https and map typed errors`() = runBlocking {
        assertFailsWith<IllegalArgumentException> { SplitApi("http://split.test") }
        assertFailsWith<IOException> {
            UrlConnectionSplitHttp().execute("GET", "http://split.test/x", emptyMap(), null)
        }

        val http = FakeHttp()
        val api = SplitApi("https://split.test/", http)
        http.responder = { SplitHttpResponse(201, """{"token":"t1","userId":"u1","name":"Aarav"}""") }
        val created = api.createAccount("+15550000001", "123456", "Aarav").ok()
        assertEquals(SplitAccountAuth("t1", "u1", "Aarav"), created)
        val createCall = http.calls.single()
        assertEquals("POST", createCall.method)
        assertEquals("https://split.test/v1/account", createCall.url)
        assertNull(createCall.headers["Authorization"])
        val createBody = JsonParser.parseString(createCall.body!!).asJsonObject
        assertEquals("+15550000001", createBody.get("phone").asString)
        assertEquals("123456", createBody.get("pin").asString)
        assertEquals("Aarav", createBody.get("name").asString)

        val errorCases = listOf(
            Triple(400, """{"error":"bad_group"}""", SplitApiError.BadGroup),
            Triple(400, """{"error":"bad_record"}""", SplitApiError.BadRecord),
            Triple(400, """{"error":"bad_request"}""", SplitApiError.BadRequest),
            Triple(400, """{"error":"own_number"}""", SplitApiError.OwnNumber),
            Triple(401, """{"error":"wrong_login"}""", SplitApiError.WrongLogin),
            Triple(401, """{"error":"unauthorized"}""", SplitApiError.Unauthorized),
            Triple(401, "not json", SplitApiError.Unauthorized),
            Triple(404, """{"error":"bad_invite"}""", SplitApiError.BadInvite),
            Triple(404, """{"error":"not_found"}""", SplitApiError.NotFound),
            Triple(409, """{"error":"phone_taken"}""", SplitApiError.PhoneTaken),
            Triple(409, """{"error":"group_full"}""", SplitApiError.GroupFull),
            Triple(429, """{"error":"locked","retryAfterSec":900}""", SplitApiError.Locked(900)),
            Triple(429, """{"error":"rate_limited"}""", SplitApiError.RateLimited(null)),
            Triple(500, "", SplitApiError.Server(500)),
        )
        for ((status, body, expected) in errorCases) {
            http.responder = { SplitHttpResponse(status, body) }
            assertEquals(SplitApiResult.Failure(expected), api.login("+15550000001", "123456"))
        }

        http.responder = { throw IOException("offline") }
        assertEquals(SplitApiResult.Failure(SplitApiError.Offline), api.login("+15550000001", "123456"))

        http.calls.clear()
        http.responder = { SplitHttpResponse(200, "") }
        assertEquals(SplitApiResult.Ok(Unit), api.updateAccount("tok", name = "Aarav K", pin = null, currentPin = null))
        val updateCall = http.calls.last()
        assertEquals("PUT", updateCall.method)
        assertEquals("https://split.test/v1/account", updateCall.url)
        assertEquals("Bearer tok", updateCall.headers["Authorization"])
        val updateBody = JsonParser.parseString(updateCall.body!!).asJsonObject
        assertEquals(setOf("name"), updateBody.keySet())
        assertEquals("Aarav K", updateBody.get("name").asString)

        assertEquals(SplitApiResult.Ok(Unit), api.updateAccount("tok", name = null, pin = "654321", currentPin = "123456"))
        val pinBody = JsonParser.parseString(http.calls.last().body!!).asJsonObject
        assertEquals(setOf("pin", "currentPin"), pinBody.keySet())

        http.responder = { SplitHttpResponse(200, "{}") }
        assertEquals(SplitApiResult.Ok(Unit), api.logout("tok"))
        assertEquals("POST", http.calls.last().method)
        assertEquals("https://split.test/v1/logout", http.calls.last().url)
        assertEquals("Bearer tok", http.calls.last().headers["Authorization"])
    }

    @Test
    fun `sync request never carries local fields and unknown or broken records are skipped`() = runBlocking {
        val http = FakeHttp()
        val api = SplitApi("https://split.test", http)
        val responseJson = """
            {
              "cursor": 17,
              "more": true,
              "changes": [
                {"kind":"expense","id":"e1","updatedAtMs":2000,"deleted":false,"data":{"title":"Dinner","amountPaise":120000,"dateMs":1000,"method":"EQUAL","payers":{"m1":120000},"parts":{"m1":0,"m2":0}}},
                {"kind":"mystery","id":"x1","updatedAtMs":1,"deleted":false,"data":{}},
                {"kind":"payment","id":"p1","updatedAtMs":3000,"deleted":false,"data":{"fromId":"m2","toId":"m1","amountPaise":50000,"dateMs":1500}},
                {"kind":"expense","id":"bad1","updatedAtMs":4000,"deleted":false,"data":{"title":"Broken","amountPaise":"oops","dateMs":1,"method":"EQUAL","payers":{},"parts":{}}},
                {"kind":"expense","id":"bad2","updatedAtMs":4000,"deleted":false,"data":{"title":"No parts","amountPaise":100,"dateMs":1,"method":"EQUAL","payers":{"m1":100}}},
                "not an object",
                {"kind":"group","id":"g1","updatedAtMs":1000,"deleted":true,"data":null},
                {"kind":"member","id":"m1","updatedAtMs":1000,"deleted":false,"data":{"name":"Aarav","removed":false,"userId":"u1"}},
                {"kind":"member","id":"m2","updatedAtMs":1000,"deleted":false,"data":{"name":"Bhavna","removed":false,"userId":null}}
              ]
            }
        """.trimIndent()
        http.responder = { SplitHttpResponse(200, responseJson) }
        val group = SplitServerRecord.Group("g1", 1_000, false, "Goa trip", 500)
        val member = SplitServerRecord.Member("m1", 1_000, false, "Aarav", false, "u1")
        val unlinked = SplitServerRecord.Member("m2", 1_000, false, "Bhavna", false, null)
        val result = api.sync("tok", "g1", 5L, listOf(group, member, unlinked, expenseRecord, paymentRecord)).ok()
        assertEquals(17L, result.cursor)
        assertTrue(result.more)
        assertEquals(listOf("e1", "p1", "g1", "m1", "m2"), result.changes.map { it.id })
        assertEquals(expenseRecord, result.changes[0])
        assertEquals(paymentRecord, result.changes[1])
        assertEquals("", (result.changes[2] as SplitServerRecord.Group).name)
        assertEquals("u1", (result.changes[3] as SplitServerRecord.Member).userId)
        assertNull((result.changes[4] as SplitServerRecord.Member).userId)

        val call = http.calls.single()
        assertEquals("POST", call.method)
        assertEquals("https://split.test/v1/groups/g1/sync", call.url)
        assertEquals("Bearer tok", call.headers["Authorization"])
        val body = call.body!!
        assertFalse("transactionId" in body)
        assertFalse("pending" in body)
        assertFalse("isMe" in body)
        assertFalse("groupId" in body)
        val parsedBody = JsonParser.parseString(body).asJsonObject
        assertEquals(5L, parsedBody.get("since").asLong)
        val changes = parsedBody.getAsJsonArray("changes")
        assertEquals(5, changes.size())
        for (element in changes) {
            val obj = element.asJsonObject
            assertEquals(setOf("kind", "id", "updatedAtMs", "deleted", "data"), obj.keySet())
        }
        val encodedMember = changes[1].asJsonObject.getAsJsonObject("data")
        assertEquals("u1", encodedMember.get("userId").asString)
        val encodedUnlinked = changes[2].asJsonObject.getAsJsonObject("data")
        assertTrue(encodedUnlinked.get("userId").isJsonNull)
        val encodedExpense = changes[3].asJsonObject
        assertEquals("expense", encodedExpense.get("kind").asString)
        val encodedData = encodedExpense.getAsJsonObject("data")
        assertEquals(setOf("title", "amountPaise", "dateMs", "method", "payers", "parts"), encodedData.keySet())
        assertEquals(120_000L, encodedData.getAsJsonObject("payers").get("m1").asLong)
        val encodedPayment = changes[4].asJsonObject.getAsJsonObject("data")
        assertEquals(setOf("fromId", "toId", "amountPaise", "dateMs"), encodedPayment.keySet())
    }

    @Test
    fun `activity endpoint sends since and parses events skipping malformed ones`() = runBlocking {
        val http = FakeHttp()
        val api = SplitApi("https://split.test", http)
        val responseJson = """
            {
              "cursor": 11,
              "more": true,
              "events": [
                {"seq":8,"atMs":2000,"actorMemberId":"m1","action":"edited","kind":"group","recordId":"g1","data":{"name":"Goa 2026","previousName":"Goa trip"}},
                {"seq":9,"atMs":2500,"actorMemberId":null,"action":"joined","kind":"member","recordId":"m2","data":{"name":"Bala"}},
                {"seq":10,"atMs":3000,"actorMemberId":"m1","action":"edited","kind":"expense","recordId":"e1","data":{"title":"Airport taxi","amountPaise":35000,"memberIds":["m1","m2"],"previousTitle":"Taxi","previousAmountPaise":30000,"changed":["title","amount"]}},
                {"seq":11,"atMs":4000,"actorMemberId":"m1","action":"deleted","kind":"payment","recordId":"p1","data":{"fromId":"m1","toId":"m2","amountPaise":50000,"changed":[]}},
                {"seq":12,"atMs":5000,"actorMemberId":"m1","action":"added","kind":"mystery","recordId":"x1","data":{}},
                {"seq":13,"atMs":5000,"actorMemberId":"m1","action":"added","kind":"expense","recordId":"bad1","data":{"title":"No amount","memberIds":[]}},
                {"seq":14,"atMs":5000,"actorMemberId":"m1","action":"added","kind":"expense","recordId":"bad2","data":{"title":"Bad ids","amountPaise":100,"memberIds":"nope"}},
                "not an object",
                {"seq":15,"atMs":5000,"actorMemberId":"m1","action":"edited","kind":"group","recordId":"g2","data":{"name":5}}
              ]
            }
        """.trimIndent()
        http.responder = { SplitHttpResponse(200, responseJson) }
        val result = api.activity("tok", "g1", 7L).ok()
        assertEquals(11L, result.cursor)
        assertTrue(result.more)
        assertEquals(listOf(8L, 9L, 10L, 11L), result.events.map { it.seq })
        val group = result.events[0]
        assertEquals("Goa 2026", group.name)
        assertEquals("Goa trip", group.previousName)
        assertEquals("m1", group.actorMemberId)
        val member = result.events[1]
        assertNull(member.actorMemberId)
        assertEquals("Bala", member.name)
        assertNull(member.previousName)
        val expense = result.events[2]
        assertEquals("Airport taxi", expense.title)
        assertEquals("Taxi", expense.previousTitle)
        assertEquals(35_000L, expense.amountPaise)
        assertEquals(30_000L, expense.previousAmountPaise)
        assertEquals(listOf("m1", "m2"), expense.memberIds)
        assertEquals(listOf("title", "amount"), expense.changed)
        val payment = result.events[3]
        assertEquals("m1", payment.fromId)
        assertEquals("m2", payment.toId)
        assertEquals(50_000L, payment.amountPaise)
        assertNull(payment.previousAmountPaise)
        assertTrue(payment.changed.isEmpty())

        val call = http.calls.single()
        assertEquals("GET", call.method)
        assertEquals("https://split.test/v1/groups/g1/activity?since=7", call.url)
        assertEquals("Bearer tok", call.headers["Authorization"])

        http.responder = { SplitHttpResponse(404, """{"error":"not_found"}""") }
        assertEquals(SplitApiResult.Failure(SplitApiError.NotFound), api.activity("tok", "g1", 7L))
    }

    @Test
    fun `group invite and preview endpoints parse the contract`() = runBlocking {
        val http = FakeHttp()
        val api = SplitApi("https://split.test", http)

        http.responder = { SplitHttpResponse(200, """{"groups":[{"id":"g1"},{"id":"g2"},{"bad":1},"x"]}""") }
        assertEquals(listOf("g1", "g2"), api.groups("tok").ok())
        assertEquals("GET", http.calls.last().method)
        assertEquals("https://split.test/v1/groups", http.calls.last().url)

        http.responder = {
            SplitHttpResponse(200, """{"code":"$sampleCode","url":"https://track-split.rahulnixonbit.workers.dev/i/$sampleCode"}""")
        }
        val invite = api.createInvite("tok", "g1").ok()
        assertEquals(sampleCode, invite.code)
        assertEquals("https://track-split.rahulnixonbit.workers.dev/i/$sampleCode", invite.url)
        assertEquals("POST", http.calls.last().method)
        assertEquals("https://split.test/v1/groups/g1/invite", http.calls.last().url)

        http.responder = { SplitHttpResponse(200, "{}") }
        assertEquals(SplitApiResult.Ok(Unit), api.deleteInvite("tok", "g1"))
        assertEquals("DELETE", http.calls.last().method)
        assertEquals("https://split.test/v1/groups/g1/invite", http.calls.last().url)

        http.responder = { SplitHttpResponse(200, """{"groupName":"Goa trip","invitedBy":"Aarav","people":3}""") }
        val preview = api.previewInvite(sampleCode).ok()
        assertEquals(SplitInvitePreview("Goa trip", "Aarav", 3), preview)
        assertNull(http.calls.last().headers["Authorization"])
        assertEquals("https://split.test/v1/invites/$sampleCode", http.calls.last().url)

        http.responder = { SplitHttpResponse(200, """{"groupName":"Goa trip","invitedBy":"Aarav","people":["Aarav","Bhavna"]}""") }
        assertEquals(2, api.previewInvite(sampleCode).ok().people)

        http.responder = { SplitHttpResponse(404, """{"error":"bad_invite"}""") }
        assertEquals(SplitApiResult.Failure(SplitApiError.BadInvite), api.previewInvite(sampleCode))

        http.responder = { SplitHttpResponse(200, """{"groupId":"g1"}""") }
        assertEquals("g1", api.joinInvite("tok", sampleCode).ok())
        assertEquals("POST", http.calls.last().method)
        assertEquals("https://split.test/v1/invites/$sampleCode/join", http.calls.last().url)
        assertEquals("Bearer tok", http.calls.last().headers["Authorization"])
    }

    @Test
    fun `changes and phone invite endpoints speak the contract`() = runBlocking {
        val http = FakeHttp()
        val api = SplitApi("https://split.test", http)

        http.responder = {
            SplitHttpResponse(
                200,
                """{"groups":[{"id":"g1","seq":7},{"bad":1},"x",{"id":"","seq":2},{"id":"g2","seq":3}],"phoneInvites":2}""",
            )
        }
        val changes = api.changes("tok").ok()
        assertEquals(listOf(SplitChangesGroup("g1", 7), SplitChangesGroup("g2", 3)), changes.groups)
        assertEquals(2, changes.phoneInvites)
        assertEquals("GET", http.calls.last().method)
        assertEquals("https://split.test/v1/changes", http.calls.last().url)
        assertEquals("Bearer tok", http.calls.last().headers["Authorization"])

        http.responder = { SplitHttpResponse(404, """{"error":"not_found"}""") }
        assertEquals(SplitApiResult.Failure(SplitApiError.NotFound), api.changes("tok"))

        http.responder = { SplitHttpResponse(200, """{"ok":true}""") }
        assertEquals(SplitApiResult.Ok(Unit), api.createPhoneInvite("tok", "g1", "+919876543210"))
        val createCall = http.calls.last()
        assertEquals("POST", createCall.method)
        assertEquals("https://split.test/v1/groups/g1/phone-invites", createCall.url)
        assertEquals("Bearer tok", createCall.headers["Authorization"])
        assertEquals("+919876543210", JsonParser.parseString(createCall.body!!).asJsonObject.get("phone").asString)
        http.responder = { SplitHttpResponse(400, """{"error":"own_number"}""") }
        assertEquals(SplitApiResult.Failure(SplitApiError.OwnNumber), api.createPhoneInvite("tok", "g1", "+919876543210"))
        http.responder = { SplitHttpResponse(429, """{"error":"rate_limited","retryAfterSec":3600}""") }
        assertEquals(
            SplitApiResult.Failure(SplitApiError.RateLimited(3600)),
            api.createPhoneInvite("tok", "g1", "+919876543210"),
        )

        http.responder = {
            SplitHttpResponse(
                200,
                """{"invites":[{"id":"i1","groupName":"","invitedBy":"Rahul","people":3,"createdAtMs":500},{"bad":1}, "x"]}""",
            )
        }
        assertEquals(
            listOf(SplitPhoneInvite("i1", "", "Rahul", 3, 500)),
            api.phoneInvites("tok").ok(),
        )
        assertEquals("GET", http.calls.last().method)
        assertEquals("https://split.test/v1/phone-invites", http.calls.last().url)
        assertEquals("Bearer tok", http.calls.last().headers["Authorization"])

        http.responder = { SplitHttpResponse(200, """{"groupId":"g1"}""") }
        assertEquals("g1", api.acceptPhoneInvite("tok", "i1").ok())
        assertEquals("POST", http.calls.last().method)
        assertEquals("https://split.test/v1/phone-invites/i1/accept", http.calls.last().url)
        assertEquals("Bearer tok", http.calls.last().headers["Authorization"])
        http.responder = { SplitHttpResponse(409, """{"error":"group_full"}""") }
        assertEquals(SplitApiResult.Failure(SplitApiError.GroupFull), api.acceptPhoneInvite("tok", "i1"))
        http.responder = { SplitHttpResponse(404, """{"error":"bad_invite"}""") }
        assertEquals(SplitApiResult.Failure(SplitApiError.BadInvite), api.acceptPhoneInvite("tok", "i1"))

        http.responder = { SplitHttpResponse(200, """{"ok":true}""") }
        assertEquals(SplitApiResult.Ok(Unit), api.declinePhoneInvite("tok", "i1"))
        assertEquals("POST", http.calls.last().method)
        assertEquals("https://split.test/v1/phone-invites/i1/decline", http.calls.last().url)
        assertEquals("Bearer tok", http.calls.last().headers["Authorization"])
    }

    @Test
    fun `join choices send canChoose and parse choose member errors`() = runBlocking {
        val http = FakeHttp()
        val api = SplitApi("https://split.test", http)

        http.responder = {
            SplitHttpResponse(
                409,
                """{"error":"choose_member","candidates":[{"id":"m1","name":"Asha"},{"bad":1},{"id":"m2","name":"Bala"}]}""",
            )
        }
        assertEquals(
            SplitApiResult.Failure(
                SplitApiError.ChooseMember(
                    listOf(SplitJoinCandidate("m1", "Asha"), SplitJoinCandidate("m2", "Bala")),
                ),
            ),
            api.joinInvite("tok", sampleCode),
        )
        val defaultBody = JsonParser.parseString(http.calls.last().body!!).asJsonObject
        assertTrue(defaultBody.get("canChoose").asBoolean)
        assertNull(defaultBody.get("memberId"))
        assertNull(defaultBody.get("asNew"))

        http.responder = { SplitHttpResponse(200, """{"groupId":"g1"}""") }
        assertEquals("g1", api.joinInvite("tok", sampleCode, SplitJoinChoice(canChoose = true, memberId = "m2")).ok())
        val chosenBody = JsonParser.parseString(http.calls.last().body!!).asJsonObject
        assertTrue(chosenBody.get("canChoose").asBoolean)
        assertEquals("m2", chosenBody.get("memberId").asString)
        assertNull(chosenBody.get("asNew"))

        assertEquals("g1", api.joinInvite("tok", sampleCode, SplitJoinChoice(canChoose = true, asNew = true)).ok())
        val newBody = JsonParser.parseString(http.calls.last().body!!).asJsonObject
        assertTrue(newBody.get("canChoose").asBoolean)
        assertTrue(newBody.get("asNew").asBoolean)
        assertNull(newBody.get("memberId"))

        assertEquals("g1", api.acceptPhoneInvite("tok", "i1").ok())
        val acceptBody = JsonParser.parseString(http.calls.last().body!!).asJsonObject
        assertTrue(acceptBody.get("canChoose").asBoolean)

        http.responder = {
            SplitHttpResponse(409, """{"error":"choose_member","candidates":[{"id":"m9","name":"Rahul"}]}""")
        }
        assertEquals(
            SplitApiResult.Failure(SplitApiError.ChooseMember(listOf(SplitJoinCandidate("m9", "Rahul")))),
            api.acceptPhoneInvite("tok", "i1"),
        )

        http.responder = { SplitHttpResponse(200, """{"ok":true}""") }
        assertEquals(
            SplitApiResult.Ok(Unit),
            api.createPhoneInvite("tok", "g1", "+919800000002", "m1"),
        )
        val inviteBody = JsonParser.parseString(http.calls.last().body!!).asJsonObject
        assertEquals("+919800000002", inviteBody.get("phone").asString)
        assertEquals("m1", inviteBody.get("memberId").asString)

        http.responder = { SplitHttpResponse(400, """{"error":"bad_member"}""") }
        assertEquals(
            SplitApiResult.Failure(SplitApiError.BadMember),
            api.createPhoneInvite("tok", "g1", "+919800000002", "missing"),
        )
    }

    @Test
    fun `invite code parsing accepts only the two link shapes`() {
        val code = "0aZ9".repeat(5) + "Ab"
        assertEquals(22, code.length)
        assertTrue(isValidSplitInviteCode(code))
        assertEquals(code, splitInviteCodeFromUri("track://join/$code"))
        assertEquals(code, splitInviteCodeFromUri("https://track-split.rahulnixonbit.workers.dev/i/$code"))
        assertEquals(code, splitInviteCodeFromUri("HTTPS://TRACK-SPLIT.RAHULNIXONBIT.WORKERS.DEV/i/$code"))
        assertEquals(code, splitInviteCodeFromUri(" TRACK://JOIN/$code "))

        assertNull(splitInviteCodeFromUri(null))
        assertNull(splitInviteCodeFromUri(""))
        assertNull(splitInviteCodeFromUri("not a uri"))
        assertNull(splitInviteCodeFromUri("track://join/${code.dropLast(1)}"))
        assertNull(splitInviteCodeFromUri("track://join/${code}A"))
        assertNull(splitInviteCodeFromUri("track://join/${code.dropLast(1)}-"))
        assertNull(splitInviteCodeFromUri("track://join/${code.dropLast(1)}_"))
        assertNull(splitInviteCodeFromUri("track://join/$code/extra"))
        assertNull(splitInviteCodeFromUri("track://join/$code?x=1"))
        assertNull(splitInviteCodeFromUri("track://join/$code#frag"))
        assertNull(splitInviteCodeFromUri("track://other/$code"))
        assertNull(splitInviteCodeFromUri("http://track-split.rahulnixonbit.workers.dev/i/$code"))
        assertNull(splitInviteCodeFromUri("https://evil.test/i/$code"))
        assertNull(splitInviteCodeFromUri("https://track-split.rahulnixonbit.workers.dev/x/$code"))
        assertNull(splitInviteCodeFromUri("https://track-split.rahulnixonbit.workers.dev/i/"))
        assertNull(splitInviteCodeFromUri("track://join/"))
        assertFalse(isValidSplitInviteCode("short"))
        assertFalse(isValidSplitInviteCode("a".repeat(21)))
        assertFalse(isValidSplitInviteCode("a".repeat(23)))
        assertFalse(isValidSplitInviteCode("a".repeat(21) + "-"))
    }

    @Test
    fun `push token endpoints send the fcm token and delete with bearer auth`() = runBlocking {
        val http = FakeHttp()
        val api = SplitApi("https://split.test", http)
        http.responder = { SplitHttpResponse(200, """{"ok":true}""") }

        assertEquals(SplitApiResult.Ok(Unit), api.putPushToken("tok", "fcm-token-0123456789abcdef"))
        val put = http.calls.last()
        assertEquals("PUT", put.method)
        assertEquals("https://split.test/v1/push-token", put.url)
        assertEquals("Bearer tok", put.headers["Authorization"])
        val body = JsonParser.parseString(put.body!!).asJsonObject
        assertEquals("fcm-token-0123456789abcdef", body.get("token").asString)

        assertEquals(SplitApiResult.Ok(Unit), api.deletePushToken("tok"))
        val delete = http.calls.last()
        assertEquals("DELETE", delete.method)
        assertEquals("https://split.test/v1/push-token", delete.url)
        assertEquals("Bearer tok", delete.headers["Authorization"])
        assertNull(delete.body)
    }

    @Test
    fun `notification copy has no amounts and groups several entries`() {
        val single = splitGroupNotificationCopy("Goa trip", listOf("Bala added Taxi in Goa trip"))
        assertEquals("Shared groups", single.title)
        assertEquals("Bala added Taxi in Goa trip", single.text)
        assertEquals(listOf("Bala added Taxi in Goa trip"), single.lines)

        val direct = splitGroupNotificationCopy("", listOf("Bala added Taxi"))
        assertEquals("Bala added Taxi", direct.text)

        val several = splitGroupNotificationCopy(
            "Goa trip",
            listOf("Bala added Taxi in Goa trip", "Bala added Cab in Goa trip"),
        )
        assertEquals("Shared groups", several.title)
        assertEquals("2 changes in Goa trip", several.text)
        assertEquals(2, several.lines.size)
        assertTrue((several.lines + several.text + several.title).none { "₹" in it || "Paise" in it || "paise" in it })
    }

    @Test
    fun `backup rules exclude split account and pending phone files and manifest keeps invite links`() {
        val backup = File("src/main/res/xml/backup_rules.xml").readText()
        val extraction = File("src/main/res/xml/data_extraction_rules.xml").readText()
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val buildGradle = File("build.gradle.kts").readText()
        val schema21 = File("schemas/app.track.app.TrackDatabase/21.json")
        val accountFile = SPLIT_ACCOUNT_PREFS + ".xml"
        val pendingPhoneFile = SPLIT_PENDING_PHONE_PREFS + ".xml"
        val pushFile = SPLIT_PUSH_PREFS + ".xml"

        assertEquals(4, Regex("<exclude ").findAll(backup).count())
        assertTrue("""<exclude domain="sharedpref" path="$accountFile" />""" in backup)
        assertTrue("""<exclude domain="sharedpref" path="$pendingPhoneFile" />""" in backup)
        assertTrue("""<exclude domain="sharedpref" path="gmail_state.xml" />""" in backup)
        assertTrue("""<exclude domain="sharedpref" path="$pushFile" />""" in backup)
        assertFalse("<include" in backup)
        assertEquals(8, Regex("<exclude ").findAll(extraction).count())
        assertEquals(2, Regex("""<exclude domain="sharedpref" path="$accountFile" />""").findAll(extraction).count())
        assertEquals(2, Regex("""<exclude domain="sharedpref" path="$pendingPhoneFile" />""").findAll(extraction).count())
        assertEquals(2, Regex("""<exclude domain="sharedpref" path="gmail_state.xml" />""").findAll(extraction).count())
        assertEquals(2, Regex("""<exclude domain="sharedpref" path="$pushFile" />""").findAll(extraction).count())
        assertFalse("<include" in extraction)
        assertTrue("<cloud-backup>" in extraction && "<device-transfer>" in extraction)

        assertTrue("""android:fullBackupContent="@xml/backup_rules"""" in manifest)
        assertTrue("""android:dataExtractionRules="@xml/data_extraction_rules"""" in manifest)
        assertTrue("""android:name="android.permission.INTERNET"""" in manifest)
        assertTrue("""android:scheme="track" android:host="join"""" in manifest)
        assertTrue("""android:autoVerify="true"""" in manifest)
        assertTrue("""android:host="track-split.rahulnixonbit.workers.dev"""" in manifest)
        assertTrue("""android:pathPrefix="/i/"""" in manifest)

        assertTrue("SPLIT_API_URL" in buildGradle)
        assertTrue("https://track-split.rahulnixonbit.workers.dev" in buildGradle)
        assertTrue(schema21.exists())
        val schemaText = schema21.readText()
        assertTrue("\"version\": 21" in schemaText)
        assertTrue("split_sync_state" in schemaText)
        assertNotNull(File("schemas/app.track.app.TrackDatabase/20.json").takeIf { it.exists() })
    }

    private fun <T> SplitApiResult<T>.ok(): T = when (this) {
        is SplitApiResult.Ok -> value
        is SplitApiResult.Failure -> error("Expected Ok but was Failure($error)")
    }
}
