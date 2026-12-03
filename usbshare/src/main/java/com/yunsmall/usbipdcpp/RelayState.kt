package com.yunsmall.usbipdcpp

enum class RelayPhase {
    STOPPED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

data class RelayState(
    val phase: RelayPhase = RelayPhase.STOPPED,
    val endpoint: String = "",
    val callsign: String = "",
    val clientId: String = "",
    val message: String = "尚未建立安全连接",
    val activeStreams: Int = 0,
    val connectedSince: Long = 0L
)
