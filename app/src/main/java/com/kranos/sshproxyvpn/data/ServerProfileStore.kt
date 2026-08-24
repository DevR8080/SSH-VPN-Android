package com.kranos.sshproxyvpn.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class ServerProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("ssh_proxy_vpn_server_profiles", Context.MODE_PRIVATE)

    fun getUrl(): String = prefs.getString(KEY_URL, ServerProfilesApi.DEFAULT_URL) ?: ServerProfilesApi.DEFAULT_URL

    fun setUrl(url: String) {
        prefs.edit().putString(KEY_URL, url.trim()).apply()
    }

    fun loadProfiles(): List<ServerProfile> {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    add(
                        ServerProfile(
                            id = item.optString("id"),
                            name = item.optString("name"),
                            location = item.optString("location"),
                            host = item.optString("host"),
                            sshPort = item.optInt("sshPort", 22),
                            dns = item.optString("dns", "1.1.1.1"),
                            mtu = item.optInt("mtu", 1500)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveProfiles(profiles: List<ServerProfile>) {
        val array = JSONArray()
        profiles.forEach { profile ->
            array.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("name", profile.name)
                    .put("location", profile.location)
                    .put("host", profile.host)
                    .put("sshPort", profile.sshPort)
                    .put("dns", profile.dns)
                    .put("mtu", profile.mtu)
            )
        }
        prefs.edit().putString(KEY_PROFILES, array.toString()).apply()
    }

    fun getSelectedId(): String? = prefs.getString(KEY_SELECTED_ID, null)

    fun setSelectedId(id: String) {
        prefs.edit().putString(KEY_SELECTED_ID, id).apply()
    }

    companion object {
        private const val KEY_URL = "url"
        private const val KEY_PROFILES = "profiles"
        private const val KEY_SELECTED_ID = "selectedId"
    }
}
