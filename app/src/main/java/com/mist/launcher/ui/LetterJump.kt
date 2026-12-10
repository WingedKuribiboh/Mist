package com.mist.launcher.ui

private fun sortName(title: String) = title.trim().trimStart('"', '\'', '(', '[', '.', '-')

/** Orders titles so that each letter's titles sit together, which the letter jump relies on. */
val titleOrder: Comparator<String> = compareBy<String>({ letterOf(it) }).thenBy { sortName(it).lowercase() }

/** The letter a title is filed under; digits and symbols share one group. */
private fun letterOf(title: String): Char {
    val c = sortName(title).firstOrNull()?.uppercaseChar() ?: '#'
    return if (c in 'A'..'Z') c else '#'
}

/**
 * Where L2 (-1) or R2 (+1) should land in a list shown in order: the first title of the next letter, or going back,
 * the start of the current letter first and then the start of the one before. Null when there is nowhere to go.
 */
fun letterTarget(titles: List<String>, current: Int, step: Int): Int? {
    if (titles.isEmpty() || current !in titles.indices) return null
    val here = letterOf(titles[current])
    if (step > 0) {
        val next = (current + 1 until titles.size).firstOrNull { letterOf(titles[it]) != here } ?: return null
        return next
    }
    var start = current
    while (start > 0 && letterOf(titles[start - 1]) == here) start--
    if (start < current) return start
    if (start == 0) return null
    var prev = start - 1
    val prevLetter = letterOf(titles[prev])
    while (prev > 0 && letterOf(titles[prev - 1]) == prevLetter) prev--
    return prev
}
