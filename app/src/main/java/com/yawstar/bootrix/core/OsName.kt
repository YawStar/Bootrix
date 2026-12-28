package com.yawstar.bootrix.core

/** Guesses the system an image holds from its file name, for the picture beside it. */
object OsName {
    // A whole word: letters may not touch it, digits and punctuation may ("Win11_x64").
    private fun word(w: String) = Regex("(?<![a-z])(?:$w)(?![a-z])")

    private val rules = listOf(
        "anduinos" to Regex("anduin"),
        "bazzite" to Regex("bazzite"),
        "cachyos" to Regex("cachy"),
        "garuda" to Regex("garuda"),
        "manjaro" to Regex("manjaro"),
        "nobara" to Regex("nobara"),
        "kali" to word("kali"),
        "parrot" to word("parrot"),
        "popos" to word("pop[-_! ]{0,2}os"),
        "mint" to word("linuxmint|mint|lmde"),
        "opensuse" to Regex("opensuse"),
        "zorin" to Regex("zorin"),
        "ubuntu" to Regex("ubuntu"),
        "debian" to word("debian"),
        "fedora" to word("fedora"),
        "arch" to word("archlinux|arch"),
        "windows" to Regex("windows|" + word("win|winpe").pattern),
    )

    /** The short key of the system, or null when the name does not say. */
    fun of(fileName: String): String? {
        val name = fileName.lowercase()
        return rules.firstOrNull { it.second.containsMatchIn(name) }?.first
    }
}
