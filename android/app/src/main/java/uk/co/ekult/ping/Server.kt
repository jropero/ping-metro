package uk.co.ekult.ping

import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.serialization.SerializationException

private const val SEND_URL = "https://ekult.co.uk/ping/ping.php"
private const val READ_URL = "https://ekult.co.uk/ping/reports.php"
private const val TIMEOUT_MS = 15_000

fun upload(token: String, body: String): SendResult {
    val connection = URL(SEND_URL).openConnection() as HttpURLConnection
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
        if (status != 200) Log.w(TAG, "server answered $status")
        sendResultOf(status)
    } catch (e: IOException) {
        Log.w(TAG, "could not send: ${e.javaClass.simpleName}")
        SendResult.UNREACHABLE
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
                Log.w(TAG, "server answered $status")
                Fetched.Failed
            }
        }
    } catch (e: IOException) {
        Log.w(TAG, "could not read: ${e.javaClass.simpleName}")
        Fetched.Failed
    } catch (e: SerializationException) {
        // The message would quote the answer, with positions in it.
        Log.w(TAG, "unexpected answer from the server")
        Fetched.Failed
    } finally {
        connection.disconnect()
    }
}
