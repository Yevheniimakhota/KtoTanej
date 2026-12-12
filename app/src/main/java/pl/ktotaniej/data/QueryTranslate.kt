package pl.ktotaniej.data

/**
 * Wyszukiwanie po rosyjsku i ukraińsku: „масло” → „masło”, „курица” → „kurczak”, „картопля” → „ziemniaki”.
 * Nazwy w gazetkach są po polsku, więc słowa zapytania zamieniamy na polskie (po początku słowa, bez końcówek).
 * Owoce i warzywa mają też własne nazwy rosyjskie w [Produce].
 */
object QueryTranslate {
    /** Początek słowa (ru / uk) → polskie słowo do wyszukania. */
    private val WORDS: List<Pair<String, String>> = listOf(
        // nabiał
        "молок" to "mleko", "молоч" to "mleko", "масл" to "masło", "сливоч" to "masło", "вершков" to "masło", "маргарин" to "margaryna",
        "сыр" to "ser", "сир" to "ser", "творог" to "twaróg", "творож" to "twaróg", "сирок" to "serek",
        "сметан" to "śmietana", "сливк" to "śmietanka", "вершк" to "śmietanka", "йогурт" to "jogurt",
        "кефир" to "kefir", "кефір" to "kefir", "ряженк" to "kefir", "яйц" to "jaja", "яйк" to "jaja",
        "моцарел" to "mozzarella", "гауд" to "gouda", "эдам" to "edam", "едам" to "edam", "пармезан" to "parmezan",
        "фет" to "feta", "брынз" to "bryndza", "бринз" to "bryndza",
        // pieczywo, sypkie
        "хлеб" to "chleb", "хліб" to "chleb", "булк" to "bułka", "булоч" to "bułka", "батон" to "bagietka",
        "мук" to "mąka", "борошн" to "mąka", "сахар" to "cukier", "цукор" to "cukier", "соль" to "sól",
        "сіль" to "sól", "рис" to "ryż", "греч" to "gryczana", "макарон" to "makaron", "спагет" to "spaghetti",
        "овсян" to "płatki owsiane", "вівсян" to "płatki owsiane", "хлопь" to "płatki", "пластівц" to "płatki",
        "пшен" to "kasza jaglana", "крупа" to "kasza", "круп" to "kasza",
        // tłuszcze, przyprawy
        "подсолнеч" to "olej", "соняшн" to "olej", "растител" to "olej", "олія" to "olej", "олії" to "olej",
        "оливк" to "oliwa", "оливков" to "oliwa", "уксус" to "ocet", "оцет" to "ocet", "кетчуп" to "ketchup",
        "майонез" to "majonez", "горчиц" to "musztarda", "гірчиц" to "musztarda", "дрожж" to "drożdże",
        "дріжд" to "drożdże", "перец молот" to "pieprz", "соус" to "sos",
        // napoje
        "кофе" to "kawa", "кава" to "kawa", "каву" to "kawa", "чай" to "herbata", "сок" to "sok", "сік" to "sok",
        "вод" to "woda", "минерал" to "woda mineralna", "газиров" to "napój gazowany", "лимонад" to "napój",
        "какао" to "kakao", "нектар" to "nektar",
        // mięso i ryby
        "куриц" to "kurczak", "курк" to "kurczak", "курин" to "kurczak", "курят" to "kurczak", "курч" to "kurczak",
        "индейк" to "indyk", "індич" to "indyk", "свинин" to "wieprzowy", "свин" to "wieprzowy",
        "говядин" to "wołowina", "яловичин" to "wołowina", "фарш" to "mielone", "колбас" to "kiełbasa",
        "ковбас" to "kiełbasa", "сосиск" to "parówki", "сардельк" to "parówki", "ветчин" to "szynka",
        "шинк" to "szynka", "бекон" to "boczek", "сало" to "słonina", "филе" to "filet", "філе" to "filet",
        "грудк" to "pierś", "крылыш" to "skrzydełka", "крильц" to "skrzydełka", "окороч" to "udko",
        "стейк" to "stek", "печен" to "wątróbka", "рыб" to "ryba", "риб" to "ryba", "лосос" to "łosoś",
        "семг" to "łosoś", "сельд" to "śledź", "оселед" to "śledź", "селед" to "śledź", "скумбри" to "makrela",
        "тунец" to "tuńczyk", "тунц" to "tuńczyk", "тунець" to "tuńczyk", "треск" to "dorsz", "тріск" to "dorsz",
        "карп" to "karp", "креветк" to "krewetki", "кальмар" to "kalmary", "пельмен" to "pierogi",
        "варен" to "pierogi", "вареник" to "pierogi",
        // słodycze i przekąski
        "шоколад" to "czekolada", "конфет" to "cukierki", "цукерк" to "cukierki", "печень" to "ciastka",
        "печив" to "ciastka", "торт" to "tort", "пирож" to "ciasto", "морожен" to "lody", "морозив" to "lody",
        "чипс" to "chipsy", "орех" to "orzechy", "горіх" to "orzechy", "арахис" to "orzeszki", "арахіс" to "orzeszki",
        "мед" to "miód", "мід" to "miód", "варенье" to "dżem", "джем" to "dżem", "вафл" to "wafle",
        "мармелад" to "żelki", "желейн" to "żelki", "жувальн" to "guma", "жвачк" to "guma", "батончик" to "baton",
        "сухар" to "sucharki", "крекер" to "krakersy",
        // przetwory i inne
        "консерв" to "konserwa", "горошек" to "groszek", "горошок" to "groszek", "кукуруз" to "kukurydza",
        "фасол" to "fasola", "квасол" to "fasola", "оливки" to "oliwki", "маслин" to "oliwki",
        "огурцы соленые" to "ogórki kiszone", "квашен" to "kapusta kiszona", "пицц" to "pizza", "піц" to "pizza",
        "суп" to "zupa", "бульон" to "bulion",
        // warzywa i owoce po ukraińsku (rosyjskie są w Produce)
        "картопл" to "ziemniaki", "цибул" to "cebula", "морква" to "marchew", "моркв" to "marchew",
        "буряк" to "buraki", "огірк" to "ogórki", "огірок" to "ogórki", "помідор" to "pomidory",
        "яблук" to "jabłka", "апельсин" to "pomarańcze", "мандарин" to "mandarynki", "лимон" to "cytryny",
        "груш" to "gruszki", "часник" to "czosnek", "гриб" to "pieczarki", "печериц" to "pieczarki",
        "хурм" to "kaki", "капуст" to "kapusta", "салат" to "sałata", "кріп" to "koperek", "петрушк" to "pietruszka",
        "полуниц" to "truskawki", "слив" to "śliwki", "персик" to "brzoskwinie", "кавун" to "arbuz",
        "диня" to "melon", "дині" to "melon", "ківі" to "kiwi", "банан" to "banany", "виноград" to "winogrona",
        // chemia i dom
        "мыл" to "mydło", "мил" to "mydło", "шампун" to "szampon", "гель для душ" to "żel pod prysznic",
        "порошок" to "proszek do prania", "пральн" to "proszek do prania", "стиральн" to "proszek do prania",
        "туалетн" to "papier toaletowy", "зубн" to "pasta do zębów", "подгузн" to "pieluchy", "підгузк" to "pieluchy",
        "салфетк" to "chusteczki", "серветк" to "chusteczki", "корм" to "karma", "кошек" to "dla kota",
        "котів" to "dla kota", "собак" to "dla psa",
    ).map { (k, v) -> k.normalized() to v }.sortedByDescending { it.first.length } // najdłuższe dopasowanie najpierw

