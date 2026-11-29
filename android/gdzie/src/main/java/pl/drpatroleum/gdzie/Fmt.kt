package pl.drpatroleum.gdzie

import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Czyste funkcje formatujące i „tłumaczące” surowe dane na ludzki język (bez zależności od Androida). */
object Fmt {
    private val PL = Locale.forLanguageTag("pl-PL")

    /** Przybliżona wysokość geoidy nad elipsoidą w Polsce (ok. 28–38 m). Używana, gdy Android nie poda wysokości n.p.m. */
    const val GEOID_PL = 33.0

    fun dec(v: Double): String = String.format(Locale.ROOT, "%.6f", v)

    fun dms(v: Double, lat: Boolean): String {
        val hemi = if (lat) (if (v >= 0) "N" else "S") else (if (v >= 0) "E" else "W")
        val a = abs(v)
        var d = floor(a).toInt()
        val minutes = (a - d) * 60
        var m = floor(minutes).toInt()
        var s = ((minutes - m) * 60 * 10).roundToInt() / 10.0
        if (s >= 60.0) { s = 0.0; m++ }
        if (m >= 60) { m = 0; d++ }
        return String.format(Locale.ROOT, "%d°%02d′%04.1f″ %s", d, m, s, hemi)
    }

    fun num(v: Double, decimals: Int = 0): String = String.format(PL, "%.${decimals}f", v)

