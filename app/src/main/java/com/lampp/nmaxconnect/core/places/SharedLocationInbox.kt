package com.lampp.nmaxconnect.core.places

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/** Shares land on the Activity; this tells the app to open the Navigate tab. Map reads the share itself. */
@Singleton
class SharedLocationInbox @Inject constructor() {
    private val pending = MutableStateFlow<String?>(null)
    val text: StateFlow<String?> = pending.asStateFlow()

    fun offer(text: String?) {
        if (!text.isNullOrBlank()) pending.value = text
    }

    fun take(): String? = pending.getAndUpdate { null }
}
