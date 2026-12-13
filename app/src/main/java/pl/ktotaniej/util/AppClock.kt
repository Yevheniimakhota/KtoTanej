package pl.ktotaniej.util

import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Zegar aplikacji: dzisiejsza data, bieżący czas i strefa czasowa z jednego miejsca. Testy zrzutów ekranu ustawiają
 * stały zegar (piątek 11.12.2026 – dzień danych testowych), żeby zrzuty były takie same każdego dnia.
 * Bez ustawionego zegara strefa jest czytana przy każdym wywołaniu, więc zmiana strefy w telefonie działa od razu.
 */
object AppClock {
    @Volatile
    var fixed: Clock? = null

    private fun clock(): Clock = fixed ?: Clock.systemDefaultZone()

    fun today(): LocalDate = LocalDate.now(clock())

    fun now(): LocalDateTime = LocalDateTime.now(clock())

    fun millis(): Long = clock().millis()

    fun zone(): ZoneId = clock().zone
}
