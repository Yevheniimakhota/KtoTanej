package pl.ktotaniej.data

/** Owoce i warzywa na wagę – w Open Prices zapisywane jako kategorie, nie kody EAN. */
data class ProduceItem(val tags: List<String>, val namePl: String, val nameRu: String, val aliases: List<String>) {
    val key: String get() = KEY_PREFIX + tags.first()

    fun toProduct() = Product(key = key, name = namePl, quantity = "1 kg", quantityValue = 1.0, quantityUnit = "kg")

    companion object {
        const val KEY_PREFIX = "cat:"
    }
}

object Produce {
    private fun p(namePl: String, nameRu: String, tags: List<String>, vararg aliases: String) =
        ProduceItem(tags, namePl, nameRu, aliases.toList())

    val items: List<ProduceItem> = listOf(
        p("Ziemniaki", "Картофель", listOf("en:potatoes"), "ziemniak", "kartofl", "картоф", "картошк"),
        p("Banany", "Бананы", listOf("en:bananas", "pl:bananas"), "banan", "банан"),
        p("Marchew", "Морковь", listOf("en:carrots"), "marchew", "marchewk", "морков"),
        p("Brokuły", "Брокколи", listOf("en:broccoli"), "brokul", "брокол", "броккол"),
        p("Buraki", "Свёкла", listOf("en:beetroot"), "burak", "свекл", "свёкл"),
        p("Cytryny", "Лимоны", listOf("en:lemons"), "cytryn", "лимон"),
        p("Winogrona", "Виноград", listOf("en:grapes", "en:green-grapes"), "winogron", "виноград"),
        p("Jabłka", "Яблоки", listOf("en:apples", "en:golden-delicious-apples"), "jablk", "jablek", "яблок", "яблоч"),
        p("Cebula", "Лук", listOf("en:onions", "en:yellow-onions", "en:white-onions"), "cebul", "лук реп"),
        p("Mandarynki", "Мандарины", listOf("en:mandarins"), "mandaryn", "мандарин"),
        p("Pomarańcze", "Апельсины", listOf("en:oranges"), "pomarancz", "апельсин"),
        p("Pomidory", "Помидоры", listOf("en:tomatoes", "en:cherry-tomatoes"), "pomidor", "помидор", "томат"),
        p("Papryka", "Перец сладкий", listOf("en:red-bell-peppers", "en:bell-peppers", "en:paprika"), "papryk", "перец"),
        p("Pory", "Лук-порей", listOf("en:leeks"), "pory ", "порей"),
        p("Arbuz", "Арбуз", listOf("en:watermelons"), "arbuz", "арбуз"),
        p("Awokado", "Авокадо", listOf("en:avocados"), "awokado", "авокадо"),
        p("Sałata", "Салат", listOf("en:lettuces", "en:iceberg-lettuce"), "salat", "салат"),
        p("Pieczarki", "Шампиньоны", listOf("en:champignon-mushrooms", "en:mushrooms"), "pieczark", "шампиньон", "грибы"),
        p("Ogórki", "Огурцы", listOf("en:cucumbers"), "ogork", "огурц", "огурец"),
        p("Czosnek", "Чеснок", listOf("en:garlic"), "czosn", "чеснок"),
        p("Gruszki", "Груши", listOf("en:pears"), "grusz", "груш"),
        p("Seler", "Сельдерей", listOf("en:celeriac", "en:celery", "en:celery-stalk"), "seler", "сельдер"),
        p("Kalafior", "Цветная капуста", listOf("en:cauliflowers"), "kalafior", "цветная капуст"),
        p("Imbir", "Имбирь", listOf("en:ginger"), "imbir", "имбир"),
        p("Bataty", "Батат", listOf("en:sweet-potatoes"), "batat", "батат"),
        p("Ananas", "Ананас", listOf("en:pineapple"), "ananas", "ананас"),
        p("Mango", "Манго", listOf("en:mangoes"), "mango", "манго"),
        p("Kiwi", "Киви", listOf("en:kiwis"), "kiwi", "киви"),
        p("Truskawki", "Клубника", listOf("en:strawberries"), "truskaw", "клубник"),
        p("Borówki", "Голубика", listOf("en:blueberries"), "borowk", "голубик", "черник"),
        p("Kapusta", "Капуста", listOf("en:white-cabbage", "en:red-cabbage", "en:cabbages"), "kapust", "капуст"),
        p("Cukinia", "Кабачок", listOf("en:zucchini"), "cukini", "кабач", "цукини"),
        p("Rzodkiewki", "Редис", listOf("en:radishes"), "rzodkiew", "редис"),
        p("Grejpfruty", "Грейпфрут", listOf("en:grapefruits"), "grejpfrut", "грейпфрут"),
        p("Koperek", "Укроп", listOf("en:dill"), "koper", "укроп"),
        p("Śliwki", "Сливы", listOf("en:plums"), "sliwk", "слив"),
        p("Brzoskwinie", "Персики", listOf("en:peaches"), "brzoskwin", "персик"),
        p("Nektarynki", "Нектарины", listOf("en:nectarines"), "nektaryn", "нектарин"),
        p("Maliny", "Малина", listOf("en:raspberries"), "malin", "малин"),
        p("Czereśnie", "Черешня", listOf("en:cherries"), "czeresn", "черешн"),
        p("Kaki", "Хурма", listOf("en:kakis"), "kaki", "хурм"),
    )

    private val byKey = items.associateBy { it.key }

    fun byKey(key: String): ProduceItem? = byKey[key]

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
