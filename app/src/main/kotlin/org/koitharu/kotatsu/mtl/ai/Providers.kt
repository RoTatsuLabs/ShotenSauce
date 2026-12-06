package org.koitharu.kotatsu.mtl.ai

import kotlinx.serialization.Serializable

/**
 * A user-made OpenAI-compatible endpoint: a provider the app did not ship.
 *
 * Its key, model, model list, base URL, favourites and reasoning level live
 * where every shipped provider's do, under its id (`key_<id>`, `base_<id>`, ...).
 * The only thing a custom endpoint has that a preset does not is a name, and the
 * only thing it lacks is an enum entry - which is exactly what makes it
 * renameable and deletable.
 */
@Serializable
data class CustomEndpoint(
    val id: String,
    val name: String,
    /** Streams, has no total timeout and is not retried; made by *Local endpoint*. */
    val local: Boolean = false,
)

/** One row of the provider picker, resolved to what the UI has to show. */
data class ProviderChoice(
    val id: String,
    val label: String,
    /** The shipped service, or null for a custom endpoint. */
    val preset: Provider? = null,
    val custom: Boolean = false,
)

/** The picker's groups, in the order they are listed. */
data class ProviderGroups(
    val favorites: List<ProviderChoice> = emptyList(),
    val presets: List<ProviderChoice> = emptyList(),
    val customs: List<ProviderChoice> = emptyList(),
    val locals: List<ProviderChoice> = emptyList(),
) {
    val isEmpty: Boolean
        get() = favorites.isEmpty() && presets.isEmpty() && customs.isEmpty() && locals.isEmpty()
}

/**
 * Provider ids beyond the shipped enum.
 *
 * A custom endpoint is a provider in every way that matters - its own key,
 * model, list, base URL and favourites - but it is created by the user, so it is
 * an id (`custom-1`) with a name rather than a constant. Everything that used to
 * ask `Provider.from(id)` should ask here instead, because `from` answers Gemini
 * for an id it does not know.
 */
object Providers {

    const val CUSTOM_PREFIX = "custom-"

    /** A user-made endpoint: `custom-<n>`, never one of the shipped ids. */
    fun isCustom(id: String): Boolean = id.startsWith(CUSTOM_PREFIX)

    /**
     * The highest `custom-<n>` in [ids], or 0.
     *
     * The stored counter is what normally moves the sequence forward, but a
     * settings file restored without it (or edited by hand) must not hand out
     * an id that is already in the list.
     */
    fun highestCustomIndex(ids: Collection<String>): Int = ids.maxOfOrNull { id ->
        if (!isCustom(id)) 0 else id.removePrefix(CUSTOM_PREFIX).toIntOrNull() ?: 0
    } ?: 0

    /** The wire format an id speaks. A custom endpoint is OpenAI-compatible. */
    fun kindOf(id: String): Provider.Kind =
        if (isCustom(id)) Provider.Kind.OPENAI else Provider.from(id).kind

    /** A custom endpoint always asks for its base URL; a shipped one never does. */
    fun needsBaseUrl(id: String): Boolean =
        isCustom(id) || Provider.from(id).needsBaseUrl

    /** What the user calls it: the custom name, or the shipped label. */
    fun labelOf(id: String, custom: List<CustomEndpoint>): String =
        custom.firstOrNull { it.id == id }?.name ?: Provider.from(id).label

    /**
     * The picker's rows: what is starred first, then the shipped services, then
     * the custom endpoints, each group in a stable order (the enum's own for the
     * presets, creation order for the customs). `Provider.CUSTOM` is the old
     * single endpoint, kept only so a pre-1.68 selection still resolves; it is
     * not listed.
     */
    fun groups(
        presets: List<Provider>,
        custom: List<CustomEndpoint>,
        favorites: Set<String>,
    ): ProviderGroups {
        val rows = presets.filter { it != Provider.CUSTOM }.map {
            ProviderChoice(id = it.id, label = it.label, preset = it)
        } + custom.map {
            ProviderChoice(id = it.id, label = it.name, custom = true)
        }
        val customRows = rows.filter { it.custom && it.id !in favorites }
        val localIds = custom.filter { it.local }.map { it.id }.toSet()
        return ProviderGroups(
            favorites = rows.filter { it.id in favorites },
            presets = rows.filter { !it.custom && it.id !in favorites },
            customs = customRows.filter { it.id !in localIds },
            locals = customRows.filter { it.id in localIds },
        )
    }
}
