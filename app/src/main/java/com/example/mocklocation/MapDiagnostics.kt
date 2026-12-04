package com.example.mocklocation

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.google.android.gms.common.GoogleApiAvailability
import java.security.MessageDigest

/** Reports the identity of the installed APK, not the developer machine's default keystore. */
object MapDiagnostics {
    @Suppress("DEPRECATION")
    fun report(context: Context): String {
        val fingerprints = try {
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                context.packageManager.getPackageInfo(context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
            } else {
                context.packageManager.getPackageInfo(context.packageName,
                    PackageManager.GET_SIGNATURES).signatures
            }
            signatures?.joinToString("\n") {
                MessageDigest.getInstance("SHA-1").digest(it.toByteArray())
                    .joinToString(":") { byte -> "%02X".format(byte.toInt() and 0xff) }
            } ?: context.getString(R.string.diagnostic_unknown)
        } catch (_: Exception) { context.getString(R.string.diagnostic_unknown) }
        val key = context.packageManager.getApplicationInfo(context.packageName,
            PackageManager.GET_META_DATA).metaData?.getString("com.google.android.geo.API_KEY").orEmpty()
        val network = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val validated = network.getNetworkCapabilities(network.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val services = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        return context.getString(R.string.map_diagnostic_report,
            context.packageName, fingerprints,
            if (key.isNotBlank()) context.getString(R.string.diagnostic_key_present, key.takeLast(4))
                else context.getString(R.string.diagnostic_key_missing),
            context.getString(if (validated) R.string.diagnostic_network_validated else R.string.diagnostic_network_unvalidated),
            services.toString())
    }
}
