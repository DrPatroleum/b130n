package pl.drpatroleum.gdzie

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun NetworkTab(live: Live) {
    var part by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("Sieć komórkowa", "Wi-Fi", "Bluetooth").forEachIndexed { i, t ->
                FilterChip(selected = part == i, onClick = { part = i }, label = { Text(t) })
            }
        }
        when (part) {
            0 -> CellPart(live)
            1 -> WifiPart(live)
            else -> BluetoothPart()
        }
    }
}

private fun registerSystemReceiver(ctx: Context, r: BroadcastReceiver, f: IntentFilter) {
    if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(r, f, Context.RECEIVER_EXPORTED)
    else ctx.registerReceiver(r, f)
}

// ======================= SIEĆ KOMÓRKOWA =======================

@Composable
private fun CellPart(live: Live) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("gdzie", Context.MODE_PRIVATE) }
    var cells by remember { mutableStateOf<List<Cell>?>(null) }
    var key by remember { mutableStateOf(prefs.getString("ocidKey", "") ?: "") }
    var keyDraft by remember { mutableStateOf(key) }
    var showKey by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    // wyniki wyszukiwania masztów, żeby nie pytać bazy co 3 sekundy o tę samą komórkę
    val found = remember { mutableStateMapOf<String, Result<Cells.Mast>>() }

    LaunchedEffect(Unit) {
        while (true) {
            cells = Cells.read(ctx)
            delay(3000)
        }
    }

    val list = cells
    val serving = list?.firstOrNull { it.registered }
    val others = list.orEmpty().filter { it !== serving }
    val servingKey = serving?.key

    LaunchedEffect(servingKey, key, retry) {
        val c = serving ?: return@LaunchedEffect
        if (found[c.key]?.isSuccess == true) return@LaunchedEffect
        found[c.key] = Cells.locateAuto(key, c)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!Perms.fine(ctx)) item { Note("Dane o stacjach bazowych Android udostępnia tylko z dokładną lokalizacją.") }
        when {
            list == null -> item { Note("Czytam dane z modemu…") }
            serving == null -> item {
                Warning("Telefon nie podaje teraz stacji, do której jest podpięty. Bywa tak bez karty SIM, w trybie samolotowym albo na niektórych telefonach z dwiema kartami.")
            }
            else -> item { ServingCard(serving) }
        }

        if (serving != null) item {
            Section("Gdzie jest maszt?") {
                val fix = live.fix
                val d = serving.distanceM
                if (d != null) InfoRow("Odległość", "ok. ${Fmt.distance(d.toDouble())}",
                    "Wyliczona z opóźnienia sygnału (Timing Advance), dokładność ok. ±80 m dla LTE i ±550 m dla 2G.")
                val result = found[serving.key]
                val m = result?.getOrNull()
                when {
                    result == null -> Note("Szukam masztu w bazie…")
                    m == null -> {
                        Text(result.exceptionOrNull()?.message ?: "Nie udało się znaleźć masztu.",
                            style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { found.remove(serving.key); retry++ }) { Text("Spróbuj ponownie") }
                    }
                    else -> {
                        if (fix != null) {
                            val dist = Fmt.haversine(fix.latitude, fix.longitude, m.lat, m.lon)
                            val bearing = android.location.Location("").apply { latitude = fix.latitude; longitude = fix.longitude }
                                .bearingTo(android.location.Location("").apply { latitude = m.lat; longitude = m.lon })
                            InfoRow("Według bazy", "${Fmt.distance(dist)} na ${Fmt.compass(bearing.toDouble()).second}")
                        }
                        OsmMap(
                            points = listOfNotNull(
                                fix?.let { MapPoint(it.latitude, it.longitude, "Tu jesteś") },
                                MapPoint(m.lat, m.lon, "Stacja ${serving.station ?: serving.cellId}", mast = true),
                            ),
                            frameKey = serving.key,
                            modifier = Modifier.fillMaxWidth().height(280.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { openInMaps(ctx, m.lat, m.lon, "Maszt") }) { Text("Otwórz w mapach") }
                        }
                        Note("Źródło: ${m.source}. Położenie jest szacowane z pomiarów telefonów, więc może odbiegać od prawdziwego masztu nawet o kilkaset metrów. Mapa sama się zmienia, gdy telefon przełączy się na inną stację.")
                    }
                }

                // zapasowe źródło: OpenCellID z własnym kluczem
                if (key.isBlank() && m == null && result != null) {
                    if (!showKey) TextButton(onClick = { showKey = true }) { Text("Szukaj też w OpenCellID") }
                    else {
                        Note("OpenCellID to druga, większa baza komórek. Załóż darmowe konto na opencellid.org, skopiuj klucz API (Access Token) i wklej go tutaj.")
                        OutlinedTextField(keyDraft, { keyDraft = it }, Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Klucz OpenCellID") })
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                key = keyDraft.trim()
                                prefs.edit().putString("ocidKey", key).apply()
                                found.keys.filter { found[it]?.isFailure == true }.forEach { found.remove(it) }
                            }, enabled = keyDraft.isNotBlank()) { Text("Zapisz") }
                            TextButton(onClick = {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://opencellid.org/register.php"))) }
                            }) { Text("Załóż konto") }
                        }
                    }
                }
                if (key.isNotBlank()) TextButton(onClick = {
                    key = ""; keyDraft = ""; prefs.edit().remove("ocidKey").apply()
                }) { Text("Usuń klucz OpenCellID") }
            }
        }

        if (others.isNotEmpty()) item {
            Section("Inne stacje, które słyszy telefon") {
                others.forEachIndexed { i, c ->
                    if (i > 0) HorizontalDivider()
                    Column(Modifier.padding(vertical = 4.dp)) {
                        val title = listOfNotNull(c.tech, c.operatorName, c.band).joinToString(" · ")
                        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        val sig = c.dbm?.let { "$it dBm, ${if (c.radio == "LTE" || c.radio == "NR") Fmt.rsrp(it) else Fmt.rssi(it)}" } ?: "siła nieznana"
                        val id = c.pci?.let { " · PCI $it" } ?: ""
                        val station = c.station?.let { " · stacja $it" } ?: ""
                        Note("$sig$id$station")
                    }
                }
                Note("To komórki sąsiednie. Telefon mierzy je cały czas, żeby wiedzieć, gdzie się przełączyć, gdy sygnał obecnej osłabnie. Często znany jest tylko ich PCI.")
            }
        }

        item {
            Section("Jak to czytać") {
                Note("Maszt (stacja bazowa) ma zwykle 3 anteny skierowane w różne strony, czyli sektory. Telefon zawsze jest podpięty do jednej z nich.")
                Note("Siła sygnału w LTE i 5G (RSRP): powyżej −80 dBm bardzo mocny, −90 mocny, −100 średni, −110 słaby, niżej bardzo słaby.")
                Note("5G w Polsce działa głównie jako NSA: telefon trzyma się LTE, a 5G jest dokładane do transferu. Android często pokazuje wtedy tylko stację LTE.")
            }
        }
    }
}

