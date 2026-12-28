package com.anynetftp.app.model

data class ServerSettings(
    val rootPath: String,
    val ftpPort: Int = DEFAULT_FTP_PORT,
    val httpPort: Int = DEFAULT_HTTP_PORT,
    val httpEnabled: Boolean = true,
    val anonymousAllowed: Boolean = true,
    val username: String = "admin",
    val password: String = "1234",
    val readOnly: Boolean = false
) {
    companion object {
        const val DEFAULT_FTP_PORT = 2121
        const val DEFAULT_HTTP_PORT = 8080
    }
}
