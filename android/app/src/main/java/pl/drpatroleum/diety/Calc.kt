package pl.drpatroleum.diety

import java.time.Duration
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.max

/** Stawka diety krajowej za dobę (rozporządzenie MPiPS z 29.01.2013 r., od 01.01.2023 r.). */
const val DOMESTIC_DIET = 45.0

/** Długość podróży rozbita na pełne doby i resztę. */
data class TripLength(val totalMinutes: Long) {
    val days: Long get() = totalMinutes / MINUTES_PER_DAY
    val remainderMinutes: Long get() = totalMinutes % MINUTES_PER_DAY
    val hours: Long get() = remainderMinutes / 60
    val minutes: Long get() = remainderMinutes % 60

    /** Liczba rozpoczętych dób (do ryczałtu za komunikację miejscową). */
    val startedDays: Long get() = days + if (remainderMinutes > 0) 1 else 0

    fun describe(): String =
        "${days} ${if (days == 1L) "dzień" else "dni"}, " +
            "${hours} ${plural(hours, "godzina", "godziny", "godzin")} i " +
            "${minutes} ${plural(minutes, "minuta", "minuty", "minut")}"

    companion object {
        const val MINUTES_PER_DAY = 24L * 60L

        fun between(start: LocalDateTime, end: LocalDateTime): TripLength =
            TripLength(Duration.between(start, end).toMinutes())
    }
}

fun plural(n: Long, one: String, few: String, many: String): String = when {
    n == 1L -> one
    n % 10 in 2L..4L && n % 100 !in 12L..14L -> few
    else -> many
}

enum class Vehicle(val label: String, val ratePerKm: Double) {
    CAR_SMALL("Samochód do 900 cm³", 0.89),
    CAR_BIG("Samochód ponad 900 cm³", 1.15),
    MOTORCYCLE("Motocykl", 0.69),
    MOPED("Motorower", 0.42),
}

data class Meals(val breakfasts: Int = 0, val dinners: Int = 0, val suppers: Int = 0)

/** Ryczałt za przejazd prywatnym pojazdem; zawsze w PLN. */
data class Mileage(val km: Double, val vehicle: Vehicle) {
    val amount: Double get() = km * vehicle.ratePerKm
}

data class Line(val label: String, val amount: Double)

data class Result(
    val length: TripLength,
    val currency: String,
    val dietRate: Double,
    /** Pełne doby (liczba stawek). */
    val fullDays: Long,
    /** Ułamek stawki za niepełną dobę: 0, 1/3, 1/2 albo 1. */
    val partialFraction: Double,
    val partialLabel: String,
    val meals: List<Line>,
    val extras: List<Line>,
    /** Kilometrówka w PLN, osobno, bo przy delegacji zagranicznej waluta jest inna. */
    val mileage: Line?,
    val payoutPercent: Int = 100,
) {
    val dietFull: Double get() = fullDays * dietRate
    val dietPartial: Double get() = partialFraction * dietRate
    val diet: Double get() = dietFull + dietPartial
    val mealsDeduction: Double get() = meals.sumOf { it.amount }
    val dietAfterMeals: Double get() = max(0.0, diet - mealsDeduction)
    val dietPaid: Double get() = dietAfterMeals * payoutPercent / 100.0
    val total: Double get() = dietPaid + extras.sumOf { it.amount }
}

private fun fractionLabel(f: Double): String = when (f) {
    0.0 -> "brak"
    1.0 / 3.0 -> "1/3 stawki"
    0.5 -> "1/2 stawki"
    else -> "pełna stawka"
}

/**
 * Dieta krajowa (§ 7 rozporządzenia):
 * podróż do 1 doby: mniej niż 8 h brak, 8-12 h 50%, ponad 12 h 100%;
 * podróż ponad dobę: za każdą rozpoczętą dobę do 8 h 50%, ponad 8 h 100%.
 */
fun domesticPartialFraction(length: TripLength): Double {
    val rem = length.remainderMinutes
    return if (length.days == 0L) {
        when {
            rem < 8 * 60 -> 0.0
            rem <= 12 * 60 -> 0.5
            else -> 1.0
        }
    } else {
        when {
            rem == 0L -> 0.0
            rem <= 8 * 60 -> 0.5
            else -> 1.0
        }
    }
}

