package pl.ktotaniej.data

data class Store(
    val id: String,
    val name: String,
    val color: Long,
    val aliases: List<String>,
    val domains: List<String> = emptyList(),
    val darkText: Boolean = false,
)

object Stores {
    val all: List<Store> = listOf(
        Store("biedronka", "Biedronka", 0xFFD7141A, listOf("biedronka"), listOf("biedronka.pl")),
        Store("lidl", "Lidl", 0xFF0050AA, listOf("lidl"), listOf("lidl.pl")),
        Store("kaufland", "Kaufland", 0xFFA8001C, listOf("kaufland"), listOf("kaufland.pl")),
        Store("auchan", "Auchan", 0xFFDB3A34, listOf("auchan"), listOf("auchan.pl")),
        Store("carrefour", "Carrefour", 0xFF1D4E9E, listOf("carrefour"), listOf("carrefour.pl")),
        Store("dino", "Dino", 0xFFE85D04, listOf("dino"), listOf("marketdino.pl")),
        Store("zabka", "Żabka", 0xFF00843D, listOf("zabka"), listOf("zabka.pl")),
        Store("netto", "Netto", 0xFFFFD100, listOf("netto"), listOf("netto.pl"), darkText = true),
        Store("aldi", "Aldi", 0xFF00205B, listOf("aldi"), listOf("aldi.pl")),
        Store("stokrotka", "Stokrotka", 0xFF5E9E1E, listOf("stokrotka"), listOf("stokrotka.pl")),
        Store("lewiatan", "Lewiatan", 0xFF7B1FA2, listOf("lewiatan"), listOf("lewiatan.pl")),
        Store("intermarche", "Intermarché", 0xFFC8102E, listOf("intermarche"), listOf("intermarche.pl")),
        Store("polomarket", "POLOmarket", 0xFF00838F, listOf("polomarket", "polo market"), listOf("polomarket.pl")),
        Store("leclerc", "E.Leclerc", 0xFF005BAA, listOf("leclerc"), listOf("leclerc.pl")),
        Store("spar", "Spar", 0xFF007A3D, listOf("spar", "eurospar"), listOf("spar.pl")),
        Store("delikatesy_centrum", "Delikatesy Centrum", 0xFF2E7D32, listOf("delikatesy centrum"), listOf("delikatesy.pl")),
        Store("topaz", "Topaz", 0xFF558B2F, listOf("topaz"), listOf("topaz24.pl")),
        Store("selgros", "Selgros", 0xFF8D6E63, listOf("selgros"), listOf("selgros.pl")),
        Store("makro", "Makro", 0xFF283593, listOf("makro"), listOf("makro.pl")),
        Store("rossmann", "Rossmann", 0xFFC3002F, listOf("rossmann"), listOf("rossmann.pl")),
        Store("hebe", "Hebe", 0xFFE5007E, listOf("hebe"), listOf("hebe.pl")),
        Store("frisco", "Frisco", 0xFF6A9A1F, listOf("frisco"), listOf("frisco.pl")),
    )

    val defaultSelected = listOf("biedronka", "lidl", "kaufland", "auchan", "carrefour", "dino", "stokrotka", "zabka")

    private val byId = all.associateBy { it.id }
    private val patterns: List<Pair<Store, List<Regex>>> = all.map { s ->
        s to s.aliases.map { Regex("(^|[^a-z0-9])" + Regex.escape(it) + "($|[^a-z0-9])") }
    }

    fun byId(id: String?): Store? = id?.let { byId[it] }

    /** Rozpoznaje sieć po nazwie sklepu, np. „Carrefour Market” → Carrefour. */
    fun match(raw: String?): Store? {
        if (raw.isNullOrBlank()) return null
        val text = raw.normalized()
        // wybieramy sieć, której nazwa występuje najwcześniej w tekście
        return patterns.mapNotNull { (store, regexes) ->
            regexes.mapNotNull { it.find(text)?.range?.first }.minOrNull()?.let { store to it }
        }.minByOrNull { it.second }?.first
    }

    fun matchDomain(url: String?): Store? {
        val u = url?.lowercase() ?: return null
        return all.firstOrNull { s -> s.domains.any { u.contains(it) } }
    }
}
