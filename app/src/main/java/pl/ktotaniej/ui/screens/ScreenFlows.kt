package pl.ktotaniej.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import pl.ktotaniej.data.AppData
import pl.ktotaniej.ui.LocalToday
import java.time.LocalDate
import pl.ktotaniej.util.AppClock

/**
 * Ciężkie wyliczenie ekranu (ceny w sieciach, koszyk, listy promocji) poza wątkiem głównym.
 * Liczymy od nowa tylko wtedy, gdy [same] mówi, że wejścia się zmieniły; gdy wejścia zmieniają się szybciej,
 * niż liczymy (pisanie zapytania), pośrednie wartości pomijamy i liczymy tylko ostatnią.
 */
internal fun <I, T> computedOffMain(inputs: Flow<I>, same: (I, I) -> Boolean, compute: (I) -> T): Flow<T> =
    inputs.distinctUntilChanged(same).conflate().map { compute(it) }.flowOn(Dispatchers.Default)

/**
 * Dane użytkownika, od których zależą ceny: ustawienia, własne ceny i koszyk – bez historii wyszukiwania,
 * zdjęć itp. AppData zmienia się przez copy(), więc nietknięte listy to te same obiekty: porównujemy je
 * po tożsamości, bez przechodzenia po elementach.
 */
internal fun samePriceData(a: AppData, b: AppData): Boolean =
    a.settings == b.settings && a.userPrices === b.userPrices && a.compare === b.compare

/** ViewModel ekranu z cenami: dzień z [LocalToday] (zmienia się o północy) i wyniki liczone poza wątkiem głównym. */
abstract class PricesViewModel : ViewModel() {
    private val _today = MutableStateFlow(AppClock.today())
    protected val today: StateFlow<LocalDate> = _today.asStateFlow()

    fun setToday(day: LocalDate) {
        _today.value = day
    }

    /** null – jeszcze nie policzone (pierwsze otwarcie ekranu). */
    protected fun <T> Flow<T>.asScreenState(): StateFlow<T?> =
        stateIn<T?>(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

/** Przekazuje ViewModelowi bieżący dzień z [LocalToday]. */
@Composable
fun FollowToday(vm: PricesViewModel) {
    val today = LocalToday.current
    LaunchedEffect(vm, today) { vm.setToday(today) }
}
