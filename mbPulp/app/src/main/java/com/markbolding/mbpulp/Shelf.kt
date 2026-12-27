package com.markbolding.mbpulp

/** A book to find: [gutenberg] is its Project Gutenberg number, [se] its Standard Ebooks page if there is one. */
data class Pick(
    val title: String, val author: String, val year: Int, val gutenberg: Int, val se: String?, val about: String,
) {
    val epub get() = "https://www.gutenberg.org/ebooks/$gutenberg.epub3.images"
    val standard get() = se?.let { "https://standardebooks.org/ebooks/$it" }
    val page get() = "https://www.gutenberg.org/ebooks/$gutenberg"
}

class Group(val name: String, val note: String, val books: List<Pick>)

/** The reading list from the Pulp shelf web page. Everything on it is public domain in the US. */
val SHELF = listOf(
    Group("Traveller-flavored SF", "Free traders, fallen empires and ship-to-ship fights.", listOf(
        Pick("Space Viking", "H. Beam Piper", 1963, 20728, "h-beam-piper/space-viking",
            "Raiders prey on the worlds of a collapsed Federation. One of Traveller’s ancestors."),
        Pick("The Cosmic Computer", "H. Beam Piper", 1963, 20727, "h-beam-piper/the-cosmic-computer",
            "Set before Space Viking: a backwater world hunts a legendary wartime computer."),
        Pick("Little Fuzzy", "H. Beam Piper", 1962, 18137, "h-beam-piper/little-fuzzy",
            "A sunstone prospector meets small creatures that may turn out to be people."),
        Pick("Plague Ship", "Andre Norton", 1956, 16921, "andre-norton/plague-ship",
            "The Free Trader Solar Queen, its crew falling ill, is declared a plague ship."),
        Pick("Triplanetary", "E. E. Smith", 1934, 32706, "e-e-smith/triplanetary",
            "The opening of the Lensman saga, with big fleet battles."),
        Pick("The Skylark of Space", "E. E. Smith & Lee Hawkins Garby", 1928, 20869, "e-e-smith/the-skylark-of-space",
            "The space opera that started it all: a new metal, a ship, and a rival."),
    )),
    Group("Appendix N fantasy", "The old weird stuff early D&D grew out of.", listOf(
        Pick("The Book of Wonder", "Lord Dunsany", 1912, 7477, "lord-dunsany/the-book-of-wonder/sidney-h-sime",
            "Fourteen short tales of thieves, sphinxes and the edge of the world."),
        Pick("Time and the Gods", "Lord Dunsany", 1906, 8183, null,
            "Myths of an invented pantheon, and of the servant they fear: Time."),
        Pick("The House on the Borderland", "William Hope Hodgson", 1908, 10002,
            "william-hope-hodgson/the-house-on-the-borderland",
            "A remote house under siege by swine-things, then flung across time."),
        Pick("The Night Land", "William Hope Hodgson", 1912, 10662, "william-hope-hodgson/the-night-land",
            "The Last Redoubt on a dark, dying Earth. A ready-made megadungeon."),
        Pick("The Moon Pool", "A. Merritt", 1919, 765, "a-merritt/the-moon-pool",
            "A lost world beneath a Pacific ruin, and the thing called the Dweller."),
        Pick("The Wood Beyond the World", "William Morris", 1894, 3055, "william-morris/the-wood-beyond-the-world",
            "A quest romance in deliberately antique prose."),
        Pick("A Princess of Mars", "Edgar Rice Burroughs", 1912, 62, null,
            "John Carter on Barsoom. Sword and planet at its source."),
    )),
    Group("Academic satire", "Universities, skewered.", listOf(
        Pick("Zuleika Dobson", "Max Beerbohm", 1911, 1845, "max-beerbohm/zuleika-dobson",
            "Oxford undergraduates undone by one visitor."),
        Pick("Arcadian Adventures with the Idle Rich", "Stephen Leacock", 1914, 4020, null,
            "Satire of a rich city’s clubs, churches and university."),
    )),
)

private fun plain(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

/** The copy of this pick you already have, if any. Editions add subtitles, so either title may hold the other. */
fun Pick.among(books: List<Book>): Book? {
    val want = plain(title)
    return books.firstOrNull { b ->
        val have = plain(b.title)
        have.isNotEmpty() && (" $want " in " $have " || " $have " in " $want ")
    }
}
