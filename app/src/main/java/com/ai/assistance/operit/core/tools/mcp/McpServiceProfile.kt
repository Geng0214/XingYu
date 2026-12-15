package com.ai.assistance.operit.core.tools.mcp

import com.ai.assistance.operit.core.tools.ToolFailure
import com.ai.assistance.operit.core.tools.ToolPermission
import com.ai.assistance.operit.data.db.ToolPkgAddress
import com.ai.assistance.operit.data.model.McpExtension
import com.ai.assistance.operit.data.security.Credentials
import okio.ByteString.Companion.encodeUtf8

enum class McpTransport(val label: String) {
    STREAMABLE_HTTP("Streamable HTTP"),
    HTTP_SSE("HTTP+SSE")
}

/**
 * 服务名末尾的两个可读字段和地址、凭据引用一起保存、一起变更版本。
 * 不把本地设置放进 URL，凭据绑定、权限快照和实际 HTTPS 地址始终一致。
 */
internal data class McpServiceProfile(
    val title: String,
    val alias: String?,
    val transport: McpTransport
) {
    val storedName: String = title + suffix(alias, transport)

    init {
        require(validTitle(title) && (alias == null || validAlias(alias)))
        require(storedName.length <= MAX_NAME)
    }

    fun modelName(extensionId: String, original: String): String {
        if (alias == null) return "tool_" + digest(extensionId, original)
        val prefix = "mcp__${alias}__"
        // 将 x_ 留给编码后的名称，防止远端恰好提供同名工具。映射不依赖目录顺序。
        val literal = original.length <= 64 - prefix.length &&
            !original.startsWith("x_") && literalTool.matches(original)
        return prefix + if (literal) original else "x_" + digest(extensionId, original)
    }

    companion object {
        const val MAX_NAME = 80
        const val MAX_ALIAS = 20
        private const val SEPARATOR = " · "
        private val aliasPattern = Regex("[A-Za-z][A-Za-z0-9_-]{0,19}")
        private val literalTool = Regex("[A-Za-z0-9_-]+")

        private fun suffix(alias: String?, transport: McpTransport) =
            SEPARATOR + (if (alias == null) "MCP" else "@$alias") + SEPARATOR + transport.label

        fun titleLimit(alias: String?, transport: McpTransport) = MAX_NAME - suffix(alias, transport).length

        fun validTitle(value: String): Boolean = value.isNotBlank() && value == value.trim() &&
            value.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

        fun validAlias(value: String): Boolean = aliasPattern.matches(value) &&
            "__" !in value && !value.endsWith('_')

        fun parse(storedName: String): McpServiceProfile? {
            if (storedName.length > MAX_NAME) return null
            // 名称本身也允许使用间隔号，只从右侧读取固定的两个字段。
            val methodAt = storedName.lastIndexOf(SEPARATOR)
            if (methodAt < 0) return null
            val label = storedName.substring(methodAt + SEPARATOR.length)
            val transport = McpTransport.entries.singleOrNull { it.label == label } ?: return null
            val tagAt = storedName.lastIndexOf(SEPARATOR, methodAt - SEPARATOR.length)
            if (tagAt <= 0) return null
            val tag = storedName.substring(tagAt + SEPARATOR.length, methodAt)
            val alias = when {
                tag == "MCP" -> null
                tag.startsWith('@') && validAlias(tag.drop(1)) -> tag.drop(1)
                else -> return null
            }
            val title = storedName.substring(0, tagAt)
            if (!validTitle(title)) return null
            return McpServiceProfile(title, alias, transport)
        }

        private fun digest(extensionId: String, original: String): String =
            "$extensionId\u0000$original".encodeUtf8().sha256().hex().take(32)

        fun privateName(permission: ToolPermission): String =
            "tool_" + digest(permission.extensionId, permission.definition.name)
    }
}

/** 仅在权限冻结后解析模型工具名，实际调用仍使用服务 ID 和未经改写的远端工具名。 */
internal class McpServices(
    private val lookup: suspend (String) -> McpExtension?,
    private val credentials: Credentials
) {
    private suspend fun current(permission: ToolPermission): McpExtension {
        val server = lookup(permission.extensionId) ?: throw ToolFailure("ACCESS")
        if (!matches(server, permission)) throw ToolFailure("CONFIG_CHANGED")
        return server
    }

    suspend fun modelName(permission: ToolPermission): String {
        if (ToolPkgAddress.isLocal(permission.endpoint)) return McpServiceProfile.privateName(permission)
        val server = current(permission)
        val profile = McpServiceProfile.parse(server.name) ?: throw ToolFailure("MCP_CONFIG")
        return profile.modelName(server.id, permission.definition.name)
    }

    suspend fun open(permission: ToolPermission): McpSession = open(current(permission), credentials)

    companion object {
        fun matches(server: McpExtension, permission: ToolPermission): Boolean =
            server.enabled && server.id == permission.extensionId && server.version == permission.configVersion &&
                server.endpoint == permission.endpoint && server.credentialRef == permission.credentialRef &&
                server.timeoutMs == permission.timeoutMs

        fun open(server: McpExtension, credentials: Credentials): McpSession {
            val profile = McpServiceProfile.parse(server.name) ?: throw McpFailure("MCP_CONFIG")
            val bearer = server.credentialRef?.let { credentials.read(it, server.endpoint) }
            if (bearer != null && !RemoteMcpSession.validBearer(bearer)) throw McpFailure("CREDENTIAL")
            return RemoteMcpSession(server.endpoint, bearer, server.timeoutMs, transport = profile.transport)
        }
    }
}
