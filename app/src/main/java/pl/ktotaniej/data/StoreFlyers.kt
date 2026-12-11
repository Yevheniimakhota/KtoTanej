package pl.ktotaniej.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate

/** Gazetka sklepu do obejrzenia w aplikacji (strona sklepu w przeglądarce wbudowanej). */
@Serializable
data class StoreFlyer(
    val id: String,
    val storeId: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
    /** Data początku z nazwy gazetki („od 11.12”), jeśli jest. */
    val validFrom: String? = null,
    /** Ostatni dzień gazetki, jeśli sklep go podaje (Dino). */
    val validTo: String? = null,
) {
    fun validFromDate(): LocalDate? = validFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun validToDate(): LocalDate? = validTo?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}

/** Źródło listy gazetek jednej sieci. */
interface FlyerProvider {
    val storeId: String
    suspend fun fetchFlyers(previous: List<StoreFlyer>): List<StoreFlyer>
}

/** Strony z gazetkami sieci – otwierane w przeglądarce wbudowanej (sprawdzone 12.2026). */
object FlyerPages {
    val byStore: Map<String, String> = linkedMapOf(
        "biedronka" to "https://www.biedronka.pl/pl/gazetki",
        "lidl" to "https://www.lidl.pl/c/nasze-gazetki/s10008614",
        "aldi" to "https://www.aldi.pl/gazetki.html",
        "dino" to "https://marketdino.pl/gazetki/lista/standard",
        "netto" to "https://www.netto.pl/gazetka-netto/",
        "auchan" to "https://www.auchan.pl/pl/gazetki",
        "stokrotka" to "https://stokrotka.pl/oferta/gazetki-promocyjne/",
        "intermarche" to "https://intermarche.pl/gazetka",
        "zabka" to "https://www.zabka.pl/gazetka-spozywcza/",
    )
}

/**
 * Lista gazetek ze strony biedronka.pl/pl/gazetki (zwykły HTML, robots.txt pozwala).
 * Samej treści gazetki nie pobieramy – ogląda się ją w aplikacji jak w przeglądarce.
 */
object BiedronkaFlyers {
    const val STORE_ID = "biedronka"
    const val LIST_URL = "https://www.biedronka.pl/pl/gazetki"

    private val LINK = Regex(
        """<a\b[^>]*href="((?:https://www\.biedronka\.pl)?/pl/press,id,([a-z0-9]+),title,([a-z0-9-]+))[^"]*"[^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val IMG = Regex("""<img\b[^>]*\bsrc="(https://[^"]+)"""", RegexOption.IGNORE_CASE)
    private val SLUG_DATE = Regex("""(?:^|-)od-(\d{1,2})-(\d{1,2})(?:-|$)""")
    private val TITLE = Regex("""<title>\s*(.*?)\s*</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    fun parseList(html: String, today: LocalDate): List<StoreFlyer> {
        val byId = LinkedHashMap<String, StoreFlyer>()
        for (m in LINK.findAll(html)) {
            val (path, id, slug, inner) = m.destructured
            val url = if (path.startsWith("http")) path else "https://www.biedronka.pl$path"
            val cover = IMG.find(inner)?.groupValues?.get(1)
            val old = byId[id]
            if (old != null && (old.coverUrl != null || cover == null)) continue
            byId[id] = StoreFlyer(
                id = "$STORE_ID:$id",
                storeId = STORE_ID,
                title = humanize(slug),
                url = url,
                coverUrl = cover,
                validFrom = slugDate(slug, today)?.toString(),
            )
        }
        return byId.values.toList()
    }

    /** „tani-weekend-od-11-12” → 11.12 (rok najbliższy dzisiejszej dacie). */
    fun slugDate(slug: String, today: LocalDate): LocalDate? {
        val m = SLUG_DATE.find(slug) ?: return null
        val day = m.groupValues[1].toInt()
        val month = m.groupValues[2].toInt()
        return listOf(today.year - 1, today.year, today.year + 1)
            .mapNotNull { y -> runCatching { LocalDate.of(y, month, day) }.getOrNull() }
            .minByOrNull { kotlin.math.abs(it.toEpochDay() - today.toEpochDay()) }
    }

    /** Nazwa z adresu, gdy nie znamy tytułu strony (adres gubi polskie litery). */
    fun humanize(slug: String): String {
        val text = slug.replace(Regex("""-od-(\d{1,2})-(\d{1,2})$""")) { " od ${it.groupValues[1]}.${it.groupValues[2]}" }
            .replace('-', ' ')
            .trim()
        return text.replaceFirstChar { it.uppercase() }
    }

    /** „Tani weekend od 11.12 - Gazetka - Biedronka.pl” → „Tani weekend od 11.12”. */
    fun pageTitle(html: String): String? = TITLE.find(html)?.groupValues?.get(1)
        ?.replace(Regex("""\s*-\s*Gazetka\s*-\s*Biedronka\.pl\s*$""", RegexOption.IGNORE_CASE), "")
        ?.replace("&amp;", "&")
        ?.trim()
        ?.takeIf { it.isNotEmpty() && !it.equals("Biedronka.pl", ignoreCase = true) }

    /**
     * Gazetki z ostatnich 3 tygodni, zapowiedziane i bez daty (katalogi):
     * najpierw aktualne od najnowszej, potem zapowiedziane, na końcu katalogi.
     */
    fun relevant(list: List<StoreFlyer>, today: LocalDate): List<StoreFlyer> = list
        .filter { f -> f.validFromDate()?.let { !it.isBefore(today.minusDays(21)) } ?: true }
        .filter { f -> f.validToDate()?.let { !it.isBefore(today) } ?: true }
        .sortedWith(
            compareBy<StoreFlyer> { f ->
                val d = f.validFromDate()
                when {
                    d == null -> 2
                    d.isAfter(today) -> 1
                    else -> 0
                }
            }.thenByDescending { it.validFromDate()?.toEpochDay()?.let { d -> if (d > today.toEpochDay()) -d else d } ?: 0 },
        )
}

class BiedronkaFlyerProvider(
    private val client: OkHttpClient,
    private val today: () -> LocalDate = LocalDate::now,
    private val pauseMs: Long = 500,
) : FlyerProvider {
    override val storeId = BiedronkaFlyers.STORE_ID

    override suspend fun fetchFlyers(previous: List<StoreFlyer>): List<StoreFlyer> {
        val html = get(BiedronkaFlyers.LIST_URL) ?: throw IOException("HTTP 404")
        val list = BiedronkaFlyers.parseList(html, today())
        if (list.isEmpty()) throw IOException("Brak gazetek na stronie")
        val known = previous.associateBy { it.id }
        // prawdziwy tytuł (z polskimi literami) pobieramy raz dla każdej nowej gazetki
        return list.take(MAX_FLYERS).map { f ->
            known[f.id]?.takeIf { it.title != f.title }?.let { return@map f.copy(title = it.title) }
            delay(pauseMs)
            val title = runCatching { get(f.url)?.let(BiedronkaFlyers::pageTitle) }.getOrNull()
            if (title != null) f.copy(title = title) else f
        }
    }

    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("Accept", "text/html").header("Accept-Language", "pl-PL,pl;q=0.9").build()
        client.newCall(request).execute().use { r ->
            when {
                r.code == 404 -> null
                !r.isSuccessful -> throw IOException("HTTP ${r.code}")
                else -> r.body?.string()
            }
        }
    }

    companion object {
        private const val MAX_FLYERS = 20
    }
}
