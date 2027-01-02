package com.insta360wear.app.core.wifi

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.provider.Settings
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL

/** Route only camera traffic to the local-only AP. Always release the system network request. */
class CameraNetwork(
    private val network: Network? = null,
    private val release: () -> Unit = {},
) : Closeable {
    fun newSocket(): Socket = network?.socketFactory?.createSocket() ?: Socket()
    fun resolve(host: String): InetAddress = network?.getByName(host) ?: InetAddress.getByName(host)
    fun open(url: URL): HttpURLConnection = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
    override fun close() = release()
}

object WifiConnector {
    /** A local-only camera hotspot may coexist with a cellular or paired-phone default route. */
    @Suppress("DEPRECATION")
    fun cameraRoute(ctx: Context): Network? = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        cm.allNetworks.firstOrNull { network ->
            cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                cm.getLinkProperties(network)?.linkAddresses?.any { link ->
                    link.address.hostAddress?.startsWith("192.168.42.") == true
                } == true
        }
    }.getOrNull()

    fun is5GhzSupported(ctx: Context): Boolean =
        ctx.applicationContext.getSystemService(WifiManager::class.java)?.is5GHzBandSupported == true

    fun isEnabled(ctx: Context): Boolean = runCatching {
        ctx.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true
    }.getOrDefault(false)

    fun openSettings(ctx: Context): Boolean {
        val actions = buildList {
            if (Build.VERSION.SDK_INT >= 29) add(Settings.Panel.ACTION_WIFI)
            add(Settings.ACTION_WIFI_SETTINGS)
            add(Settings.ACTION_WIRELESS_SETTINGS)
        }
        return actions.any { action ->
            runCatching { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }

    suspend fun connect(ctx: Context, ssid: String, password: String): CameraNetwork {
        require(ssid.isNotBlank() && ssid.toByteArray().size <= 32 && ssid.none { it.isISOControl() })
        val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java) ?: error("Wi-Fi unavailable")
        if (!wifi.isWifiEnabled) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < 29) {
                runCatching { wifi.isWifiEnabled = true }
                withTimeoutOrNull(2500) { while (!wifi.isWifiEnabled) delay(200) }
            }
            if (!wifi.isWifiEnabled) {
                check(openSettings(ctx)) { "Turn on Wi-Fi and try again" }
                withTimeoutOrNull(30000) { while (!wifi.isWifiEnabled) delay(400) }
                    ?: error("Turn on Wi-Fi and try again")
            }
        }
        return if (Build.VERSION.SDK_INT >= 29) requestNetwork(ctx, ssid, password)
            else withContext(Dispatchers.IO) {
                joinLegacy(wifi, ssid, password)
                CameraNetwork(cameraRoute(ctx))
            }
    }

    @RequiresApi(29)
    @SuppressLint("MissingPermission")
    private suspend fun requestNetwork(ctx: Context, ssid: String, password: String): CameraNetwork {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val spec = WifiNetworkSpecifier.Builder().setSsid(ssid).apply {
            if (password.isNotEmpty()) setWpa2Passphrase(password)
        }.build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()
        val result = CompletableDeferred<Network>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { result.complete(network) }
            override fun onUnavailable() { result.completeExceptionally(IOException("Camera Wi-Fi unavailable")) }
        }
        cm.requestNetwork(request, callback, 45000)
        fun release() { runCatching { cm.unregisterNetworkCallback(callback) } }
        return try {
            val network = withTimeoutOrNull(46000) { result.await() } ?: error("Joining camera Wi-Fi timed out")
            CameraNetwork(network, ::release)
        } catch (e: Exception) {
            release()
            throw e
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private suspend fun joinLegacy(wm: WifiManager, ssid: String, password: String) {
        fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val name = quote(ssid)
        fun joined(): Boolean {
            val info = wm.connectionInfo ?: return false
            return (info.ssid == name || info.ssid == ssid) && info.ipAddress != 0
        }
        if (joined()) return
        val existing = wm.configuredNetworks?.find { it.SSID == name || it.SSID == ssid }
        val config = WifiConfiguration().apply {
            SSID = name
            if (password.isEmpty()) {
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            } else {
                preSharedKey = quote(password)
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
            }
        }
        val id = if (existing == null) wm.addNetwork(config) else {
            config.networkId = existing.networkId
            // ROMs may forbid editing a network created in system settings.
            if (password.isNotEmpty()) wm.updateNetwork(config)
            existing.networkId
        }
        check(id != -1 && wm.enableNetwork(id, true)) { "Unable to join camera Wi-Fi" }
        wm.reconnect()
        withTimeoutOrNull(20000) { while (!joined()) delay(400) } ?: error("Joining camera Wi-Fi timed out")
    }
}