@Composable
private fun ServingCard(c: Cell) {
    Section("Twoja stacja") {
        Text(listOfNotNull(c.operatorName, c.tech).joinToString(" · "),
            style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        val lteLike = c.radio == "LTE" || c.radio == "NR"
        c.dbm?.let { InfoRow("Siła sygnału", "$it dBm · ${if (lteLike) Fmt.rsrp(it) else Fmt.rssi(it)}") }
        c.rsrq?.let { InfoRow("Jakość sygnału", "$it dB · ${Fmt.rsrq(it)}", "czy sygnał jest czysty, czy „zaszumiony” przez innych użytkowników") }
        c.sinr?.let { InfoRow("Zakłócenia", "$it dB · ${Fmt.sinr(it)}", "stosunek sygnału do szumu (SINR): im więcej, tym szybszy internet") }
        val freq = c.freqMhz
        if (c.band != null || freq != null) InfoRow(
            "Pasmo",
            listOfNotNull(c.band, freq?.let { "${it.roundToInt()} MHz" }).joinToString(" · "),
            freq?.let { Fmt.bandHint(it) },
        )
        if (c.station != null) InfoRow(
            if (c.radio == "UMTS") "Kontroler (RNC)" else "Numer stacji",
            "${c.station}" + (c.sector?.let { ", antena (sektor) $it" } ?: ""),
            if (c.radio == "LTE") "numer eNB: identyfikuje maszt, a sektor to antena skierowana w Twoją stronę" else null,
        )
        c.cellId?.let { InfoRow("Numer komórki", "$it", if (c.radio == "NR") "NCI, pełny identyfikator komórki 5G" else "pełny identyfikator (CI)") }
        c.area?.let { InfoRow(if (c.radio == "LTE" || c.radio == "NR") "Obszar (TAC)" else "Obszar (LAC)", "$it", "grupa masztów; telefon zgłasza się sieci przy zmianie obszaru") }
        c.pci?.let { InfoRow(when (c.radio) { "UMTS" -> "Kod (PSC)"; "GSM" -> "Kod (BSIC)"; else -> "PCI" }, "$it", "krótki kod anteny, powtarza się co kilka kilometrów") }
        if (c.mcc != null && c.mnc != null) InfoRow("Kod sieci", "${c.mcc}-${c.mnc}", "kraj (260 = Polska) i operator")
    }
}

// ======================= WI-FI =======================

private data class WifiNet(val ssid: String, val bssid: String, val level: Int, val freq: Int, val security: String)

@SuppressLint("MissingPermission")
@Composable
private fun WifiPart(live: Live) {
    val ctx = LocalContext.current
    val wm = remember { ctx.applicationContext.getSystemService(WifiManager::class.java) }
    val needed = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.NEARBY_WIFI_DEVICES)
        }.toTypedArray()
    }
    var granted by remember { mutableStateOf(needed.all { Perms.granted(ctx, it) }) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = needed.all { p -> Perms.granted(ctx, p) }
        if (granted) live.restart()
    }
    var nets by remember { mutableStateOf<List<WifiNet>>(emptyList()) }
    var scanRefused by remember { mutableStateOf(false) }

    fun load() {
        nets = runCatching { wm?.scanResults.orEmpty() }.getOrDefault(emptyList()).map {
            @Suppress("DEPRECATION")
            val ssid = it.SSID?.removeSurrounding("\"")?.takeIf { s -> s.isNotBlank() } ?: "(ukryta sieć)"
            WifiNet(ssid, it.BSSID ?: "", it.level, it.frequency, Fmt.wifiSecurity(it.capabilities ?: ""))
        }.sortedByDescending { it.level }
    }

    fun scan() {
        @Suppress("DEPRECATION")
        val ok = runCatching { wm?.startScan() == true }.getOrDefault(false)
        scanRefused = !ok
        load()
    }

    if (granted) {
        DisposableEffect(Unit) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) = load()
            }
            registerSystemReceiver(ctx, r, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
            onDispose { runCatching { ctx.unregisterReceiver(r) } }
        }
        LaunchedEffect(Unit) {
            while (true) { scan(); delay(30_000) }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!granted) {
            item { Warning("Do skanowania sieci Wi-Fi Android wymaga zgody na lokalizację i urządzenia w pobliżu.", "Zezwól") { launcher.launch(needed) } }
            return@LazyColumn
        }
        if (!live.locationEnabled) item { Warning("Bez włączonej lokalizacji Android nie pokaże sieci Wi-Fi.", "Włącz lokalizację") { openLocationSettings(ctx) } }
        item {
            Section("W pobliżu") {
                val g24 = nets.count { it.freq < 3000 }
                val g5 = nets.count { it.freq in 3000 until 5925 }
                val g6 = nets.count { it.freq >= 5925 }
                Text("${nets.size} sieci", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Note("2,4 GHz: $g24 · 5 GHz: $g5" + if (g6 > 0) " · 6 GHz: $g6" else "")
                val busiest = nets.filter { it.freq < 3000 }.mapNotNull { Fmt.wifiChannel(it.freq) }.groupingBy { it }.eachCount().maxByOrNull { it.value }
                if (busiest != null && busiest.value > 1) Note("Najbardziej zatłoczony kanał 2,4 GHz: ${busiest.key} (${busiest.value} sieci).")
                if (wm?.isWifiEnabled == false) Note("Wi-Fi jest wyłączone. Lista może być pusta albo nieaktualna, chyba że w ustawieniach lokalizacji jest włączone skanowanie Wi-Fi.")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { scan() }) { Text("Skanuj ponownie") }
                }
                if (scanRefused) Note("Android ogranicza skanowanie do 4 razy na 2 minuty, więc lista odświeży się za chwilę.")
            }
        }
        items(nets, key = { it.bssid + it.freq }) { n ->
            Section(n.ssid) {
                InfoRow("Sygnał", "${n.level} dBm · ${Fmt.rssi(n.level)}")
                InfoRow("Pasmo", Fmt.wifiBand(n.freq) + (Fmt.wifiChannel(n.freq)?.let { ", kanał $it" } ?: ""))
                InfoRow("Zabezpieczenie", n.security)
                InfoRow("Adres (BSSID)", n.bssid + if (Fmt.isRandomMac(n.bssid)) " · losowy" else "",
                    if (Fmt.isRandomMac(n.bssid)) "losowy adres: zwykle hotspot z telefonu albo dodatkowa sieć routera" else null)
            }
        }
    }
}

