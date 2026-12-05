package com.lampp.nmaxconnect.core.bike.ccu

import android.util.Log
import com.lampp.nmaxconnect.core.location.GeoPoint
import com.lampp.nmaxconnect.core.location.LocationSource
import com.lampp.nmaxconnect.core.protocol.ccu.CcuEvent
import com.lampp.nmaxconnect.core.protocol.ccu.CcuMessages
import com.lampp.nmaxconnect.core.protocol.ccu.CcuRequestIds
import com.lampp.nmaxconnect.core.weather.OpenMeteoClient
import com.lampp.nmaxconnect.core.weather.dashWeatherSlots
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterIsInstance

/**
 * Answers the dash's weather request (cmd 3) with the forecast slots (5, Open-Meteo). Like Y-Connect it only
 * sends when the dash asks; a newer request cancels an older one.
 */
@Singleton
class DashWeather @Inject constructor(
    private val ccu: CcuLinkRepository,
    private val weather: OpenMeteoClient,
    private val location: LocationSource,
) {
    private val ids = CcuRequestIds()

    suspend fun run() {
        ccu.events.filterIsInstance<CcuEvent.WeatherRequest>().collectLatest { request ->
            val point = request.lat?.let { lat -> request.lng?.let { GeoPoint(lat, it) } } ?: location.current()
            if (point == null) {
                Log.w(TAG, "Weather requested but no position")
                return@collectLatest
            }
            val forecast = try {
                weather.forecast(point)
            } catch (e: IOException) {
                Log.w(TAG, "Open-Meteo failed", e)
                return@collectLatest
            }
            for (s in dashWeatherSlots(forecast)) {
                ccu.sendControl(CcuMessages.weatherInfo(ids.next(), s.slot, s.icon, s.tempC, s.maxC, s.minC, s.popPercent))
            }
        }
    }

    private companion object {
        const val TAG = "DashWeather"
    }
}
