package pl.drpatroleum.diety

import org.junit.Assert.assertEquals
import org.junit.Test

class CalcTest {

    private fun len(h: Int, m: Int = 0) = TripLength(h * 60L + m)
    private val de = COUNTRIES.first { it.name == "Niemcy" }

    // --- krajowe ---

    @Test fun domesticShortTrip() {
        assertEquals(0.0, domestic(len(7, 59)).diet, 0.001)
        assertEquals(22.5, domestic(len(8)).diet, 0.001)
        assertEquals(22.5, domestic(len(12)).diet, 0.001)
        assertEquals(45.0, domestic(len(12, 1)).diet, 0.001)
    }

    @Test fun domesticDayPlusMinutes() {
        // błąd z b130n: doba + kilka minut nie dawała połowy diety
        assertEquals(45.0, domestic(len(24)).diet, 0.001)
        assertEquals(67.5, domestic(len(24, 10)).diet, 0.001)
        assertEquals(67.5, domestic(len(32)).diet, 0.001)
        assertEquals(90.0, domestic(len(32, 1)).diet, 0.001)
    }

    @Test fun domesticMealsAndExtras() {
        val r = domestic(
            len(48, 30),
            meals = Meals(breakfasts = 2, dinners = 1, suppers = 1),
            nights = 2,
            localTransport = true,
            mileage = Mileage(100.0, Vehicle.CAR_BIG),
        )
        assertEquals(112.5, r.diet, 0.001)               // 2 × 45 + 22,50
        assertEquals(56.25, r.mealsDeduction, 0.001)     // 2×11,25 + 22,50 + 11,25
        assertEquals(56.25, r.dietAfterMeals, 0.001)
        // noclegi 2×67,50 + komunikacja 3×9 + 100 km × 1,15
        assertEquals(56.25 + 135.0 + 27.0 + 115.0, r.total, 0.001)
    }

    @Test fun mealsCannotMakeDietNegative() {
        assertEquals(0.0, domestic(len(10), meals = Meals(1, 1, 1)).dietAfterMeals, 0.001)
    }

    // --- zagraniczne ---

    @Test fun foreignPartialDays() {
        assertEquals(49.0 / 3, foreign(len(5), de).diet, 0.001)
        assertEquals(49.0 / 3, foreign(len(8), de).diet, 0.001)
        assertEquals(24.5, foreign(len(12), de).diet, 0.001)
        assertEquals(49.0, foreign(len(12, 1), de).diet, 0.001)
        assertEquals(49.0 + 49.0 / 3, foreign(len(24, 5), de).diet, 0.001)
    }

    @Test fun foreignExtrasAndMileageSeparate() {
        val r = foreign(
            len(48),
            de,
            meals = Meals(breakfasts = 2),
            nights = 2,
            localTransport = true,
            toAirport = true,
            fromAirport = true,
            mileage = Mileage(500.0, Vehicle.CAR_SMALL),
        )
        assertEquals(98.0, r.diet, 0.001)
        assertEquals(98.0 - 2 * 49 * 0.15, r.dietAfterMeals, 0.001)
        val extras = 2 * 170 * 0.25 + 2 * 49 * 0.1 + 49.0
        assertEquals(r.dietAfterMeals + extras, r.total, 0.001)
        assertEquals(445.0, r.mileage!!.amount, 0.001)
    }

    @Test fun payoutPercent() {
        assertEquals(49.0, foreign(len(24), de, payoutPercent = 50).let { it.dietPaid * 2 }, 0.001)
    }

    @Test fun ratesTableComplete() {
        assertEquals(116, COUNTRIES.size)
        assertEquals(COUNTRIES.size, COUNTRIES.map { it.name }.toSet().size)
    }

    @Test fun polishPlurals() {
        assertEquals("1 dzień, 2 godziny i 5 minut", TripLength(24 * 60L + 125).describe())
        assertEquals("0 dni, 12 godzin i 22 minuty", TripLength(12 * 60L + 22).describe())
    }
}
