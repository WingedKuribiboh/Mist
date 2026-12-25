package com.mist.launcher.data

import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Signing in to Steam with a QR code, the way Steam's own mobile sign-in works: Mist shows a code, the Steam app on
 * your phone approves it, and Steam hands back tokens. The password is never typed into or seen by Mist.
 */
object SteamAuth {
    class Session(val clientId: ULong, val challengeUrl: String, val requestId: ByteArray, val intervalMs: Long)

    class Tokens(val refresh: String, val access: String)

    private const val BASE = "https://api.steampowered.com"

    private fun varint(value: ULong): ByteArray {
        var n = value
        val out = java.io.ByteArrayOutputStream()
        while (true) {
            val low = (n and 0x7fu).toInt()
            n = n shr 7
            if (n == 0uL) { out.write(low); break }
            out.write(low or 0x80)
        }
        return out.toByteArray()
    }

    private fun bytesField(tag: Int, data: ByteArray) = byteArrayOf(tag.toByte()) + varint(data.size.toULong()) + data

    private fun post(service: String, method: String, body: ByteArray): JSONObject {
        val form = "input_protobuf_encoded=" + URLEncoder.encode(Base64.encodeToString(body, Base64.NO_WRAP), "UTF-8")
        val conn = URL("$BASE/$service/$method/v1/?format=json").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.setRequestProperty("User-Agent", "Mist")
        try {
            conn.outputStream.use { it.write(form.toByteArray()) }
            if (conn.responseCode != 200) {
                val err = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                throw IOException("Steam answered ${conn.responseCode}.${if (err.isNullOrEmpty()) "" else " $err"}")
            }
            val whole = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            return whole.optJSONObject("response") ?: whole
        } finally {
            conn.disconnect()
        }
    }

    /** Starts a sign-in and returns the address to show as a QR code. */
    fun begin(): Session {
        // device_friendly_name = "Mist", platform_type = web browser
        val reply = post("IAuthenticationService", "BeginAuthSessionViaQR", bytesField(0x0a, "Mist".toByteArray()) + byteArrayOf(0x10, 0x02))
        val challenge = reply.optString("challenge_url")
        if (challenge.isEmpty()) throw IOException("Steam didn't start a sign-in.")
        return Session(
            reply.getString("client_id").toULong(), challenge, Base64.decode(reply.getString("request_id"), Base64.DEFAULT),
            reply.optLong("interval", 5) * 1000,
        )
    }

    /** The tokens once the phone has approved the sign-in, null while it is still waiting. */
    fun poll(session: Session): Tokens? {
        val body = byteArrayOf(0x08) + varint(session.clientId) + bytesField(0x12, session.requestId)
        val reply = post("IAuthenticationService", "PollAuthSessionStatus", body)
        val refresh = reply.optString("refresh_token")
        if (refresh.isEmpty()) return null
        return Tokens(refresh, reply.optString("access_token"))
    }

    private fun claims(jwt: String): JSONObject =
        JSONObject(String(Base64.decode(jwt.split('.')[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)))

    /** The SteamID64 the sign-in's token (refresh or access, either carries it) belongs to. */
    fun steamId(token: String): String = claims(token).getString("sub")

    /** A fresh access token from the long-lived refresh token, so syncing later needs no new scan. */
    fun accessFrom(refresh: String): String {
        val steamId = claims(refresh).getString("sub").toULong()
        val body = bytesField(0x0a, refresh.toByteArray()) + byteArrayOf(0x11) +
            java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(steamId.toLong()).array()
        val reply = post("IAuthenticationService", "GenerateAccessTokenForApp", body)
        return reply.optString("access_token").ifEmpty {
            throw IOException("Steam wouldn't renew the sign-in: $reply")
        }
    }

    /** Every game the account owns, by name. */
    fun owned(access: String): List<SteamGame> {
        val steamId = claims(access).getString("sub")
        val url = "$BASE/IPlayerService/GetOwnedGames/v1/?access_token=${URLEncoder.encode(access, "UTF-8")}&steamid=$steamId" +
            "&include_appinfo=1&include_played_free_games=1&format=json"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            if (conn.responseCode != 200) throw IOException("Steam answered ${conn.responseCode}.")
            val list = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optJSONObject("response")?.optJSONArray("games")
            return (0 until (list?.length() ?: 0)).mapNotNull { i ->
                val o = list!!.getJSONObject(i)
                val id = o.optInt("appid")
                val name = o.optString("name")
                if (id > 0 && name.isNotEmpty()) SteamGame(id, name, 0) else null
            }
        } finally {
            conn.disconnect()
        }
    }
}
