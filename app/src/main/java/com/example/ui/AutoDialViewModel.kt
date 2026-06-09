package com.example.ui

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AutoDialService
import com.example.data.AutoDialManager
import com.example.data.CallAttempt
import com.example.data.CallHistoryRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AutoDialViewModel(private val repository: CallHistoryRepository) : ViewModel() {

    // Global states from single-source AutoDialManager
    val isServiceActive = AutoDialManager.isServiceActive
    val targetPhoneNumber = AutoDialManager.targetPhoneNumber
    val countdownSeconds = AutoDialManager.countdownSeconds
    val statusMessage = AutoDialManager.statusMessage
    val isWaitingForNextCall = AutoDialManager.isWaitingForNextCall
    val intervalMinutes = AutoDialManager.totalMinutesWait

    // Call logs history from Room DB Flow
    val callHistory: StateFlow<List<CallAttempt>> = repository.allAttempts
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun startAutoDialer(context: Context, phoneNumber: String, intervalMins: Int) {
        if (phoneNumber.isBlank()) return
        
        // Save target phone number locally in state
        AutoDialManager.updateTargetPhoneNumber(phoneNumber)
        AutoDialManager.updateIntervalMinutes(intervalMins)
        
        val intent = Intent(context, AutoDialService::class.java).apply {
            action = AutoDialService.ACTION_START
            putExtra(AutoDialService.EXTRA_PHONE_NUMBER, phoneNumber)
            putExtra(AutoDialService.EXTRA_INTERVAL_MINUTES, intervalMins)
        }
        
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun stopAutoDialer(context: Context) {
        val intent = Intent(context, AutoDialService::class.java).apply {
            action = AutoDialService.ACTION_STOP
        }
        context.startService(intent)
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
        }
    }

    fun deleteAttempt(id: Int) {
        viewModelScope.launch {
            repository.delete(id)
        }
    }
}

class AutoDialViewModelFactory(private val repository: CallHistoryRepository) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(AutoDialViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return AutoDialViewModel(repository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
