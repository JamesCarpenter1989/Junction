package com.james.junction

enum class Game(val id: String, val title: String, val numeral: String, val discs: Int) {
    FF7("ff7", "Final Fantasy VII", "VII", 3),
    FF8("ff8", "Final Fantasy VIII", "VIII", 4),
    FF9("ff9", "Final Fantasy IX", "IX", 4);

    companion object {
        fun fromId(id: String?): Game? = entries.firstOrNull { it.id == id }
    }
}

/**
 * A built-in cheat. [code] is one or more GameShark/CodeBreaker lines joined with "+",
 * e.g. "8009D260 967F+8009D262 0098". All codes are for the US (NTSC-U) releases.
 */
data class CheatDef(val id: String, val name: String, val desc: String, val code: String)

object Cheats {
    fun forGame(g: Game): List<CheatDef> = when (g) {
        Game.FF7 -> listOf(
            CheatDef("nobattles", "No random battles", "World map and everywhere else",
                "8011627C 0000+8007173C 0000"),
            CheatDef("gil", "Max gil", "9,999,999 gil",
                "8009D260 967F+8009D262 0098"),
            CheatDef("items", "99 of every item", "Switch off again once you have them",
                "50006902 0001+8009CBE0 C600"),
            CheatDef("gear", "Every weapon, armour and accessory", "Switch off again once you have them",
                "5000C002 0001+8009CCB2 C680"),
            CheatDef("exp", "50,000 EXP per battle", "Fast levelling",
                "8009D7D8 C350"),
            CheatDef("ap", "50,000 AP per battle", "Master materia fast",
                "8009D7DC C350"),
            CheatDef("lv99", "Level 99 after next battle", "Whole party, win one fight",
                "801FFDD6 0100+8009D7DA 0100"),
        )
        Game.FF8 -> listOf(
            CheatDef("nobattles", "No random battles", "Everywhere",
                "80078DF8 000C"),
            CheatDef("gil", "Max gil", "9,999,999 gil",
                "80077E84 967F+80077E86 0098"),
            CheatDef("items", "100 of every item", "Switch off again once you have them",
                "5000C602 0001+80077EBC 6401"),
            CheatDef("noconsume", "Items never run out", "Using an item doesn't use it up",
                "D01E459E A0A3+801E459E 2400+D01E45AA A0A0+801E45AA 2400"),
        )
        Game.FF9 -> listOf(
            CheatDef("nobattles", "No random battles", "World map and everywhere else",
                "D00A897C 1821+800A899A 2400+D0038DD0 202A+80038DD6 1000"),
            CheatDef("gil", "Max gil", "9,999,999 gil",
                "8008B7B0 967F+8008B7B2 0098"),
            CheatDef("items", "99 of every item", "Switch off again once you have them",
                "5000FF02 0001+8008B7C4 6300"),
            CheatDef("noconsume", "Items never run out", "Using an item doesn't use it up",
                "80027EB6 2400"),
            CheatDef("lv99", "Everyone level 99", "Whole party (experimental)",
                "3008B297 0063+3008B327 0063+3008B3B7 0063+3008B447 0063+3008B4D7 0063+3008B567 0063+3008B5F7 0063+3008B687 0063"),
        )
    }

    /** Tidy a pasted code: one "XXXXXXXX YYYY" pair per line, joined with "+". */
    fun normalise(raw: String): String? {
        val tokens = Regex("[0-9A-Fa-f]+").findAll(raw).map { it.value.uppercase() }.toList()
        if (tokens.isEmpty() || tokens.size % 2 != 0) return null
        val pairs = tokens.chunked(2)
        if (pairs.any { it[0].length != 8 || it[1].length != 4 }) return null
        return pairs.joinToString("+") { "${it[0]} ${it[1]}" }
    }
}