/**
 * Dieta zagraniczna (§ 13 ust. 3 rozporządzenia), za każdą rozpoczętą dobę:
 * do 8 h 1/3, ponad 8 do 12 h 1/2, ponad 12 h pełna dieta.
 */
fun foreignPartialFraction(length: TripLength): Double {
    val rem = length.remainderMinutes
    return when {
        rem == 0L -> 0.0
        rem <= 8 * 60 -> 1.0 / 3.0
        rem <= 12 * 60 -> 0.5
        else -> 1.0
    }
}

fun domestic(
    length: TripLength,
    meals: Meals = Meals(),
    nights: Int = 0,
    localTransport: Boolean = false,
    mileage: Mileage? = null,
    dietRate: Double = DOMESTIC_DIET,
): Result {
    val fraction = domesticPartialFraction(length)
    val mealLines = buildList {
        if (meals.breakfasts > 0) add(Line("Śniadanie × ${meals.breakfasts} (25%)", meals.breakfasts * dietRate * 0.25))
        if (meals.dinners > 0) add(Line("Obiad × ${meals.dinners} (50%)", meals.dinners * dietRate * 0.50))
        if (meals.suppers > 0) add(Line("Kolacja × ${meals.suppers} (25%)", meals.suppers * dietRate * 0.25))
    }
    val extras = buildList {
        if (nights > 0) add(Line("Ryczałt za nocleg × $nights (150% diety)", nights * dietRate * 1.5))
        if (localTransport) {
            add(Line("Komunikacja miejscowa × ${length.startedDays} (20% diety)", length.startedDays * dietRate * 0.2))
        }
        mileage?.let { add(Line("Kilometrówka: ${fmtKm(it.km)} km × ${fmt(it.vehicle.ratePerKm)} zł", it.amount)) }
    }
    return Result(
        length = length,
        currency = "PLN",
        dietRate = dietRate,
        fullDays = length.days,
        partialFraction = fraction,
        partialLabel = fractionLabel(fraction),
        meals = mealLines,
        extras = extras,
        mileage = null,
    )
}

fun foreign(
    length: TripLength,
    country: Country,
    meals: Meals = Meals(),
    nights: Int = 0,
    localTransport: Boolean = false,
    toAirport: Boolean = false,
    fromAirport: Boolean = false,
    mileage: Mileage? = null,
    payoutPercent: Int = 100,
): Result {
    val rate = country.diet.toDouble()
    val cur = country.currency
    val fraction = foreignPartialFraction(length)
    val mealLines = buildList {
        if (meals.breakfasts > 0) add(Line("Śniadanie × ${meals.breakfasts} (15%)", meals.breakfasts * rate * 0.15))
        if (meals.dinners > 0) add(Line("Obiad × ${meals.dinners} (30%)", meals.dinners * rate * 0.30))
        if (meals.suppers > 0) add(Line("Kolacja × ${meals.suppers} (30%)", meals.suppers * rate * 0.30))
    }
    val extras = buildList {
        if (nights > 0) {
            add(Line("Ryczałt za nocleg × $nights (25% limitu ${country.hotelLimit} $cur)", nights * country.hotelLimit * 0.25))
        }
        if (localTransport) {
            add(Line("Komunikacja miejscowa × ${length.startedDays} (10% diety)", length.startedDays * rate * 0.1))
        }
        if (toAirport) add(Line("Dojazd do dworca/lotniska (50% diety)", rate * 0.5))
        if (fromAirport) add(Line("Dojazd z dworca/lotniska (50% diety)", rate * 0.5))
    }
    return Result(
        length = length,
        currency = cur,
        dietRate = rate,
        fullDays = length.days,
        partialFraction = fraction,
        partialLabel = fractionLabel(fraction),
        meals = mealLines,
        extras = extras,
        mileage = mileage?.let { Line("Kilometrówka: ${fmtKm(it.km)} km × ${fmt(it.vehicle.ratePerKm)} zł", it.amount) },
        payoutPercent = payoutPercent,
    )
}

private val PL: Locale = Locale.forLanguageTag("pl-PL")

fun fmt(x: Double): String = String.format(PL, "%,.2f", x)

fun fmtKm(x: Double): String =
    if (x == Math.floor(x)) x.toLong().toString() else String.format(PL, "%.1f", x)
