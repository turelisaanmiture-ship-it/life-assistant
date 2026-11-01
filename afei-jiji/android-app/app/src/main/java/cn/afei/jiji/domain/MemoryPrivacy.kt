package cn.afei.jiji.domain

import cn.afei.jiji.data.local.MemoryExclusion
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MemoryPrivacy @Inject constructor() {
    private var cleanup: (List<MemoryExclusion>) -> Unit = {}
    fun register(cleanup: (List<MemoryExclusion>) -> Unit) { this.cleanup = cleanup }
    fun erase(exclusions: List<MemoryExclusion>) { cleanup(exclusions) }
}
