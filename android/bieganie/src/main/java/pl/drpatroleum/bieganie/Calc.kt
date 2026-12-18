package pl.drpatroleum.bieganie

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Jeden bieg. Biegi z Excela nie mają daty, tylko rok. */
data class Run(
    val id: Long,
    val year: Int,
    val date: String?, // ISO yyyy-MM-dd albo null
    val seconds: Int,
    val km: Double,
    val kcal: Int,
)

data class Summary(val count: Int, val km: Double, val seconds: Long, val kcal: Long)

/** Czyste obliczenia i formatowanie (testowane w CalcTest). */
object Calc {
    /** Tyle kcal przyjmujemy za 1 kg tkanki tłuszczowej, tak jak w Excelu. */
    const val KCAL_PER_KG = 7700.0

    private val PL: Locale = Locale.forLanguageTag("pl-PL")
    val DMY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    fun summary(runs: List<Run>) = Summary(
        count = runs.size,
        km = runs.sumOf { it.km },
        seconds = runs.sumOf { it.seconds.toLong() },
        kcal = runs.sumOf { it.kcal.toLong() },
    )

    /** Godziny, minuty, sekundy z pól formularza; puste pole to 0. Null, gdy coś się nie zgadza. */
    fun seconds(h: String, m: String, s: String): Int? {
        fun num(t: String) = if (t.isBlank()) 0 else t.trim().toIntOrNull()
        val hh = num(h) ?: return null
        val mm = num(m) ?: return null
        val ss = num(s) ?: return null
        if (hh < 0 || mm !in 0..59 || ss !in 0..59) return null
        val total = hh * 3600 + mm * 60 + ss
        return if (total > 0) total else null
    }

    /** „5,07” albo „5.07”. */
    fun parseKm(t: String): Double? = t.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 && it < 1000.0 }

    fun km(v: Double): String = String.format(PL, "%.2f", v)

    fun kg(kcal: Long): String = String.format(PL, "%.2f", kcal / KCAL_PER_KG)

    fun hms(sec: Long): String = String.format(PL, "%d:%02d:%02d", sec / 3600, sec % 3600 / 60, sec % 60)

    /** Tempo min:ss na kilometr. */
    fun pace(sec: Long, km: Double): String {
        if (km <= 0.0 || sec <= 0) return "–"
        val p = (sec / km).roundToInt()
        return String.format(PL, "%d:%02d /km", p / 60, p % 60)
    }

    fun date(iso: String?): String = iso?.let { LocalDate.parse(it).format(DMY) } ?: "bez daty"

    /** 1 bieg, 2 biegi, 5 biegów, 22 biegi, 112 biegów. */
    fun runs(n: Int): String {
        val word = when {
            n == 1 -> "bieg"
            n % 10 in 2..4 && n % 100 !in 12..14 -> "biegi"
            else -> "biegów"
        }
        return "$n $word"
    }

    /** Chronologicznie: najpierw biegi bez daty (w kolejności z Excela), potem według daty. */
    val chrono: Comparator<Run> = compareBy<Run>({ it.date ?: "" }, { it.id })

    fun csv(runs: List<Run>): String = buildString {
        append("rok;data;czas;km;kcal\n")
        runs.sortedWith(compareBy<Run> { it.year }.then(chrono)).forEach {
            append("${it.year};${it.date ?: ""};${hms(it.seconds.toLong())};${km(it.km)};${it.kcal}\n")
        }
    }
}