    private val CYRILLIC = Regex("[\\u0400-\\u04FF]")

    /** Czy zapytanie jest pisane cyrylicą. */
    fun isCyrillic(query: String): Boolean = CYRILLIC.containsMatchIn(query)

    /**
     * Polskie zapytanie dla rosyjskiego lub ukraińskiego („сливочное масло” → „masło”, „масло подсолнечное” →
     * „olej”) albo null, gdy żadnego słowa nie znamy. Słowa bez tłumaczenia (przymiotniki) są pomijane.
     */
    fun toPolish(query: String): String? {
        if (!isCyrillic(query)) return null
        val text = query.normalized()
        val words = text.split(Regex("[^\\p{L}0-9%,.]+")).filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        // najpierw zwroty z dwóch słów („туалетная бумага” – nie)
        WORDS.filter { (k, _) -> ' ' in k && text.contains(k) }.forEach { out += it.second }
        for (w in words) {
            if (!isCyrillic(w)) {
                out += w // marka albo liczba („кофе jacobs”, „молоко 2%”)
                continue
            }
            val hit = WORDS.firstOrNull { (k, _) -> ' ' !in k && (w.startsWith(k) || k.length >= 4 && k.startsWith(w) && w.length >= 3) }
            if (hit != null) out += hit.second
        }
        // „масло подсолнечное” to olej, nie masło
        if ("olej" in out || "oliwa" in out) out.remove("masło")
        return out.distinct().joinToString(" ").takeIf { it.isNotBlank() && out.any { o -> !o.first().isDigit() } }
    }
}
