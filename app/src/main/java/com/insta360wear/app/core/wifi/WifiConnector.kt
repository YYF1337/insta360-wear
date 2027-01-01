package com.insta360wear.app.core.wifi

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Joins the camera Wi-Fi hotspot using the credentials returned over BLE.
 * Uses the legacy WifiManager network API (available on API 27 devices).
 */
object WifiConnector {
    private const val TAG = "InstaWearWifi"

    /** Whether the running device's Wi-Fi hardware supports the 5 GHz band. */
    fun is5GhzSupported(ctx: Context): Boolean = runCatching {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        wm.is5GHzBandSupported
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    suspend fun connect(ctx: Context, ssid: String, password: String, timeoutMs: Long = 20_000): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                Log.d(TAG, "connect ssid=$ssid wifiEnabled=${wm.isWifiEnabled}")
                if (!wm.isWifiEnabled) {
                    @Suppress("DEPRECATION")
                    val requested = runCatching { wm.isWifiEnabled = true }.getOrDefault(false)
                    Log.d(TAG, "setWifiEnabled returned=$requested")
                    val quickDeadline = System.currentTimeMillis() + 2000
                    while (!wm.isWifiEnabled && System.currentTimeMillis() < quickDeadline) delay(300)
                    if (!wm.isWifiEnabled) {
                        // Some ROMs block app-level Wi-Fi toggling; ask the system Wi-Fi panel
                        // to be shown and wait for the user to turn Wi-Fi on.
                        Log.d(TAG, "opening system Wi-Fi settings to enable Wi-Fi")
                        val intent = android.content.Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { ctx.applicationContext.startActivity(intent) }
                        val waitDeadline = System.currentTimeMillis() + 30_000
                        while (!wm.isWifiEnabled && System.currentTimeMillis() < waitDeadline) delay(500)
                        Log.d(TAG, "wifiEnabled after settings=${wm.isWifiEnabled}")
                    }
                    delay(800)
                }
                @Suppress("DEPRECATION")
                val wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "InstaWear:join")
                runCatching { wifiLock.acquire() }
                val quotedSsid = "\"$ssid\""
                val quotedPwd = "\"$password\""
                val existing = wm.configuredNetworks?.firstOrNull { it.SSID == quotedSsid || it.SSID == ssid }
                val netId: Int
                if (existing != null) {
                    netId = existing.networkId
                    if (existing.preSharedKey != quotedPwd) {
                        existing.preSharedKey = quotedPwd
                        existing.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
                        @Suppress("DEPRECATION")
                        wm.updateNetwork(existing)
                    }
                } else {
                    val cfg = WifiConfiguration().apply {
                        SSID = quotedSsid
                        preSharedKey = quotedPwd
                        allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
                        allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.OPEN)
                        allowedProtocols.set(WifiConfiguration.Protocol.WPA)
                        allowedProtocols.set(WifiConfiguration.Protocol.RSN)
                    }
                    @Suppress("DEPRECATION")
                    val id = wm.addNetwork(cfg)
                    if (id == -1) throw IllegalStateException("Unable to add camera Wi-Fi network")
                    Log.d(TAG, "added network id=$id")
                    netId = id
                }
                @Suppress("DEPRECATION")
                wm.disconnect()
                delay(300)
                val en = wm.enableNetwork(netId, true)
                @Suppress("DEPRECATION")
                wm.saveConfiguration()
                @Suppress("DEPRECATION")
                wm.reconnect()
                Log.d(TAG, "enableNetwork=$en netId=$netId")

                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    @Suppress("DEPRECATION")
                    val info = wm.connectionInfo
                    @Suppress("DEPRECATION")
                    val connectedSsid = info?.ssid
                    @Suppress("DEPRECATION")
                    val ip = info?.ipAddress ?: 0
                    if ((connectedSsid == quotedSsid || connectedSsid == ssid) && ip != 0) {
                        Log.d(TAG, "joined $ssid ip=${info?.ipAddress}")
                        runCatching { wifiLock.release() }
                        return@runCatching ssid
                    }
                    delay(500)
                }
                Log.w(TAG, "join timed out, last info=${wm.connectionInfo?.ssid} enabled=${wm.isWifiEnabled}")
                throw IllegalStateException("Joining camera Wi-Fi timed out")
            }
        }
}
