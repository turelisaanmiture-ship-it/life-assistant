package cn.afei.jiji.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WriteGate @Inject constructor() {
    val mutex = Mutex()
    private val _ready = MutableStateFlow(false)
    val ready = _ready.asStateFlow()
    private val _restoring = MutableStateFlow(false)
    val restoring = _restoring.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    fun checkWritable() { check(_ready.value && !_restoring.value) { "数据正在准备或恢复，请稍后再试；输入仍保留" } }
    fun ready() { _error.value = null; _ready.value = true }
    fun restoring(value: Boolean) { _restoring.value = value }
    fun fail(message: String) { _error.value = message; _ready.value = false }
}
