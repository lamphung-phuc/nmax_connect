package com.lampp.nmaxconnect.core.bike

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * The bike as a companion device, like a watch or earbuds: one system "Pair" dialog, no permission page. Companion
 * apps may start their services (and screens) from the background; the experiment is whether Android then also lets
 * the bike-started link use location, so the dash shows the map without the app being opened.
 */
object BikeCompanion {
    private const val TAG = "BikeCompanion"

    @Suppress("DEPRECATION") // associations: the pre-33 list of MAC strings
    fun isPaired(context: Context, mac: String): Boolean {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.myAssociations.any { it.deviceMacAddress?.toString().equals(mac, ignoreCase = true) }
        } else {
            cdm.associations.any { it.equals(mac, ignoreCase = true) }
        }
    }

    /** Asks the system for the pairing dialog; [launch] shows it (an Activity result launcher). Bonded bikes show up without a scan. */
    fun pair(context: Context, mac: String, launch: (IntentSender) -> Unit) {
        val cdm = context.getSystemService(CompanionDeviceManager::class.java) ?: return
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(mac).build())
            .setSingleDevice(true)
            .build()
        val callback = object : CompanionDeviceManager.Callback() {
            @Deprecated("API 33 calls onAssociationPending")
            override fun onDeviceFound(chooserLauncher: IntentSender) = launch(chooserLauncher)

            override fun onAssociationPending(intentSender: IntentSender) = launch(intentSender)

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                Log.i(TAG, "paired: ${associationInfo.id}")
            }

            override fun onFailure(error: CharSequence?) {
                Log.w(TAG, "pairing failed: $error")
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            cdm.associate(request, context.mainExecutor, callback)
        } else {
            @Suppress("DEPRECATION")
            cdm.associate(request, callback, Handler(Looper.getMainLooper()))
        }
    }
}
