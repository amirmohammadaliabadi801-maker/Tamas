package com.example.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object AutoDialManager {
    private val _isServiceActive = MutableStateFlow(false)
    val isServiceActive: StateFlow<Boolean> = _isServiceActive.asStateFlow()

    private val _targetPhoneNumber = MutableStateFlow("")
    val targetPhoneNumber: StateFlow<String> = _targetPhoneNumber.asStateFlow()

    private val _countdownSeconds = MutableStateFlow(0)
    val countdownSeconds: StateFlow<Int> = _countdownSeconds.asStateFlow()

    private val _statusMessage = MutableStateFlow("آماده به کار")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _isWaitingForNextCall = MutableStateFlow(false)
    val isWaitingForNextCall: StateFlow<Boolean> = _isWaitingForNextCall.asStateFlow()

    private val _totalMinutesWait = MutableStateFlow(1)
    val totalMinutesWait: StateFlow<Int> = _totalMinutesWait.asStateFlow()

    fun updateServiceActive(active: Boolean) {
        _isServiceActive.value = active
        if (!active) {
            _countdownSeconds.value = 0
            _isWaitingForNextCall.value = false
            _statusMessage.value = "متوقف شد"
        }
    }

    fun updateTargetPhoneNumber(number: String) {
        _targetPhoneNumber.value = number
    }

    fun updateCountdown(seconds: Int) {
        _countdownSeconds.value = seconds
    }

    fun updateStatusMessage(message: String) {
        _statusMessage.value = message
    }

    fun updateWaitingState(waiting: Boolean) {
        _isWaitingForNextCall.value = waiting
    }

    fun updateIntervalMinutes(minutes: Int) {
        if (minutes in 1..60) {
            _totalMinutesWait.value = minutes
        }
    }
}