// ======================= BLUETOOTH =======================

private data class BtDev(
    val address: String,
    val name: String?,
    val rssi: Int,
    val ble: Boolean,
    val company: String?,
    val kind: String?,
    val seen: Long,
)

@SuppressLint("MissingPermission")
@Composable
private fun BluetoothPart() {
    val ctx = LocalContext.current
    val adapter: BluetoothAdapter? = remember { ctx.getSystemService(BluetoothManager::class.java)?.adapter }
    val needed = remember {
        if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    var granted by remember { mutableStateOf(needed.all { Perms.granted(ctx, it) }) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = needed.all { p -> Perms.granted(ctx, p) }
    }
    var enabled by remember { mutableStateOf(runCatching { adapter?.isEnabled == true }.getOrDefault(false)) }
    val enableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        enabled = runCatching { adapter?.isEnabled == true }.getOrDefault(false)
    }
    val devices = remember { mutableStateMapOf<String, BtDev>() }

    fun put(d: BtDev) {
        val old = devices[d.address]
        devices[d.address] = d.copy(
            name = d.name ?: old?.name,
            company = d.company ?: old?.company,
            kind = d.kind ?: old?.kind,
            ble = d.ble && (old?.ble ?: true),
        )
    }

    fun safeName(dev: BluetoothDevice): String? = runCatching { dev.name }.getOrNull()?.takeIf { it.isNotBlank() }

    if (adapter != null && granted && enabled) {
        DisposableEffect(Unit) {
            val scanner = runCatching { adapter.bluetoothLeScanner }.getOrNull()
            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, r: ScanResult) {
                    val rec = r.scanRecord
                    val m = rec?.manufacturerSpecificData
                    val company = if (m != null && m.size() > 0) Fmt.btCompany(m.keyAt(0)) else null
                    put(BtDev(r.device.address, rec?.deviceName?.takeIf { it.isNotBlank() } ?: safeName(r.device),
                        r.rssi, true, company, null, SystemClock.elapsedRealtime()))
                }
            }
            runCatching {
                scanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
            }
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i.action != BluetoothDevice.ACTION_FOUND) return
                    @Suppress("DEPRECATION")
                    val dev: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33)
                        i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)) ?: return
                    val rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                    val name = i.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: safeName(dev)
                    val kind = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull()?.let { majorClass(it) }
                    put(BtDev(dev.address, name, if (rssi == Short.MIN_VALUE.toInt()) -100 else rssi, false, null, kind, SystemClock.elapsedRealtime()))
                }
            }
            registerSystemReceiver(ctx, r, IntentFilter(BluetoothDevice.ACTION_FOUND))
            onDispose {
                runCatching { scanner?.stopScan(cb) }
                runCatching { adapter.cancelDiscovery() }
                runCatching { ctx.unregisterReceiver(r) }
            }
        }
        LaunchedEffect(Unit) {
            var n = 0
            while (true) {
                if (n % 15 == 0) runCatching { if (!adapter.isDiscovering) adapter.startDiscovery() }
                val now = SystemClock.elapsedRealtime()
                devices.values.filter { now - it.seen > 60_000 }.forEach { devices.remove(it.address) }
                n++
                delay(2000)
            }
        }
    }

    val list = devices.values.sortedByDescending { it.rssi }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            adapter == null -> { item { Warning("Ten telefon nie ma Bluetootha.") }; return@LazyColumn }
            !granted -> { item { Warning("Do szukania urządzeń Bluetooth potrzebna jest zgoda na urządzenia w pobliżu.", "Zezwól") { launcher.launch(needed) } }; return@LazyColumn }
            !enabled -> { item { Warning("Bluetooth jest wyłączony.", "Włącz Bluetooth") {
                runCatching { enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            } }; return@LazyColumn }
        }
        item {
            Section("W pobliżu") {
                Text("${list.size} urządzeń", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Note("BLE: ${list.count { it.ble }} · klasyczne: ${list.count { !it.ble }}. Lista odświeża się na bieżąco, urządzenia niewidziane od minuty znikają.")
                Note("Telefony i słuchawki Apple oraz wiele opasek co kilkanaście minut zmieniają adres, więc jedno urządzenie może pojawić się kilka razy.")
            }
        }
        items(list, key = { it.address }) { d ->
            Section(d.name ?: "(bez nazwy)") {
                val dist = Fmt.btDistance(d.rssi)
                InfoRow("Sygnał", "${d.rssi} dBm · ${Fmt.rssi(d.rssi)}",
                    "odległość ok. ${if (dist < 10) Fmt.num(dist, 1) else dist.roundToInt().toString()} m (bardzo orientacyjnie)")
                val what = listOfNotNull(d.kind, d.company).joinToString(" · ")
                if (what.isNotEmpty()) InfoRow("Co to", what)
                InfoRow("Typ", if (d.ble) "Bluetooth Low Energy (BLE)" else "Bluetooth klasyczny")
                InfoRow("Adres", d.address)
            }
        }
        if (list.isEmpty()) item { Note("Szukam urządzeń…") }
    }
}

private fun majorClass(c: Int): String? = when (c) {
    BluetoothClass.Device.Major.PHONE -> "telefon"
    BluetoothClass.Device.Major.COMPUTER -> "komputer"
    BluetoothClass.Device.Major.AUDIO_VIDEO -> "słuchawki, głośnik albo audio w aucie"
    BluetoothClass.Device.Major.WEARABLE -> "urządzenie noszone"
    BluetoothClass.Device.Major.PERIPHERAL -> "mysz, klawiatura albo pad"
    BluetoothClass.Device.Major.IMAGING -> "drukarka albo aparat"
    BluetoothClass.Device.Major.HEALTH -> "urządzenie medyczne"
    BluetoothClass.Device.Major.TOY -> "zabawka"
    BluetoothClass.Device.Major.NETWORKING -> "sprzęt sieciowy"
    else -> null
}
