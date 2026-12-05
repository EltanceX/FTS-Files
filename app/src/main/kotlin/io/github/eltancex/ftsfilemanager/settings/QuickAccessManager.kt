package io.github.eltancex.ftsfilemanager.settings

import io.github.eltancex.ftsfilemanager.vfs.AccessBackend
import io.github.eltancex.ftsfilemanager.vfs.NavTreeLocation
import io.github.eltancex.ftsfilemanager.vfs.NavTreeSection
import io.github.eltancex.ftsfilemanager.vfs.PathFormat

object QuickAccessManager {
    const val QUICK_SECTION_ID = "quick"

    fun extractDefaultQuickAccess(baseSections: List<NavTreeSection>): List<PinnedQuickAccessItem> {
        val quick = baseSections.firstOrNull { it.id == QUICK_SECTION_ID } ?: return emptyList()
        return quick.items.map { loc ->
            PinnedQuickAccessItem(
                path = PathFormat.normalizePosixPath(loc.path),
                label = loc.title,
                backend = loc.backend,
            )
        }
    }

    fun effectivePinnedItems(
        baseSections: List<NavTreeSection>,
        pinnedOverride: List<PinnedQuickAccessItem>?,
    ): List<PinnedQuickAccessItem> = pinnedOverride ?: extractDefaultQuickAccess(baseSections)

    fun applyQuickAccess(
        baseSections: List<NavTreeSection>,
        pinnedOverride: List<PinnedQuickAccessItem>?,
    ): List<NavTreeSection> {
        if (pinnedOverride == null) return baseSections
        val quickItems = pinnedOverride.mapIndexed { index, item ->
            val norm = PathFormat.normalizePosixPath(item.path)
            val id = if (norm == "/storage/emulated/0" && item.backend == AccessBackend.ORDINARY) {
                "internal"
            } else {
                "pin_${index}_${item.backend.name.lowercase()}_${norm.hashCode().toUInt()}"
            }
            NavTreeLocation(
                id = id,
                title = item.label.ifBlank { PathFormat.fileName(norm).ifBlank { norm } },
                path = norm,
                backend = item.backend,
            )
        }
        return baseSections.map { sec ->
            if (sec.id == QUICK_SECTION_ID) sec.copy(items = quickItems) else sec
        }
    }

    fun isPinned(
        path: String,
        backend: AccessBackend,
        baseSections: List<NavTreeSection>,
        pinnedOverride: List<PinnedQuickAccessItem>?,
    ): Boolean {
        val norm = PathFormat.normalizePosixPath(path)
        return effectivePinnedItems(baseSections, pinnedOverride).any {
            PathFormat.normalizePosixPath(it.path) == norm && it.backend == backend
        }
    }

    fun pinFolder(
        path: String,
        label: String,
        backend: AccessBackend,
        baseSections: List<NavTreeSection>,
        pinnedOverride: List<PinnedQuickAccessItem>?,
    ): List<PinnedQuickAccessItem> {
        val norm = PathFormat.normalizePosixPath(path)
        val current = effectivePinnedItems(baseSections, pinnedOverride)
        if (current.any { PathFormat.normalizePosixPath(it.path) == norm && it.backend == backend }) {
            return current
        }
        val cleanLabel = label.trim().ifBlank { PathFormat.fileName(norm).ifBlank { norm } }
        return current + PinnedQuickAccessItem(path = norm, label = cleanLabel, backend = backend)
    }

    fun unpinFolder(
        path: String,
        backend: AccessBackend,
        baseSections: List<NavTreeSection>,
        pinnedOverride: List<PinnedQuickAccessItem>?,
    ): List<PinnedQuickAccessItem> {
        val norm = PathFormat.normalizePosixPath(path)
        val current = effectivePinnedItems(baseSections, pinnedOverride)
        return current.filterNot {
            PathFormat.normalizePosixPath(it.path) == norm && it.backend == backend
        }
    }

    fun movePinned(
        index: Int,
        delta: Int,
        baseSections: List<NavTreeSection>,
        pinnedOverride: List<PinnedQuickAccessItem>?,
    ): List<PinnedQuickAccessItem> {
        val current = effectivePinnedItems(baseSections, pinnedOverride).toMutableList()
        val target = index + delta
        if (index !in current.indices || target !in current.indices) return current
        val moved = current.removeAt(index)
        current.add(target, moved)
        return current
    }
}
