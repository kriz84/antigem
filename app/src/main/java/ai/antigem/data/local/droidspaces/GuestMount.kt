package ai.antigem.data.local.droidspaces

import kotlinx.serialization.Serializable

/** Paths, never raw config fragments. Keep in sync with cmd/guestctl/mounts.go. */
@Serializable
internal data class GuestMount(
    val source: String, val target: String, val readOnly: Boolean = true, val owner: Int? = null
) {
    fun valid(isolated: Boolean) = validSource(source) && validTarget(target) &&
        (owner == null || isolated && owner in 0..65535)

    private fun overlaps(a: String, b: String) = a == b || a.startsWith("$b/") || b.startsWith("$a/")

    fun overlaps(other: GuestMount) = overlaps(source.lowercase(), other.source.lowercase()) ||
        overlaps(target, other.target)

    fun conflictsWith(folder: String) = overlaps(preset(folder))

    private val configBytes get() = source.toByteArray().size + target.toByteArray().size + 5 +
        (owner?.let { 7 + it.toString().length } ?: 0)

    companion object {
        const val primary = "/storage/emulated/0"
        const val maximum = 16
        private val card = Regex("^/storage/[0-9a-fA-F]{4}-[0-9a-fA-F]{4}/")
        private val forbidden = Regex("""[,:\\\p{Cc}\p{Cf}\p{Zl}\p{Zp}]""")

        fun phonePath(input: String) = if (input.startsWith("/sdcard/")) primary + input.removePrefix("/sdcard")
            else input

        fun preset(id: String) = GuestMount(if (id == "sdcard") primary else "$primary/$id", GuestSettings.mount(id))

        private fun clean(path: String) = path.startsWith("/") && !forbidden.containsMatchIn(path) &&
            path.drop(1).split('/').all { it.isNotEmpty() && it != "." && it != ".." && it.trim() == it }

        fun validSource(source: String): Boolean {
            if (!clean(source)) return false
            val prefix = if (source.startsWith("$primary/")) "$primary/" else card.find(source)?.value ?: return false
            val rel = source.drop(prefix.length).lowercase()
            return rel.isNotEmpty() && (rel != "android" && !rel.startsWith("android/") ||
                rel == "android/media" || rel.startsWith("android/media/"))
        }

        fun validTarget(target: String) = clean(target) &&
            (target.startsWith("/mnt/") || target.startsWith("/media/") || target.startsWith("/srv/"))

        fun fits(items: List<GuestMount>) = items.size <= maximum && items.sumOf { it.configBytes } <= 1400
    }
}

internal fun GuestSettings.validMounts(state: GuestOptions): Boolean =
    GuestMount.fits(mounts) && mounts.withIndex().all { (i, m) ->
        m.valid(state.isolated) && (m.owner == null || state.canMapOwner || m in state.settings.mounts) &&
            mounts.take(i).none(m::overlaps) && shares.none(m::conflictsWith)
    }

/** A narrower custom mount can replace /sdcard or another preset after a visible warning. */
internal fun GuestSettings.withMount(index: Int?, item: GuestMount): GuestSettings {
    val next = mounts.toMutableList()
    if (index != null) next.removeAt(index)
    val presets = shares.filterNot(item::conflictsWith)
    // The engine serializes this exact pair as a normal read-only preset.
    val preset = GuestSettings.folders.firstOrNull { GuestMount.preset(it) == item }
    if (preset != null) return copy(shares = presets + preset, mounts = next)
    next.add(index ?: next.size, item)
    return copy(shares = presets, mounts = next)
}
