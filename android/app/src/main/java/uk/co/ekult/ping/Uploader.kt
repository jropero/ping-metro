package uk.co.ekult.ping

import android.util.Log
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

private const val ENDPOINT = "https://ekult.co.uk/ping/ping.php"
private const val TIMEOUT_MS = 15_000

fun upload(token: String, body: String): SendResult {
    val connection = URL(ENDPOINT).openConnection() as HttpURLConnection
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
