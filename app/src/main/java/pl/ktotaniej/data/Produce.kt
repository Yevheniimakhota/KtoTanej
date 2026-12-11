package pl.ktotaniej.data

/** Owoce i warzywa na wagę – w Open Prices zapisywane jako kategorie, nie kody EAN. */
data class ProduceItem(
    val tags: List<String>,
    val namePl: String,
    val nameRu: String,
    val aliases: List<String>,
    /** Obrazek zastępczy (gdy brak zdjęcia); pokazywany tylko, jeśli telefon ma taki znak w czcionce. */
    val emoji: String? = null,
) {
    val key: String get() = KEY_PREFIX + tags.first()

    fun toProduct() = Product(key = key, name = namePl, quantity = "1 kg", quantityValue = 1.0, quantityUnit = "kg")

    companion object {
        const val KEY_PREFIX = "cat:"
    }
}

object Produce {
    private fun p(namePl: String, emoji: String?, nameRu: String, tags: List<String>, vararg aliases: String) =
        ProduceItem(tags, namePl, nameRu, aliases.toList(), emoji)

    val items: List<ProduceItem> = listOf(
        p("Ziemniaki", "🥔", "Картофель", listOf("en:potatoes"), "ziemniak", "kartofl", "картоф", "картошк"),
        p("Banany", "🍌", "Бананы", listOf("en:bananas", "pl:bananas"), "banan", "банан"),
        p("Marchew", "🥕", "Морковь", listOf("en:carrots"), "marchew", "marchewk", "морков"),
        p("Brokuły", "🥦", "Брокколи", listOf("en:broccoli"), "brokul", "брокол", "броккол"),
        p("Buraki", null, "Свёкла", listOf("en:beetroot"), "burak", "свекл", "свёкл"),
        p("Cytryny", "🍋", "Лимоны", listOf("en:lemons"), "cytryn", "лимон"),
        p("Winogrona", "🍇", "Виноград", listOf("en:grapes", "en:green-grapes"), "winogron", "виноград"),
        p("Jabłka", "🍎", "Яблоки", listOf("en:apples", "en:golden-delicious-apples"), "jablk", "jablek", "яблок", "яблоч"),
        p("Cebula", "🧅", "Лук", listOf("en:onions", "en:yellow-onions", "en:white-onions"), "cebul", "лук реп"),
        p("Mandarynki", "🍊", "Мандарины", listOf("en:mandarins"), "mandaryn", "мандарин"),
        p("Pomarańcze", "🍊", "Апельсины", listOf("en:oranges"), "pomarancz", "апельсин"),
        p("Pomidory", "🍅", "Помидоры", listOf("en:tomatoes", "en:cherry-tomatoes"), "pomidor", "помидор", "томат"),
        p("Papryka", "🫑", "Перец сладкий", listOf("en:red-bell-peppers", "en:bell-peppers", "en:paprika"), "papryk", "перец"),
        p("Pory", null, "Лук-порей", listOf("en:leeks"), "pory ", "порей"),
        p("Arbuz", "🍉", "Арбуз", listOf("en:watermelons"), "arbuz", "арбуз"),
        p("Awokado", "🥑", "Авокадо", listOf("en:avocados"), "awokado", "авокадо"),
        p("Sałata", "🥬", "Салат", listOf("en:lettuces", "en:iceberg-lettuce"), "salat", "салат"),
        p("Pieczarki", "🍄", "Шампиньоны", listOf("en:champignon-mushrooms", "en:mushrooms"), "pieczark", "шампиньон", "грибы"),
        p("Ogórki", "🥒", "Огурцы", listOf("en:cucumbers"), "ogork", "огурц", "огурец"),
        p("Czosnek", "🧄", "Чеснок", listOf("en:garlic"), "czosn", "чеснок"),
        p("Gruszki", "🍐", "Груши", listOf("en:pears"), "grusz", "груш"),
        p("Seler", null, "Сельдерей", listOf("en:celeriac", "en:celery", "en:celery-stalk"), "seler", "сельдер"),
        p("Kalafior", null, "Цветная капуста", listOf("en:cauliflowers"), "kalafior", "цветная капуст"),
        p("Imbir", "🫚", "Имбирь", listOf("en:ginger"), "imbir", "имбир"),
        p("Bataty", "🍠", "Батат", listOf("en:sweet-potatoes"), "batat", "батат"),
        p("Ananas", "🍍", "Ананас", listOf("en:pineapple"), "ananas", "ананас"),
        p("Mango", "🥭", "Манго", listOf("en:mangoes"), "mango", "манго"),
        p("Kiwi", "🥝", "Киви", listOf("en:kiwis"), "kiwi", "киви"),
        p("Truskawki", "🍓", "Клубника", listOf("en:strawberries"), "truskaw", "клубник"),
        p("Borówki", "🫐", "Голубика", listOf("en:blueberries"), "borowk", "голубик", "черник"),
        p("Kapusta", "🥬", "Капуста", listOf("en:white-cabbage", "en:red-cabbage", "en:cabbages"), "kapust", "капуст"),
        p("Cukinia", "🥒", "Кабачок", listOf("en:zucchini"), "cukini", "кабач", "цукини"),
        p("Rzodkiewki", null, "Редис", listOf("en:radishes"), "rzodkiew", "редис"),
        p("Grejpfruty", "🍊", "Грейпфрут", listOf("en:grapefruits"), "grejpfrut", "грейпфрут"),
        p("Koperek", "🌿", "Укроп", listOf("en:dill"), "koper", "укроп"),
        p("Śliwki", null, "Сливы", listOf("en:plums"), "sliwk", "слив"),
        p("Brzoskwinie", "🍑", "Персики", listOf("en:peaches"), "brzoskwin", "персик"),
        p("Nektarynki", "🍑", "Нектарины", listOf("en:nectarines"), "nektaryn", "нектарин"),
        p("Maliny", null, "Малина", listOf("en:raspberries"), "malin", "малин"),
        p("Czereśnie", "🍒", "Черешня", listOf("en:cherries"), "czeresn", "черешн"),
        p("Kaki", null, "Хурма", listOf("en:kakis"), "kaki", "хурм"),
    )

