package ch.threema.app.services

import android.content.Context
import android.net.ConnectivityManager
import androidx.core.content.getSystemService

class DeviceService(
    private val appContext: Context,
) {
    fun isOnline(): Boolean =
        appContext.getSystemService<ConnectivityManager>()?.activeNetworkInfo?.isConnectedOrConnecting == true
}
