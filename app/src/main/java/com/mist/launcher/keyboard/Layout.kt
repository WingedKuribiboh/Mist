package com.mist.launcher.keyboard

/** What a key does when pressed. */
enum class Act { TEXT, BACKSPACE, TAB, CAPS, ENTER, SHIFT, SPACE, LAYER, PASTE, LEFT, RIGHT, MOVE, CLOSE }

/** x and w are in key units (the board is [Layout.WIDTH] units wide); row is 0..4. */
data class Key(
    val label: String,
    val shifted: String,
    val act: Act,
    val x: Float,
    val w: Float,
    val row: Int,
    val hint: String = "",
)

object Layout {
    const val WIDTH = 15f
    const val ROWS = 5

    private class Spec(val label: String, val shifted: String, val act: Act, val w: Float, val hint: String)

    private fun ch(lower: String, upper: String) = Spec(lower, upper, Act.TEXT, 1f, "")
    private fun letters(s: String) = s.map { ch(it.toString(), it.uppercase()) }
    private fun pairs(lower: String, upper: String) = lower.indices.map { ch("${lower[it]}", "${upper[it]}") }
    private fun fn(label: String, act: Act, w: Float, hint: String = "") = Spec(label, label, act, w, hint)

    private fun build(rows: List<List<Spec>>): List<Key> = rows.flatMapIndexed { row, specs ->
        var x = 0f
        specs.map { s -> Key(s.label, s.shifted, s.act, x, s.w, row, s.hint).also { x += s.w } }
    }

    private val bottom = listOf(
        fn("☺", Act.LAYER, 1.5f, "SEL"),
        fn("Paste", Act.PASTE, 1.5f),
        fn("Space", Act.SPACE, 8f, "Y"),
        fn("◀", Act.LEFT, 1f, "L1"),
        fn("▶", Act.RIGHT, 1f, "R1"),
        fn("Move", Act.MOVE, 1f, "ST"),
        fn("✕", Act.CLOSE, 1f, "B"),
    )

    val letterKeys: List<Key> = build(
        listOf(
            pairs("`1234567890-=", "~!@#$%^&*()_+") + fn("⌫", Act.BACKSPACE, 2f, "X"),
            listOf(fn("Tab", Act.TAB, 1.5f)) + letters("qwertyuiop") + pairs("[]", "{}") +
                Spec("\\", "|", Act.TEXT, 1.5f, ""),
            listOf(fn("Caps", Act.CAPS, 1.75f)) + letters("asdfghjkl") + pairs(";'", ":\"") +
                fn("Enter", Act.ENTER, 2.25f, "R2"),
            listOf(fn("Shift", Act.SHIFT, 2.25f, "L2")) + letters("zxcvbnm") + pairs(",./", "<>?") +
                fn("Shift", Act.SHIFT, 2.75f),
            bottom,
        )
    )

    private val emoji = listOf(
        "😀 😂 🙂 😉 😍 😘 😎 🤔 😐 😅 😭 😡 😱 😴 🥳",
        "👍 👎 👌 ✌ 🤞 👏 🙌 🙏 💪 👋 🤝 👀 🧠 💀 👻",
        "❤ 💔 🔥 ✨ ⭐ 🎉 🎮 🕹 🏆 🎯 🎵 🚀 ⚡ 💯 ✅",
        "€ £ ¥ ¢ ° ± × ÷ ≠ ≤ ≥ • … — ©",
    ).map { line -> line.split(" ").map { ch(it, it) } }

    val symbolKeys: List<Key> = build(emoji + listOf(listOf(fn("abc", Act.LAYER, 1.5f, "SEL")) + bottom.drop(1)))

    private val accents = mapOf(
        "a" to "à á â ä ã å æ", "c" to "ç ć č", "e" to "è é ê ë ē", "i" to "ì í î ï ī",
        "n" to "ñ ń", "o" to "ò ó ô ö õ ø œ", "s" to "ß ś š", "u" to "ù ú û ü ū",
        "y" to "ý ÿ", "z" to "ž ź ż",
    )

    /** Long-press alternatives for a key, in the case currently shown. */
    fun alternates(key: Key, upper: Boolean): List<String> {
        val list = accents[key.label]?.split(" ") ?: return emptyList()
        return if (upper) list.map { if (it == "ß") "ẞ" else it.uppercase() } else list
    }

    /** The key under a point given in units, clamped to the board. */
    fun hit(keys: List<Key>, x: Float, y: Float): Key {
        val row = y.toInt().coerceIn(0, ROWS - 1)
        val inRow = keys.filter { it.row == row }
        return inRow.firstOrNull { x < it.x + it.w } ?: inRow.last()
    }
}
