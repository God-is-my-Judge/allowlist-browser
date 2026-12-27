package com.example.allowlistbrowser

/** The members are live tabs, never URLs. A page may appear in several filters at once. */
internal class TabGroups<T : Any> {
    class Group<T>(var name: String, var color: Int) {
        val members = linkedSetOf<T>()
    }

    val groups = mutableListOf<Group<T>>()
    var active: Group<T>? = null
        private set

    fun choose(group: Group<T>?) { active = group?.takeIf { it in groups } }

    fun add(name: String, color: Int, tab: T): Group<T> {
        require(validName(name) && color in COLORS.indices)
        return Group<T>(name.trim(), color).also { it.members += tab; groups += it }
    }

    fun validName(name: String, except: Group<T>? = null): Boolean {
        val value = name.trim()
        return value.length in 1..MAX_NAME && !value.equals("All", true) &&
            value.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' } &&
            groups.none { it !== except && it.name.equals(value, true) }
    }

    fun delete(group: Group<T>) {
        groups.remove(group)
        if (active === group) choose(null)
    }

    fun remove(tab: T) { groups.forEach { it.members.remove(tab) } }
    fun forTab(tab: T) = groups.filter { tab in it.members }
    fun visible(tabs: List<T>): List<T> = active?.let { group -> tabs.filter { it in group.members } } ?: tabs
    fun contains(tab: T?) = active?.let { tab in it.members } ?: true

    /** Only move positions in this filter. Tabs outside it retain their exact positions. */
    fun move(tabs: MutableList<T>, from: T, to: T) {
        val slice = visible(tabs).toMutableList()
        val a = slice.indexOf(from)
        val b = slice.indexOf(to)
        if (a < 0 || b < 0 || a == b) return
        slice.add(b, slice.removeAt(a))
        var pos = 0
        for (i in tabs.indices) if (contains(tabs[i])) tabs[i] = slice[pos++]
    }

    /** The caller supplies only reopenable regular tabs, in the same order as tabs.txt. */
    fun snapshot(saved: List<T>): List<String> = groups.mapNotNull { group ->
        val bits = saved.joinToString("") { if (it in group.members) "1" else "0" }
        if ('1' !in bits) null else "group ${group.color} ${if (active === group) 1 else 0} $bits ${group.name}"
    }

    /** An inaccessible address has a null slot. Never slide another tab into that slot. */
    fun restore(lines: List<String>, slots: List<T?>) {
        groups.clear()
        choose(null)
        for (line in lines) {
            val parts = line.split(' ', limit = 5)
            if (parts.size != 5 || parts[0] != "group") continue
            val color = parts[1].toIntOrNull() ?: continue
            val bits = parts[3]
            if (color !in COLORS.indices || parts[2] !in listOf("0", "1") || !validName(parts[4]) ||
                bits.length != slots.size || bits.any { it != '0' && it != '1' }) continue
            val members = slots.indices.mapNotNull { i -> slots[i]?.takeIf { bits[i] == '1' } }
            if (members.isEmpty()) continue
            val group = add(parts[4], color, members.first())
            group.members.addAll(members)
            if (parts[2] == "1" && active == null) choose(group)
        }
    }

    companion object {
        const val MAX_NAME = 32
        val COLORS = listOf("Blue", "Green", "Plum", "Amber", "Rose", "Slate")
    }
}
