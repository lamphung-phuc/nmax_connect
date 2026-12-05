package com.lampp.nmaxconnect.core.map

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Our own trip's map, like the patched apps' cast button: on the dash (the Navigate tab shows the ride animation) or
 * back on the phone (the dash shows a card saying so). Only means something while our trip runs on a linked dash.
 */
@Singleton
class OsmDashCast @Inject constructor() {
    private val _onPhone = MutableStateFlow(false)
    val onPhone: StateFlow<Boolean> = _onPhone.asStateFlow()

    fun set(onPhone: Boolean) {
        _onPhone.value = onPhone
    }
}
