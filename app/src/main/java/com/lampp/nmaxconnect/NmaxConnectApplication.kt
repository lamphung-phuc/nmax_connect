package com.lampp.nmaxconnect

import com.lampp.nmaxconnect.core.map.MapTileCache
import com.lampp.nmaxconnect.core.navigation.MapBikeBridge
import com.lampp.nmaxconnect.feature.map.MapApplication
import com.lampp.nmaxconnect.feature.map.MapHost
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class NmaxConnectApplication : MapApplication() {
    @Inject lateinit var mapBikeBridge: MapBikeBridge

    override fun onCreate() {
        MapHost.activity = MainActivity::class.java
        super.onCreate()
        MapTileCache.install(this, http)
        mapBikeBridge.run()
    }
}
