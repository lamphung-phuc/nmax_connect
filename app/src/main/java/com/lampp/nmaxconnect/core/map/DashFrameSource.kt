package com.lampp.nmaxconnect.core.map

import kotlinx.coroutines.flow.StateFlow

/** What [DashStreamer] pumps to the dash: JPEG frames of a map rendered somewhere. */
interface DashFrameSource {
    /** Id of the latest composed frame (0 before the first); the stream waits on it instead of polling. */
    val frames: StateFlow<Long>

    /** Latest frame as JPEG, re-encoded only when something new was drawn; null before the first frame. */
    fun captureJpeg(): ByteArray?
}
