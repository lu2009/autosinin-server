package io.github.luna.autosinin.server.core

/** 登录设备指纹；androidId 与 qimei36 都由会话文件提供。 */
data class DeviceInfo(
    val androidId: String,
    val qimei36: String,
)
