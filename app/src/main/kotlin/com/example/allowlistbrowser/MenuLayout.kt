package com.example.allowlistbrowser

internal enum class MenuPlace(private val originalLabel: String, val code: Char) {
    MAIN("Main", '+'), MORE("More", '-'), OFF("Off", '!');

    val label get() = tr(originalLabel)
}

/** The paired rows stay together. The navigation strip, Settings and Edit menu have fixed homes. */
internal enum class MenuTool(
    private val originalLabel: String, private val originalDescription: String = originalLabel, val initial: MenuPlace = MenuPlace.MORE,
) {
    BOOKMARKS("Bookmarks", "Bookmarks and Add", MenuPlace.MAIN),
    FIND("Find", "Find in page and across tabs", MenuPlace.MAIN),
    READER("Reader", "Reader view", MenuPlace.MAIN),
    SHARE("Share", "Share page link", MenuPlace.MAIN),
    PRINT("Print", "Print or save PDF", MenuPlace.MAIN),
    BLOCKED("Blocked", "Blocked on this page", MenuPlace.MAIN),
    HISTORY("History", initial = MenuPlace.MAIN),
    DOWNLOADS("Downloads", initial = MenuPlace.MAIN),
    TRANSLATE("Translate"),
    SHORTCUT("Shortcut", "Add to Home screen"),
    SHRED("Shred", "Shred site data"),
    SAVE("Save PDF", "Save page as PDF"),
    GROUPS("Groups", "Tab groups", MenuPlace.OFF),
    RECENT("Recent", "Recently closed tabs"),
    TEMPORARY("Temporary", "New temporary tab");

    val label get() = tr(originalLabel)
    val description get() = tr(originalDescription)

    companion object {
        val rows = listOf(BOOKMARKS, FIND)
        val icons = entries - rows.toSet()
    }
}

/** Save placement separately from order so hiding a tool never forgets its position. */
internal data class MenuLayout(
    val order: List<MenuTool>, private val places: Map<MenuTool, MenuPlace>,
) {
    fun place(tool: MenuTool) = places.getValue(tool)
    fun withPlace(tool: MenuTool, place: MenuPlace) = copy(places = places + (tool to place))
    fun icons(section: MenuPlace) = order.filter { place(it) == section }
    fun encode() = (MenuTool.rows + order).joinToString(" ", prefix = "v2 ") { place(it).code + it.name }

    fun move(tool: MenuTool, to: Int): MenuLayout {
        val from = order.indexOf(tool)
        if (from < 0 || to !in order.indices || from == to) return this
        return copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    }

    companion object {
        const val KEY = "menu-layout"
        val default = MenuLayout(MenuTool.icons, MenuTool.entries.associateWith { it.initial })

        /** Keep the final row with Settings balanced. Seven tools plus Settings use two rows of four. */
        fun split(mainCount: Int): Int = when (mainCount) {
            in 0..3 -> 0
            4 -> 3
            5, 6, 7 -> 4
            else -> mainCount - 2
        }

        fun rowSizes(count: Int, columns: Int): List<Int> {
            if (count == 0) return emptyList()
            val rows = (count + columns - 1) / columns
            return List(rows) { count / rows + if (it < count % rows) 1 else 0 }
        }

        /** Unchecked Groups used to be the default. Only an explicit placement opts into Groups. */
        fun read(text: String?): MenuLayout {
            if (text.isNullOrBlank()) return default
            val saved = linkedMapOf<MenuTool, MenuPlace>()
            val checkboxes = !text.startsWith("v2 ")
            for (token in text.split(' ')) {
                val place = MenuPlace.entries.find { it.code == token.firstOrNull() } ?: continue
                val tool = MenuTool.entries.find { it.name == token.drop(1) } ?: continue
                saved.putIfAbsent(tool, if (checkboxes && tool == MenuTool.GROUPS && place == MenuPlace.MORE)
                    MenuPlace.OFF else place)
            }
            for (tool in MenuTool.entries) saved.putIfAbsent(tool, tool.initial)
            return MenuLayout(saved.keys.filter { it !in MenuTool.rows }, saved)
        }
    }
}

/** Allocate both viewports before showing the popup. Opening More never takes space from Main. */
internal class MenuSpace(main: Int, more: Int, available: Int, oneRow: Int) {
    private val room = available.coerceAtLeast(0)
    private val reserve = minOf(more, oneRow, room / 3)
    val mainHeight = minOf(main, room - reserve)
    val moreHeight = minOf(more, room - mainHeight)
}