    private val byKey = items.associateBy { it.key }

    fun byKey(key: String): ProduceItem? = byKey[key]

    /** Odmiany, których nie porównujemy ze zwykłymi (szalotka ≠ cebula, pomidory czekoladowe ≠ pomidory). */
    private val OTHER_VARIETY = listOf(
        "szalotk", "dymk", "czekoladow", "koktajl", "malinow", "suszon", "mrozon", "kandyz", "nashi", "bio", "eko",
    )

    /**
     * Owoc lub warzywo z nazwy oferty sklepu, np. „Ryneczek Lidla Polskie jabłka Szampion, luzem” → Jabłka.
     * Tylko jednoznaczne dopasowania – lepiej nie porównać niż porównać różne produkty.
     */
    fun matchTitle(title: String): ProduceItem? {
        val words = title.normalized().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
        if (words.any { w -> OTHER_VARIETY.any { w.startsWith(it) || w == it } }) return null
        return items.filter { item ->
            val names = (listOf(item.namePl) + item.aliases).map { it.normalized().trim() }
                .filter { a -> a.length >= 4 && a.all { it in 'a'..'z' } }
            words.any { w -> names.any { a -> w.startsWith(a) || a.startsWith(w) && w.length >= 5 } }
        }.singleOrNull()
    }

    /** Dopasowanie po początku słowa, np. „bana” → Banany, „яблоки” → Jabłka. */
    fun search(query: String): List<ProduceItem> {
        val q = query.normalized().trim()
        if (q.length < 3) return emptyList()
        return items.filter { item ->
            (listOf(item.namePl, item.nameRu) + item.aliases).any { alias ->
                val a = alias.normalized().trim()
                a.startsWith(q) || (a.length >= 4 && q.startsWith(a))
            }
        }
    }
}
