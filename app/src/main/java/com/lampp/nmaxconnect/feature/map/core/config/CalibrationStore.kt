package com.lampp.nmaxconnect.feature.map.core.config

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The config every scraper call reads: [Calibration.DEFAULT], built into the app. NmaxConnect takes
 * no config from outside, so a change in Google's request or reply format needs an app release.
 */
@Singleton
class CalibrationStore @Inject constructor(@ApplicationContext context: Context) {
    init {
        // A copy fetched by an older build must not linger on the phone.
        File(context.filesDir, "calibration.json").delete()
        File(context.filesDir, "calibration.json.sig").delete()
    }

    fun current(): Calibration = latest

    companion object {
        /** For the code with no injected store. */
        val latest: Calibration = Calibration.DEFAULT
    }
}
