package dev.swift.android.ui

/**
 * Chooses which installed Java runtime a game version should use, from the Java major Mojang
 * lists for that version. The player never has to pick one by hand.
 *
 * Rules: the exact major wins. Otherwise the smallest newer one is used, except for versions that
 * need Java 8 or older, which break on newer Java and so are never given one.
 */
sealed interface JavaPick {
    /** [major] is the runtime to use. */
    data class Use(val major: Int, val exact: Boolean) : JavaPick
    data class Missing(val needed: Int, val reason: String) : JavaPick

    companion object {
        fun choose(needed: Int, installed: List<Int>): JavaPick {
            if (needed in installed) return Use(needed, exact = true)
            if (needed <= 8) return Missing(needed, "Java 8 isn't available in Swift yet, so this version can't run yet.")
            val newer = installed.filter { it > needed }.minOrNull()
            return if (newer != null) Use(newer, exact = false)
            else Missing(needed, "Install Java $needed in Settings > Game.")
        }
    }
}

fun JavaPick.label(): String = when (this) {
    is JavaPick.Use -> if (exact) "Java $major (automatic)" else "Java $major (automatic, newer than recommended)"
    is JavaPick.Missing -> "Not installed"
}
