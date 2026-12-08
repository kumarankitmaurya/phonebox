package net.oxog.phonebox.deskpanel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Tells the panel and the clipboard bridge when the phone's network or its USB data link changes, so they try the
 * computer again at once instead of waiting out their back-off (up to 30 s for the panel, a minute for the bridge).
 * Event-driven: a network callback and the USB_STATE broadcast, no polling. [onChange] runs on the main thread, once
 * the events have been quiet for [debounceMs] (a Wi-Fi switch brings several in a row). Not shared: each user starts
 * and stops its own. Does nothing while the user turned automatic reconnection off ([AgentLink.autoReconnect]).
 */
class ConnectionEvents(
    private val context: Context,
    private val debounceMs: Long = 1_000,
    private val onChange: (reason: String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var usbReceiver: BroadcastReceiver? = null
    private var usbUp: Boolean? = null // the last USB_STATE seen; the first one (sticky, on registering) only sets it
    private var pending: String? = null
    private var started = false
    private val fire = Runnable {
        val reason = pending ?: return@Runnable
        pending = null
        if (started && AgentLink.autoReconnect(context)) onChange(reason)
    }

    /** Main thread only, like [stop]. */
    fun start() {
        if (started) return
        started = true
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm != null) {
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = changed("network")
                override fun onLost(network: Network) = changed("network")
            }
            try {
                cm.registerNetworkCallback(NetworkRequest.Builder().build(), cb)
                callback = cb
            } catch (e: RuntimeException) {
                // a SecurityException on some vendor builds, or too many callbacks: the timers still reconnect
                Log.w("PhoneBox", "connection events: no network callback (${e.javaClass.simpleName})")
            }
        }
        val usb = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val up = usbLinkUp(intent?.getBooleanExtra("connected", false) == true, intent?.getBooleanExtra("configured", false) == true)
                val before = usbUp
                usbUp = up
                if (before != null && before != up) changed(if (up) "usb-plugged" else "usb-unplugged")
            }
        }
        val filter = IntentFilter("android.hardware.usb.action.USB_STATE")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) context.registerReceiver(usb, filter, Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(usb, filter)
        usbReceiver = usb
    }

    fun stop() {
        if (!started) return
        started = false
        main.removeCallbacks(fire)
        pending = null
        callback?.let { cb ->
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            try { cm?.unregisterNetworkCallback(cb) } catch (_: RuntimeException) {}
        }
        callback = null
        usbReceiver?.let { try { context.unregisterReceiver(it) } catch (_: IllegalArgumentException) {} }
        usbReceiver = null
        usbUp = null
    }

    // network callbacks arrive on a binder thread: everything else happens on the main thread
    private fun changed(reason: String) {
        main.post {
            if (!started) return@post
            pending = reason
            main.removeCallbacks(fire)
            main.postDelayed(fire, debounceMs)
        }
    }

    companion object {
        /** The USB data link is up: the host has enumerated the phone ("configured"), or at least it is connected to one. */
        fun usbLinkUp(connected: Boolean, configured: Boolean): Boolean = connected || configured
    }
}
