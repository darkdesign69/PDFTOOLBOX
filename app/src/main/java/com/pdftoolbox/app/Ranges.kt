package com.pdftoolbox.app

private val PART = Regex("""(\d+)(?:\s*-\s*(\d+))?""")

/**
 * "1-3,5" -> [1,2,3,5]. Pages are 1-based; order and repeats are kept, "5-1" counts down.
 * Blank or "all" means every page.
 */
fun parsePages(spec: String, total: Int): List<Int> {
    if (spec.isBlank() || spec.trim().equals("all", ignoreCase = true)) return (1..total).toList()
    return spec.split(',').flatMap { raw ->
        val part = raw.trim()
        val m = PART.matchEntire(part) ?: throw IllegalArgumentException("Can't read \"$part\". Use numbers like 1-3,5")
        val a = m.groupValues[1].toInt()
        val b = m.groupValues[2].ifEmpty { m.groupValues[1] }.toInt()
        require(a in 1..total && b in 1..total) { "\"$part\" is outside this PDF (1-$total)" }
        if (a <= b) (a..b).toList() else (a downTo b).toList()
    }
}

/** "1-3,4-6" -> [[1,2,3],[4,5,6]]: every comma-separated part becomes its own file. */
fun parseGroups(spec: String, total: Int): List<List<Int>> =
    spec.split(',').filter { it.isNotBlank() }.map { parsePages(it, total) }
