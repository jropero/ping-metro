package uk.co.ekult.ping

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val SEND_URL = "https://ekult.co.uk/ping/ping.php"
private const val READ_URL = "https://ekult.co.uk/ping/reports.php"
private const val CLAIM_URL = "https://ekult.co.uk/ping/claim.php"
private const val SETUP_URL = "https://ekult.co.uk/ping/setup.php"
private const val LOG_URL = "https://ekult.co.uk/ping/log.php"
private const val TIMEOUT_MS = 15_000

fun upload(token: String, body: String): SendResult =
    post(SEND_URL, token, body) { status, _ -> sendResultOf(status) } ?: SendResult.UNREACHABLE

/** Registers [key] as this phone's own, with the one-time code of an invitation. */
fun claim(key: String, code: String): Claim = post(CLAIM_URL, key, """{"code":"$code"}""") { status, text ->
    when (status) {
        200 -> runCatching {
            Claim.Ok(Json.parseToJsonElement(text()).jsonObject.getValue("device").jsonPrimitive.content)
        }.getOrDefault(Claim.Failed)
        403, 409, 410 -> Claim.Refused
        else -> Claim.Failed
    }
} ?: Claim.Failed

fun sendSetup(key: String, step: SetupStep): Boolean =
    post(SETUP_URL, key, """{"step":"${step.id}"}""") { status, _ -> status == 200 } ?: false

@Serializable
private data class LogPart(val device: String, val lines: List<LogLine>)

fun sendLog(token: String, device: String, lines: List<LogLine>): SendResult =
    post(LOG_URL, token, Json.encodeToString(LogPart.serializer(), LogPart(device, lines))) { status, _ ->
        sendResultOf(status)
    } ?: SendResult.UNREACHABLE

/** Null when the server could not be reached. */
private fun <T> post(url: String, token: String, body: String, read: (status: Int, text: () -> String) -> T): T? {
    val connection = URL(url).openConnection() as HttpURLConnection
    return try {
        connection.requestMethod = "POST"
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = false
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("X-Ping-Token", token)
        connection.outputStream.use { it.write(body.toByteArray()) }
        val status = connection.responseCode
        if (status != 200) Diary.note("server answered $status")
        read(status) { connection.inputStream.bufferedReader().use { it.readText() } }
    } catch (e: IOException) {
        Diary.note("could not send: ${e.javaClass.simpleName}")
        null
    } finally {
        connection.disconnect()
    }
}

sealed interface Fetched<out T> {
    data class Ok<T>(val data: T) : Fetched<T>
    data object BadToken : Fetched<Nothing>
    data object Failed : Fetched<Nothing>
}

fun fetchLatest(token: String): Fetched<Latest> = fetch(token, "", Latest::parse)

/** Reports from [from] up to but not including [to], Unix seconds, oldest first. */
fun fetchHistory(token: String, device: String, from: Long, to: Long): Fetched<List<StoredReport>> =
    fetch(token, "?device=$device&from=$from&to=$to", ::parseHistory)

private fun <T> fetch(token: String, query: String, parse: (String) -> T): Fetched<T> {
    val connection = URL(READ_URL + query).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.setRequestProperty("X-Ping-Token", token)
        when (val status = connection.responseCode) {
            200 -> Fetched.Ok(parse(connection.inputStream.bufferedReader().use { it.readText() }))
            401 -> Fetched.BadToken
            else -> {
                Diary.note("server answered $status")
                Fetched.Failed
            }
        }
    } catch (e: IOException) {
        Diary.note("could not read: ${e.javaClass.simpleName}")
        Fetched.Failed
    } catch (e: SerializationException) {
        // The message would quote the answer, with positions in it.
        Diary.note("unexpected answer from the server")
        Fetched.Failed
    } finally {
        connection.disconnect()
    }
}