    /** 8 kierunków: skrót i słowo. */
    fun compass(deg: Double): Pair<String, String> {
        val i = (((deg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8
        return listOf(
            "N" to "północ", "NE" to "północny wschód", "E" to "wschód", "SE" to "południowy wschód",
            "S" to "południe", "SW" to "południowy zachód", "W" to "zachód", "NW" to "północny zachód",
        )[i]
    }

    fun distance(m: Double): String = when {
        m < 1000 -> "${(m / 10).roundToInt() * 10} m"
        m < 10_000 -> "${num(m / 1000, 1)} km"
        else -> "${(m / 1000).roundToInt()} km"
    }

    /** Odległość po kuli w metrach. */
    fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val h = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * r * asin(sqrt(h))
    }

    // ---------- sygnał ----------

    /** Siła sygnału LTE/5G (RSRP, dBm). */
    fun rsrp(dbm: Int): String = when {
        dbm >= -80 -> "bardzo mocny"
        dbm >= -90 -> "mocny"
        dbm >= -100 -> "średni"
        dbm >= -110 -> "słaby"
        else -> "bardzo słaby"
    }

    /** Jakość sygnału LTE/5G (RSRQ, dB). */
    fun rsrq(db: Int): String = when {
        db >= -10 -> "dobra"
        db >= -15 -> "średnia"
        db >= -20 -> "słaba"
        else -> "bardzo słaba"
    }

    /** Stosunek sygnału do zakłóceń (SINR/RSSNR, dB). */
    fun sinr(db: Int): String = when {
        db >= 20 -> "czysto, bez zakłóceń"
        db >= 13 -> "mało zakłóceń"
        db >= 0 -> "średnio zakłócony"
        else -> "mocno zakłócony"
    }

    /** Ogólna siła sygnału dla 2G/3G, Wi-Fi i Bluetooth (dBm). */
    fun rssi(dbm: Int): String = when {
        dbm >= -50 -> "bardzo mocny"
        dbm >= -60 -> "mocny"
        dbm >= -70 -> "dobry"
        dbm >= -80 -> "słaby"
        else -> "bardzo słaby"
    }

    /** Siła sygnału z satelity (C/N0, dB-Hz). */
    fun cn0(v: Float): String = when {
        v >= 40 -> "bardzo mocny"
        v >= 30 -> "mocny"
        v >= 20 -> "słaby"
        v > 0 -> "ledwo słychać"
        else -> "brak"
    }

    /** Ilość satelitów użytych do pozycji na ludzki język. */
    fun usedWords(used: Int): String = when {
        used == 0 -> "brak pozycji z satelitów"
        used < 4 -> "za mało, by policzyć pozycję"
        used < 8 -> "pozycja przeciętna"
        used < 15 -> "pozycja dobra"
        else -> "pozycja bardzo dobra"
    }

    /** Zgrubna odległość z siły sygnału Bluetooth (model ścieżki, mocno orientacyjnie). */
    fun btDistance(rssi: Int, txPowerAt1m: Int = -59): Double = 10.0.pow((txPowerAt1m - rssi) / 25.0)

    // ---------- satelity ----------

    // Stałe z android.location.GnssStatus (powielone, żeby dało się testować na JVM).
    const val GPS = 1
    const val SBAS = 2
    const val GLONASS = 3
    const val QZSS = 4
    const val BEIDOU = 5
    const val GALILEO = 6
    const val IRNSS = 7

    fun constellation(type: Int): String = when (type) {
        GPS -> "GPS (USA)"
        GALILEO -> "Galileo (UE)"
        GLONASS -> "GLONASS (Rosja)"
        BEIDOU -> "BeiDou (Chiny)"
        QZSS -> "QZSS (Japonia)"
        SBAS -> "SBAS (satelity korekcyjne)"
        IRNSS -> "NavIC (Indie)"
        else -> "inny system"
    }

    fun constellationShort(type: Int): String = when (type) {
        GPS -> "GPS"; GALILEO -> "Galileo"; GLONASS -> "GLONASS"; BEIDOU -> "BeiDou"
        QZSS -> "QZSS"; SBAS -> "SBAS"; IRNSS -> "NavIC"; else -> "?"
    }

    /** Kolejność wyświetlania systemów. */
    fun constellationOrder(type: Int): Int = listOf(GPS, GALILEO, GLONASS, BEIDOU, QZSS, SBAS, IRNSS).indexOf(type).let { if (it < 0) 99 else it }

    /** Nazwa częstotliwości nośnej satelity. */
    fun gnssBand(hz: Float?): String? {
        if (hz == null || hz <= 0f) return null
        val mhz = hz / 1e6
        fun near(f: Double) = abs(mhz - f) < 2.0
        return when {
            near(1575.42) -> "L1"
            near(1176.45) -> "L5"
            near(1207.14) -> "E5b"
            near(1561.098) -> "B1I"
            mhz in 1597.0..1607.0 -> "L1 (GLONASS)"
            mhz in 1240.0..1250.0 -> "L2 (GLONASS)"
            near(1227.60) -> "L2"
            near(1278.75) -> "E6"
            near(1268.52) -> "B3"
            else -> "${mhz.roundToInt()} MHz"
        }
    }

    /** Czy częstotliwość to druga, „dokładniejsza” (L5/E5). */
    fun isSecondFrequency(hz: Float?): Boolean {
        if (hz == null) return false
        val mhz = hz / 1e6
        return abs(mhz - 1176.45) < 2.0 || abs(mhz - 1207.14) < 2.0
    }

    // ---------- sieć komórkowa ----------

    fun operator(mcc: String?, mnc: String?): String? {
        if (mcc != "260" || mnc == null) return null
        return when (mnc.trimStart('0')) {
            "1" -> "Plus"
            "2" -> "T-Mobile"
            "3" -> "Orange"
            "6" -> "Play"
            "15", "16", "17" -> "Aero2 (Plus)"
            "34" -> "T-Mobile (NetWorkS!)"
            "35" -> "PKP PLK (kolejowa)"
            else -> null
        }
    }

    /** Pasmo LTE i częstotliwość pobierania (MHz) z numeru EARFCN, dla pasm używanych w Europie. */
    fun lteBand(earfcn: Int): Pair<String, Double>? {
        // pasmo, F_DL_low (MHz), N_offs, N_max
        val table = listOf(
            Triple(1, 2110.0, 0) to 599,
            Triple(3, 1805.0, 1200) to 1949,
            Triple(7, 2620.0, 2750) to 3449,
            Triple(8, 925.0, 3450) to 3799,
            Triple(20, 791.0, 6150) to 6449,
            Triple(28, 758.0, 9210) to 9659,
            Triple(32, 1452.0, 9920) to 10359,
            Triple(38, 2570.0, 37750) to 38249,
            Triple(40, 2300.0, 38650) to 39649,
        )
        for ((t, max) in table) {
            val (band, f0, off) = t
            if (earfcn in off..max) return "B$band" to (f0 + 0.1 * (earfcn - off))
        }
        return null
    }

    /** Częstotliwość 5G (MHz) z numeru NR-ARFCN. */
    fun nrFreq(arfcn: Int): Double? = when (arfcn) {
        in 0 until 600_000 -> 0.005 * arfcn
        in 600_000 until 2_016_667 -> 3000.0 + 0.015 * (arfcn - 600_000)
        in 2_016_667..3_279_165 -> 24_250.08 + 0.06 * (arfcn - 2_016_667)
        else -> null
    }

    /** Pasmo 5G (dla Polski) z częstotliwości. */
    fun nrBand(mhz: Double): String? = when {
        mhz in 3300.0..3800.0 -> "n78"
        mhz in 2110.0..2170.0 -> "n1"
        mhz in 1805.0..1880.0 -> "n3"
        mhz in 2620.0..2690.0 -> "n7"
        mhz in 2570.0..2620.0 -> "n38"
        mhz in 2300.0..2400.0 -> "n40"
        mhz in 925.0..960.0 -> "n8"
        mhz in 791.0..821.0 -> "n20"
        mhz in 758.0..803.0 -> "n28"
        mhz >= 24_250.0 -> "mmWave"
        else -> null
    }

    fun gsmBand(arfcn: Int): String? = when (arfcn) {
        in 0..124, in 975..1023 -> "900 MHz"
        in 512..885 -> "1800 MHz"
        else -> null
    }

    fun umtsBand(uarfcn: Int): String? = when (uarfcn) {
        in 10562..10838 -> "B1 · 2100 MHz"
        in 2937..3088 -> "B8 · 900 MHz"
        else -> null
    }

    /** Pasmo częstotliwości na słowa: niskie pasma idą daleko, wysokie są szybkie, ale krótkiego zasięgu. */
    fun bandHint(mhz: Double): String = when {
        mhz < 1000 -> "niskie pasmo: daleki zasięg, dobrze przechodzi przez ściany"
        mhz < 2700 -> "średnie pasmo: kompromis zasięgu i prędkości"
        mhz < 6000 -> "wysokie pasmo: szybkie, ale krótki zasięg"
        else -> "fale milimetrowe: bardzo szybkie, zasięg kilkuset metrów"
    }

    // ---------- Wi-Fi ----------

    fun wifiBand(freq: Int): String = when {
        freq < 3000 -> "2,4 GHz"
        freq < 5925 -> "5 GHz"
        else -> "6 GHz"
    }

    fun wifiChannel(freq: Int): Int? = when {
        freq == 2484 -> 14
        freq in 2412..2472 -> (freq - 2407) / 5
        freq in 5000..5900 -> (freq - 5000) / 5
        freq in 5925..7125 -> (freq - 5950) / 5
        else -> null
    }

    fun wifiSecurity(caps: String): String {
        val c = caps.uppercase(Locale.ROOT)
        return when {
            "SAE" in c && ("PSK" in c) -> "WPA2/WPA3"
            "SAE" in c -> "WPA3"
            "EAP" in c -> "firmowa (802.1X)"
            "RSN" in c || "WPA2" in c -> "WPA2"
            "WPA" in c -> "WPA (stare)"
            "WEP" in c -> "WEP (bardzo słabe)"
            "OWE" in c -> "otwarta, ale szyfrowana"
            else -> "otwarta, bez hasła"
        }
    }

    /** Adres MAC ustawiony „lokalnie” (losowy, np. hotspot w telefonie albo prywatny adres). */
    fun isRandomMac(mac: String): Boolean {
        val first = mac.split(":").firstOrNull()?.toIntOrNull(16) ?: return false
        return first and 0x02 != 0
    }

    // ---------- Bluetooth ----------

    /** Producent z identyfikatora firmy Bluetooth SIG (najczęstsze). */
    fun btCompany(id: Int): String? = when (id) {
        0x004C -> "Apple"
        0x0006 -> "Microsoft"
        0x0075 -> "Samsung"
        0x00E0 -> "Google"
        0x038F -> "Xiaomi"
        0x027D -> "Huawei"
        0x0157 -> "Huami (Amazfit)"
        0x0087 -> "Garmin"
        0x0059 -> "Nordic Semiconductor"
        0x000F -> "Broadcom"
        0x000D -> "Texas Instruments"
        0x02E5 -> "Espressif"
        0x0499 -> "Ruuvi"
        0x0171 -> "Amazon"
        0x012D -> "Sony"
        0x009E -> "Bose"
        0x0001 -> "Nokia"
        0x0002 -> "Intel"
        0x001D -> "Qualcomm"
        0x01DA -> "Logitech"
        0x0131 -> "Cypress"
        0x0057 -> "Harman"
        0x0078 -> "Nike"
        0x05A7 -> "Sonos"
        0x022B -> "Tesla"
        else -> null
    }
}
