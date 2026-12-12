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

    /** Karta tego owocu lub warzywa na sztuki („Awokado”, „Kaki” po 1,99 zł za sztukę) – osobno od ceny za kg. */
    val pieceKey: String get() = key + PIECE_SUFFIX

    fun toProduct() = Product(key = key, name = namePl, quantity = "1 kg", quantityValue = 1.0, quantityUnit = "kg")

    fun toPieceProduct() = Product(key = pieceKey, name = namePl, quantity = "1 szt.")

    companion object {
        const val KEY_PREFIX = "cat:"
        const val PIECE_SUFFIX = "@szt"

        /** Czy [key] to karta owocu lub warzywa na sztuki ([pieceKey]). */
        fun isPieceKey(key: String) = key.startsWith(KEY_PREFIX) && key.endsWith(PIECE_SUFFIX)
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
        p("Pory", null, "Лук-порей", listOf("en:leeks"), "pory ", "por", "порей"),
        p("Arbuz", "🍉", "Арбуз", listOf("en:watermelons"), "arbuz", "арбуз"),
        p("Awokado", "🥑", "Авокадо", listOf("en:avocados"), "awokado", "авокадо"),
        p("Sałata", "🥬", "Салат", listOf("en:lettuces", "en:iceberg-lettuce"), "salat", "салат"),
        p("Pieczarki", "🍄", "Шампиньоны", listOf("en:champignon-mushrooms", "en:mushrooms"), "pieczark", "шампиньон", "грибы"),
        p("Ogórki", "🥒", "Огурцы", listOf("en:cucumbers"), "ogork", "ogorek", "огурц", "огурец"),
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
        p("Granaty", null, "Гранат", listOf("en:pomegranates"), "granat", "гранат"),
        p("Pomelo", null, "Помело", listOf("en:pomelos"), "pomelo", "помело"),
        p("Klementynki", "🍊", "Клементины", listOf("en:clementines"), "klementyn", "клементин"),
        p("Marakuja", null, "Маракуйя", listOf("en:passion-fruits"), "marakuj", "маракуй"),
        p("Brukselka", null, "Брюссельская капуста", listOf("en:brussels-sprouts"), "brukselk", "брюссельск"),
        p("Pietruszka", null, "Петрушка (корень)", listOf("en:parsley-roots"), "pietruszk", "петрушк"),
        p("Melon", "🍈", "Дыня", listOf("en:melons"), "melon", "дын"),
    )

    private val byKey = items.associateBy { it.key }

    fun byKey(key: String): ProduceItem? = byKey[key.removeSuffix(ProduceItem.PIECE_SUFFIX)]

    /** Karta owocu lub warzywa: na kg albo na sztuki ([ProduceItem.pieceKey]). */
    fun product(key: String): Product? =
        byKey(key)?.let { if (ProduceItem.isPieceKey(key)) it.toPieceProduct() else it.toProduct() }

    /**
     * Przetwory, nie świeże owoce i warzywa: kiszone, z puszki, mrożone, suszone („Ogórki kiszone”,
     * „Pomidory krojone”, „Mandarynki ALL Seasons” w syropie) – to inne produkty niż te z warzywniaka.
     */
    private val PROCESSED = listOf(
        "kiszon", "kwaszon", "gotowan", "tart", "puszk", "puszc", "zasmaz", "liofiliz", "konserw", "marynow",
        "pieczon", "smazon", "krojon", "grzyb", "drylowan", "syrop", "zalew", "suszon", "susz", "mrozon", "mrozn",
        "kandyz", "kalifornijsk", "seasons", "plastr", "kawalk", "mielon", "granulow", "soft", "nalecz",
        "czekoladzi",
    )

    /** Pierwsze słowo, które nie jest owocem ani warzywem, tylko daniem lub przetworem („Sałatka”, „Sok”). */
    private val NOT_HEAD = listOf(
        "salatk", "surowk", "lazank", "farsz", "pasztecik", "zapiekank", "konfitur", "kwasek", "skork", "pulp",
        "produkt", "sok", "napoj", "mix", "miks", "polksiezyc", "szarlotk", "rolki", "fit", "chips", "dzem", "mus",
        "pure", "warzywa", "owoce", "wloszczyzn", "zupa", "sol", "przecier", "koncentrat", "nektar",
    )

    /** Słowa przed nazwą owocu: „Polskie jabłka”, „Ryneczek Lidla”, „Świeże pieczarki”. */
    private val PREFIX = setOf(
        "polska", "polskie", "polski", "swieze", "swiezy", "swieza", "ryneczek", "lidla", "nasze", "nasz", "nasza",
    )

    /**
     * Odmiany porównywane tylko między sobą (szalotka ≠ cebula, pomidory malinowe ≠ pomidory, BIO ≠ zwykłe,
     * sałata rzymska ≠ lodowa) – w nazwie grupy jest słowo odmiany.
     */
    private val VARIETY = listOf(
        "szalotk", "dymk", "czekoladow", "koktajl", "malinow", "daktylow", "truskawkow", "cherry", "rzymsk",
        "lodow", "maslow", "rukol", "gold", "bio", "eko", "pekinsk", "wlosk", "nashi", "mini", "baby",
        "czerwon", "zolt", "zielon", "bial", "golabk", "gruntow", "mlod", "naciow", "jasn", "ciemn", "rozow",
        "papryczkow", "szpiczast", "lisc",
    )

    /** Krótkie słowa odmian – tylko całe („Mini”, ale nie „Minipasztecik”). */
    private val EXACT_VARIETY = setOf("mini", "baby", "bio", "eko", "gold")

    /** Słowo odmiany, które dla danego owocu lub warzywa jest zwykłe („Awokado zielone”, „Kapusta biała”). */
    private val PLAIN_COLOR = mapOf(
        "cat:en:avocados" to setOf("zielon"),
        "cat:en:cucumbers" to setOf("zielon"),
        "cat:en:white-cabbage" to setOf("bial"),
        "cat:en:onions" to setOf("zolt"),
        "cat:en:red-bell-peppers" to setOf("czerwon"),
        "cat:en:kiwis" to setOf("zielon"),
        "cat:en:apples" to setOf("gold"),
        "cat:en:beetroot" to setOf("czerwon"),
    )

    /** Polskie nazwy i rdzenie („jablk”) każdej pozycji – do dopasowania nazw ofert. */
    private val titleNames: List<Pair<ProduceItem, List<String>>> by lazy {
        items.map { item ->
            item to (listOf(item.namePl) + item.aliases).map { it.normalized().trim() }
                .filter { a -> a.length >= 3 && a.all { it in 'a'..'z' } }
        }
    }

    /** Słoik: „850 g/450 g” (waga z zalewą / po odsączeniu) – przetwór. */
    private val JAR = Regex("""\d+\s*g\s*/\s*\d+\s*g""")

    /** Owoc lub warzywo z nazwy oferty i odmiana ([variety], np. „malinow”, „bio”) albo null. */
    data class Match(val item: ProduceItem, val variety: String?)

    /**
     * Owoc lub warzywo z nazwy oferty sklepu, np. „Ryneczek Lidla Polskie jabłka Szampion, luzem” → Jabłka.
     * Liczy się pierwsze słowo nazwy (bez „Polskie”, „Ryneczek Lidla”): „Sałatka z pomidorami” to nie pomidory,
     * a „Sok pomarańczowy” – nie pomarańcze. Tylko jednoznaczne dopasowania – lepiej nie porównać niż
     * porównać różne produkty.
     */
    fun classify(title: String): Match? {
        val text = title.normalized()
        val words = text.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
        if (words.any { w -> PROCESSED.any { w.startsWith(it) } } || JAR.containsMatchIn(text)) return null
        val varietyOf = { w: String -> VARIETY.firstOrNull { if (it in EXACT_VARIETY) w == it else w.startsWith(it) } }
        val head = words.firstOrNull { w -> w !in PREFIX && w.all { it in 'a'..'z' } && varietyOf(w) == null }
            ?: return null
        if (NOT_HEAD.any { head.startsWith(it) }) return null
        val item = titleNames.filter { (_, names) ->
            names.any { a -> head == a || a.length >= 4 && (head.startsWith(a) || a.startsWith(head) && head.length >= 5) }
        }.singleOrNull()?.first ?: return null
        val plain = PLAIN_COLOR[item.key].orEmpty()
        val variety = words.mapNotNull(varietyOf).firstOrNull { it !in plain }
            ?.let { if (it == "eko") "bio" else it }
        return Match(item, variety)
    }

    /** Ogólna karta owocu lub warzywa (bez odmiany), np. „Polskie jabłka, luzem” → Jabłka. */
    fun matchTitle(title: String): ProduceItem? = classify(title)?.takeIf { it.variety == null }?.item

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
