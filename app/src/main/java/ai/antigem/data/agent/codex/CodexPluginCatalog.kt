package ai.antigem.data.agent.codex

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One plugin of a marketplace, from Codex' `plugin/list`. */
internal data class CxPlugin(
    val id: String,
    val name: String,
    val title: String,
    val description: String,
    val category: String?,
    val version: String?,
    val installed: Boolean,
    val enabled: Boolean,
    val marketplace: String,
    val marketplacePath: String?,
    val remotePluginId: String?
) {
    // The app-server forwards pluginName as the backend ID for remote installs.
    // Keep id (name@marketplace) intact for toggling, removal and list identity.
    fun installParams() = buildJsonObject {
        if (marketplacePath != null) {
            put("marketplacePath", marketplacePath)
            put("pluginName", name)
        } else {
            put("remoteMarketplaceName", marketplace)
            put("pluginName", remotePluginId ?: name) // older servers only supplied the name
        }
    }
}

internal data class CxMarketplace(
    val name: String, val title: String, val path: String?, val plugins: List<CxPlugin>, val count: Int
)

internal data class PluginPosition(val offset: Int = 0, val cursor: String = "")

internal data class CxPluginData(
    val marketplaces: List<CxMarketplace> = emptyList(),
    val loadErrors: List<String> = emptyList(),
    val next: PluginPosition? = null
) {
    val rows = marketplaces.flatMap { it.plugins }.distinctBy { it.id }
}

internal fun parsePluginList(result: CodexPluginResponse.Catalog): CxPluginData {
    val markets = result.marketplaces.orEmpty().mapNotNull { m ->
        val name = m.name ?: return@mapNotNull null
        val plugins = m.plugins.orEmpty().mapNotNull plugin@{ p ->
            val ui = p.`interface`
            val pName = p.name ?: return@plugin null
            CxPlugin(
                id = p.id ?: "$pName@$name",
                name = pName,
                title = ui?.displayName ?: pName,
                description = ui?.shortDescription ?: ui?.longDescription.orEmpty(),
                category = ui?.category,
                version = p.localVersion ?: p.version,
                installed = p.installed == true,
                enabled = p.enabled != false,
                marketplace = name,
                marketplacePath = m.path?.takeIf(String::isNotBlank),
                remotePluginId = p.remotePluginId?.takeIf(String::isNotBlank)
            )
        }.distinctBy { it.id }
        CxMarketplace(name, m.`interface`?.displayName ?: name, m.path, plugins, m.count)
    }.distinctBy { it.name } // marketplace and plugin rows are keyed by name / id: a repeat would crash the list
    val next = PluginPosition(result.nextOffset, result.nextCursor).takeUnless { it == PluginPosition() }
    return CxPluginData(markets, result.marketplaceLoadErrors.orEmpty().mapNotNull { it.message }, next)
}
