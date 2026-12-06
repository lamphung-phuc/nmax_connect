package com.lampp.nmaxconnect.feature.map.ui

import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.compose.runtime.mutableStateOf

/**
 * Voice search for the search bar: the phone's own voice input (Google's recognizer on most phones)
 * captures speech through the RECOGNIZE_SPEECH intent and hands back text, so the app records nothing
 * itself. The mic only appears when something can answer it, so it is never a dead button.
 */
object VoiceSearch {
    val enabled = mutableStateOf(true)

    fun init(context: Context) {
        enabled.value = context.getSharedPreferences("map_settings", Context.MODE_PRIVATE).getBoolean("voice_search_button", true)
    }

    /** Is a voice-input app installed? Only apps that register the RECOGNIZE_SPEECH ACTIVITY count. */
    fun hasProvider(context: Context): Boolean = runCatching {
        context.packageManager.queryIntentActivities(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0).isNotEmpty()
    }.getOrDefault(false)
}
