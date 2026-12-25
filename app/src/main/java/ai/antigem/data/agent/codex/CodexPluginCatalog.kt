package ai.antigem.data.agent.codex

import kotlinx.serialization.json.JsonElement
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

internal data class PluginPosition(val offset: Int = 0, val cursor: String = "", val legacyPage: Int? = null)

internal data class CxPluginData(
    val marketplaces: List<CxMarketplace> = emptyList(),
    val loadErrors: List<String> = emptyList(),
    val next: PluginPosition? = null,
    val total: Int? = null,
    val matched: Int? = null,
    val page: Int = 0,
    val pageSize: Int = 0
) {
    val lastPage: Int get() = if (pageSize > 0) ((matched ?: 0) - 1).coerceAtLeast(0) / pageSize else 0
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
        CxMarketplace(name, m.`interface`?.displayName ?: name, m.path, plugins, m.count ?: m.pluginCount ?: plugins.size)
    }.distinctBy { it.name } // marketplace and plugin rows are keyed by name / id: a repeat would crash the list
    val next = PluginPosition(result.nextOffset, result.nextCursor).takeUnless { it == PluginPosition() }
    return CxPluginData(markets, result.marketplaceLoadErrors.orEmpty().mapNotNull { it.message }, next,
        result.total, result.matched, result.page, result.pageSize)
}

internal data class CxPluginRequest(
    val view: String, val page: Int, val query: String = "", val marketplace: String? = null
) {
    fun params() = buildJsonObject {
        put("view", view)
        put("page", page)
        if (query.isNotBlank()) put("query", query.trim())
        if (marketplace != null) put("marketplace", marketplace)
    }
}

internal class InvalidPluginList : Exception()

// A previous bridge has no cursor route. Reuse its bounded pages until that bridge restarts.
internal fun parsePluginList(result: JsonElement): CxPluginData {
    val catalog = CodexJson.decodeFromJsonElement(CodexPluginResponse.Catalog.serializer(), result)
    if (catalog.marketplaces == null || catalog.page < 0 || catalog.pageSize < 0) throw InvalidPluginList()
    val data = parsePluginList(catalog)
    return if (data.page < data.lastPage) data.copy(next = PluginPosition(legacyPage = data.page + 1)) else data
}

internal suspend fun CodexBridgeClient.loadPluginPage(
    view: String, query: String, market: String?, position: PluginPosition, remote: Boolean, refresh: Boolean
): Result<CxPluginData> {
    if (position.legacyPage == null) {
        val page = plugins(view, query, market, position.offset, position.cursor, remote, refresh)
        val error = page.exceptionOrNull()
        if (error !is CodexUnavailableException || !error.outdated || position != PluginPosition()) {
            return page.mapCatching(::parsePluginList)
        }
    }
    val legacyView = if (view == "markets") "marketplaces" else view
    val request = CxPluginRequest(legacyView, position.legacyPage ?: 0, query, market)
    return pluginPage(request.params()).mapCatching { result ->
        val data = parsePluginList(result)
        // The old route has no local-only switch. Apply it here for browsing.
        if (remote || view == "installed" || (view == "discover" && query.isNotBlank())) data
        else data.copy(marketplaces = data.marketplaces.filter { !it.path.isNullOrBlank() })
    }
}
