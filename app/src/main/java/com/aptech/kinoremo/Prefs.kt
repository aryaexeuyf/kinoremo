package com.aptech.kinoremo

import android.content.Context
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.random.Random

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("kinoremo_cfg", Context.MODE_PRIVATE)

    var port: Int
        get() = sp.getInt("port", 8080)
        set(v) = sp.edit().putInt("port", v).apply()

    /** Local web server — forced off in cloud-only mode */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(v) = sp.edit().putBoolean("enabled", v).apply()

    var cloudEnabled: Boolean
        get() = sp.getBoolean("cloud", true)
        set(v) = sp.edit().putBoolean("cloud", v).apply()

    val pin: String
        get() = sp.getString("pin", null) ?: newPin()

    fun newPin(): String {
        val p = Random.nextInt(100000, 1000000).toString()
        sp.edit().putString("pin", p).apply()
        return p
    }

    /** Pairing code from Fetchly web (same Firebase device path key) */
    fun setPin(code: String): Boolean {
        val c = code.trim().filter { it.isLetterOrDigit() }
        if (c.length < 4 || c.length > 32) return false
        sp.edit().putString("pin", c).apply()
        return true
    }

    companion object {
        fun localIps(): List<String> = try {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .map { it.hostAddress ?: "" }
                .filter { it.isNotEmpty() }
        } catch (_: Exception) { emptyList() }
    }
}
