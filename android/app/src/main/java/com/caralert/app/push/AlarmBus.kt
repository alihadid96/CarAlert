package com.caralert.app.push

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** In-process signal used to close the alarm screen when an alert is acknowledged anywhere. */
object AlarmBus {
    private val _dismissed = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val dismissed: SharedFlow<String> = _dismissed
    fun dismiss(alertId: String) { _dismissed.tryEmit(alertId) }
}
