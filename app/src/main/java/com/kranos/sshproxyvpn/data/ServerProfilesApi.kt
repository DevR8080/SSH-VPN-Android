package com.kranos.sshproxyvpn.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class ServerProfilesApi(
    private val defaultUrl: String = DEFAULT_URL
) {
    fun load(urlString: String = defaultUrl): List<ServerProfile> {
        require(urlString.isNotBlank()) { "Server JSON URL is required" }

        val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            doInput = true
            useCaches = false
            setRequestProperty("Accept", "application/json")
        }

        return try {
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { reader -> reader.readText() }
            }.orEmpty()

            if (status !in 200..299) {
                throw IllegalStateException("Server list request failed with HTTP $status")
            }

            parse(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(body: String): List<ServerProfile> {
        val root = body.trim()
        val array = when {
            root.startsWith("[") -> JSONArray(root)
            root.startsWith("{") -> {
                val obj = JSONObject(root)
                when {
                    obj.optJSONArray("servers") != null -> obj.getJSONArray("servers")
                    obj.optJSONArray("profiles") != null -> obj.getJSONArray("profiles")
                    obj.optJSONArray("data") != null -> obj.getJSONArray("data")
                    else -> JSONArray().put(obj)
                }
            }
            else -> throw IllegalArgumentException("Server list is not valid JSON")
        }

        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val host = item.optString("host")
                    .ifBlank { item.optString("address") }
                    .ifBlank { item.optString("server") }
                if (host.isBlank()) continue

                val port = when {
                    item.has("port") -> item.optInt("port", 22)
                    item.has("sshPort") -> item.optInt("sshPort", 22)
                    else -> 22
                }

                val location = item.optString("location")
                    .ifBlank { item.optString("country") }
                    .ifBlank { item.optString("region") }
                    .ifBlank { "Server ${index + 1}" }

                val name = item.optString("name")
                    .ifBlank { item.optString("title") }
                    .ifBlank { location }

                val id = item.optString("id")
                    .ifBlank { "$host:$port" }

                add(
                    ServerProfile(
                        id = id,
                        name = name,
                        location = location,
                        host = host,
                        sshPort = port.coerceIn(1, 65535),
                        dns = item.optString("dns", "1.1.1.1"),
                        mtu = item.optInt("mtu", 1500).coerceIn(576, 9000)
                    )
                )
            }
        }
    }

    companion object {
        // Replace this with your hosted JSON URL. The app also lets you change it in Settings.
        const val DEFAULT_URL = "https://example.com/ssh-servers.json"
    }
}
