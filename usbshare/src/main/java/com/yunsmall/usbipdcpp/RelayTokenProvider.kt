package com.yunsmall.usbipdcpp

/** 由登录态 Activity 注入，连接票据过期时异步换取新票据。 */
object RelayTokenProvider {
    fun interface Refresher {
        fun refresh(): String?
    }

    private val lock = Any()
    private var owner: Any? = null
    private var provider: Refresher? = null

    fun setProvider(owner: Any, provider: Refresher) {
        synchronized(lock) {
            this.owner = owner
            this.provider = provider
        }
    }

    fun clearProvider(owner: Any) {
        synchronized(lock) {
            if (this.owner === owner) {
                this.owner = null
                this.provider = null
            }
        }
    }

    fun refresh(): String? {
        val callback = synchronized(lock) { provider }
        return try { callback?.refresh()?.trim()?.takeIf { it.isNotEmpty() } } catch (_: Exception) { null }
    }
}
