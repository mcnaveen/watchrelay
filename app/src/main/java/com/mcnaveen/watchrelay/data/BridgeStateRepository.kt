package com.mcnaveen.watchrelay.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class BridgeStateRepository {
    private val _state = MutableStateFlow(BridgeState())
    val state: StateFlow<BridgeState> = _state.asStateFlow()

    fun update(transform: (BridgeState) -> BridgeState) {
        _state.value = transform(_state.value)
    }
}
