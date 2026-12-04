package io.github.eltancex.ftsfilemanager.devtools

import io.github.eltancex.ftsfilemanager.vfs.FsEntry
import java.util.Locale

enum class RenameCaseMode(val label: String) {
    KEEP("保持原样"),
    LOWER("全部小写"),
    UPPER("全部大写"),
}

data class BatchRenameRule(
    val findPattern: String = "",
    val replaceWith: String = "",
    val useRegex: Boolean = false,
    val ignoreCase: Boolean = true,
    val prefix: String = "",
    val suffix: String = "",
    val startIndex: Int = 1,
    val padWidth: Int = 3,
    val caseMode: RenameCaseMode = RenameCaseMode.KEEP,
    val preserveExtension: Boolean = true,
)

data class BatchRenamePreviewItem(
    val entry: FsEntry,
    val proposedName: String,
    val changed: Boolean,
    val conflictError: String? = null,
)

data class BatchRenamePlan(
    val items: List<BatchRenamePreviewItem>,
    val ruleError: String? = null,
) {
    val changedCount: Int get() = items.count { it.changed && it.conflictError == null }
    val conflictCount: Int get() = items.count { it.conflictError != null }
    val canApply: Boolean get() = ruleError == null && conflictCount == 0 && changedCount > 0
}

/**
 * Pure-logic batch rename planner supporting Regex capture groups ($1, $2),
 * sequential counters ({n}, {n:03}), prefix/suffix, case transforms, and conflict validation.
 */
object BatchRenameEngine {
    private val COUNTER_TOKEN_REGEX = Regex("\\{n(?::(\\d+))?\\}")

    fun buildPlan(
        targets: List<FsEntry>,
        siblingNamesInDir: Set<String>,
        rule: BatchRenameRule,
    ): BatchRenamePlan {
        val compiledRegex = if (rule.useRegex && rule.findPattern.isNotEmpty()) {
            runCatching {
                if (rule.ignoreCase) Regex(rule.findPattern, RegexOption.IGNORE_CASE)
                else Regex(rule.findPattern)
            }.getOrElse { err ->
                return BatchRenamePlan(
                    items = targets.map { BatchRenamePreviewItem(it, it.name, changed = false) },
                    ruleError = "正则表达式无效: ${err.message}",
                )
            }
        } else {
            null
        }

        val targetOldNames = targets.mapTo(HashSet()) { it.name }
        val nonTargetExisting = siblingNamesInDir - targetOldNames
        val drafts = ArrayList<Pair<FsEntry, String>>(targets.size)
        val seenNewNames = HashMap<String, Int>()

        targets.forEachIndexed { idx, entry ->
            val seq = rule.startIndex + idx
            val (stem, ext) = splitStemAndExt(entry)
            val baseTarget = if (rule.preserveExtension && !entry.isDirectory) stem else entry.name

            val replaced = when {
                rule.findPattern.isEmpty() -> baseTarget
                compiledRegex != null -> {
                    val expandedRepl = expandCounterTokens(rule.replaceWith, seq, rule.padWidth)
                    runCatching { compiledRegex.replace(baseTarget, expandedRepl) }.getOrElse { baseTarget }
                }
                else -> {
                    val expandedRepl = expandCounterTokens(rule.replaceWith, seq, rule.padWidth)
                    replaceLiteral(baseTarget, rule.findPattern, expandedRepl, rule.ignoreCase)
                }
            }

            val expandedPrefix = expandCounterTokens(rule.prefix, seq, rule.padWidth)
            val expandedSuffix = expandCounterTokens(rule.suffix, seq, rule.padWidth)
            var combined = "$expandedPrefix$replaced$expandedSuffix"
            combined = when (rule.caseMode) {
                RenameCaseMode.KEEP -> combined
                RenameCaseMode.LOWER -> combined.lowercase(Locale.ROOT)
                RenameCaseMode.UPPER -> combined.uppercase(Locale.ROOT)
            }
            val finalName = if (rule.preserveExtension && !entry.isDirectory && ext.isNotEmpty()) {
                "$combined.$ext"
            } else {
                combined
            }

            drafts += entry to finalName
            seenNewNames[finalName] = (seenNewNames[finalName] ?: 0) + 1
        }

        val preview = drafts.map { (entry, proposed) ->
            val changed = proposed != entry.name
            val error = when {
                proposed.isBlank() -> "文件名不能为空"
                proposed == "." || proposed == ".." -> "非法保留文件名"
                '/' in proposed || '\u0000' in proposed -> "文件名不能包含 / 或空字符"
                (seenNewNames[proposed] ?: 0) > 1 -> "批量目标名称冲突（重复）"
                changed && proposed in nonTargetExisting -> "当前目录已存在同名条目"
                else -> null
            }
            BatchRenamePreviewItem(
                entry = entry,
                proposedName = proposed,
                changed = changed,
                conflictError = error,
            )
        }
        return BatchRenamePlan(items = preview, ruleError = null)
    }

    private fun splitStemAndExt(entry: FsEntry): Pair<String, String> {
        if (entry.isDirectory) return entry.name to ""
        val dot = entry.name.lastIndexOf('.')
        if (dot <= 0 || dot == entry.name.lastIndex) return entry.name to ""
        return entry.name.substring(0, dot) to entry.name.substring(dot + 1)
    }

    private fun expandCounterTokens(template: String, seq: Int, defaultPad: Int): String {
        if ('{' !in template) return template
        return COUNTER_TOKEN_REGEX.replace(template) { m ->
            val explicitPad = m.groupValues[1].toIntOrNull()?.coerceIn(1, 8) ?: defaultPad.coerceIn(1, 8)
            seq.toString().padStart(explicitPad, '0')
        }
    }

    private fun replaceLiteral(source: String, find: String, replacement: String, ignoreCase: Boolean): String {
        if (find.isEmpty()) return source
        if (!ignoreCase) return source.replace(find, replacement)
        val sb = StringBuilder(source.length)
        var pos = 0
        val lowerSrc = source.lowercase(Locale.ROOT)
        val lowerFind = find.lowercase(Locale.ROOT)
        while (true) {
            val found = lowerSrc.indexOf(lowerFind, pos)
            if (found < 0) {
                sb.append(source, pos, source.length)
                break
            }
            sb.append(source, pos, found)
            sb.append(replacement)
            pos = found + find.length
        }
        return sb.toString()
    }
}
