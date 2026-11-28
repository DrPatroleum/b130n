@file:OptIn(ExperimentalMaterial3Api::class)

package pl.drpatroleum.diety

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { DietyTheme { App() } }
    }
}

@Composable
fun DietyTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun App() {
    var tab by rememberSaveable { mutableStateOf(0) }
    val holder = rememberSaveableStateHolder()
    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text("Diety") })
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Krajowe") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Zagraniczne") })
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) {
            holder.SaveableStateProvider(tab) {
                if (tab == 0) DomesticScreen() else ForeignScreen()
            }
        }
    }
}

// ---------- ekrany ----------

@Composable
fun DomesticScreen() {
    var start by rememberSaveable { mutableStateOf(toEpoch(defaultStart())) }
    var end by rememberSaveable { mutableStateOf(toEpoch(defaultStart().plusHours(10))) }
    var breakfasts by rememberSaveable { mutableStateOf("") }
    var dinners by rememberSaveable { mutableStateOf("") }
    var suppers by rememberSaveable { mutableStateOf("") }
    var nightsOn by rememberSaveable { mutableStateOf(false) }
    var nights by rememberSaveable { mutableStateOf("") }
    var transport by rememberSaveable { mutableStateOf(false) }
    var carOn by rememberSaveable { mutableStateOf(false) }
    var km by rememberSaveable { mutableStateOf("") }
    var vehicle by rememberSaveable { mutableStateOf(Vehicle.CAR_BIG.ordinal) }
    var rate by rememberSaveable { mutableStateOf("45") }

    val startDt = fromEpoch(start)
    val endDt = fromEpoch(end)
    val length = TripLength.between(startDt, endDt)

    ScreenColumn {
        SectionTitle("Czas delegacji")
        DateTimeField("Wyjazd", startDt) { start = toEpoch(it) }
        DateTimeField("Powrót", endDt) { end = toEpoch(it) }

        SectionTitle("Zapewnione posiłki (liczba)")
        MealsRow(breakfasts, { breakfasts = it }, dinners, { dinners = it }, suppers, { suppers = it })

        SectionTitle("Ryczałty")
        CheckRow("Nocleg bez rachunku", nightsOn) {
            nightsOn = it
            if (it && nights.isEmpty()) nights = length.days.coerceAtLeast(0).toString()
        }
        if (nightsOn) NumberField("Liczba noclegów", nights, { nights = it }, Modifier.fillMaxWidth())
        CheckRow("Komunikacja miejscowa", transport) { transport = it }
        MileageSection(carOn, { carOn = it }, km, { km = it }, vehicle, { vehicle = it })

        SectionTitle("Stawka")
        NumberField("Dieta za dobę (zł)", rate, { rate = it }, Modifier.fillMaxWidth(), decimal = true)

        Spacer(Modifier.height(8.dp))
        if (length.totalMinutes <= 0) {
            ErrorCard("Powrót musi być później niż wyjazd.")
        } else {
            val result = domestic(
                length = length,
                meals = Meals(breakfasts.toIntOrZero(), dinners.toIntOrZero(), suppers.toIntOrZero()),
                nights = if (nightsOn) nights.toIntOrZero() else 0,
                localTransport = transport,
                mileage = if (carOn) Mileage(km.toDoubleOrZero(), Vehicle.entries[vehicle]) else null,
                dietRate = rate.toDoubleOrZero().takeIf { it > 0 } ?: DOMESTIC_DIET,
            )
            ResultCard(result, header = "Delegacja krajowa")
        }
    }
}

@Composable
fun ForeignScreen() {
    var countryName by rememberSaveable { mutableStateOf("Niemcy") }
    var start by rememberSaveable { mutableStateOf(toEpoch(defaultStart())) }
    var end by rememberSaveable { mutableStateOf(toEpoch(defaultStart().plusDays(2))) }
    var breakfasts by rememberSaveable { mutableStateOf("") }
    var dinners by rememberSaveable { mutableStateOf("") }
    var suppers by rememberSaveable { mutableStateOf("") }
    var nightsOn by rememberSaveable { mutableStateOf(false) }
    var nights by rememberSaveable { mutableStateOf("") }
    var transport by rememberSaveable { mutableStateOf(false) }
    var toAirport by rememberSaveable { mutableStateOf(false) }
    var fromAirport by rememberSaveable { mutableStateOf(false) }
    var carOn by rememberSaveable { mutableStateOf(false) }
    var km by rememberSaveable { mutableStateOf("") }
    var vehicle by rememberSaveable { mutableStateOf(Vehicle.CAR_BIG.ordinal) }
    var payout by rememberSaveable { mutableStateOf(100) }

    val country = COUNTRIES.firstOrNull { it.name == countryName } ?: COUNTRIES.first()
    val startDt = fromEpoch(start)
    val endDt = fromEpoch(end)
    val length = TripLength.between(startDt, endDt)

    ScreenColumn {
        SectionTitle("Kraj")
        CountryField(country) { countryName = it.name }

        SectionTitle("Czas za granicą")
        DateTimeField("Wyjazd (przekroczenie granicy)", startDt) { start = toEpoch(it) }
        DateTimeField("Powrót (przekroczenie granicy)", endDt) { end = toEpoch(it) }

        SectionTitle("Zapewnione posiłki (liczba)")
        MealsRow(breakfasts, { breakfasts = it }, dinners, { dinners = it }, suppers, { suppers = it })

        SectionTitle("Ryczałty")
        CheckRow("Nocleg bez rachunku", nightsOn) {
            nightsOn = it
            if (it && nights.isEmpty()) nights = length.days.coerceAtLeast(0).toString()
        }
        if (nightsOn) NumberField("Liczba noclegów", nights, { nights = it }, Modifier.fillMaxWidth())
        CheckRow("Komunikacja miejscowa", transport) { transport = it }
        CheckRow("Dojazd do dworca / lotniska", toAirport) { toAirport = it }
        CheckRow("Dojazd z dworca / lotniska", fromAirport) { fromAirport = it }
        MileageSection(carOn, { carOn = it }, km, { km = it }, vehicle, { vehicle = it })

        SectionTitle("Należność (% diety)")
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(0, 25, 50, 75, 100).forEach { p ->
                FilterChip(selected = payout == p, onClick = { payout = p }, label = { Text("$p%") })
            }
        }

        Spacer(Modifier.height(8.dp))
        if (length.totalMinutes <= 0) {
            ErrorCard("Powrót musi być później niż wyjazd.")
        } else {
            val result = foreign(
                length = length,
                country = country,
                meals = Meals(breakfasts.toIntOrZero(), dinners.toIntOrZero(), suppers.toIntOrZero()),
                nights = if (nightsOn) nights.toIntOrZero() else 0,
                localTransport = transport,
                toAirport = toAirport,
                fromAirport = fromAirport,
                mileage = if (carOn) Mileage(km.toDoubleOrZero(), Vehicle.entries[vehicle]) else null,
                payoutPercent = payout,
            )
            ResultCard(result, header = "Delegacja ${country.locative}")
        }
    }
}

// ---------- komponenty ----------

@Composable
fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
fun DateTimeField(label: String, value: LocalDateTime, onChange: (LocalDateTime) -> Unit) {
    var showDate by remember { mutableStateOf(false) }
    var showTime by remember { mutableStateOf(false) }
    var pickedDate by remember { mutableStateOf(value.toLocalDate()) }

    OutlinedCard(onClick = { showDate = true }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(value.format(DATE_TIME), style = MaterialTheme.typography.titleMedium)
        }
    }

    if (showDate) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = value.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        pickedDate = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                    }
                    showDate = false
                    showTime = true
                }) { Text("Dalej") }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Anuluj") } },
        ) {
            DatePicker(state = state)
        }
    }

    if (showTime) {
        val state = rememberTimePickerState(initialHour = value.hour, initialMinute = value.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { showTime = false },
            title = { Text(label) },
            text = { TimePicker(state = state) },
            confirmButton = {
                TextButton(onClick = {
                    onChange(LocalDateTime.of(pickedDate, LocalTime.of(state.hour, state.minute)))
                    showTime = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("Anuluj") } },
        )
    }
}

@Composable
fun CountryField(selected: Country, onSelect: (Country) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedCard(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("Kraj docelowy", style = MaterialTheme.typography.labelMedium)
            Text(selected.name, style = MaterialTheme.typography.titleMedium)
            Text(
                "Dieta ${selected.diet} ${selected.currency}, limit noclegu ${selected.hotelLimit} ${selected.currency}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (open) {
        var query by remember { mutableStateOf("") }
        val list = remember(query) { COUNTRIES.filter { it.name.contains(query.trim(), ignoreCase = true) } }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Wybierz kraj") },
            text = {
                Column {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Szukaj") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.heightIn(max = 400.dp)) {
                        items(list, key = { it.name }) { c ->
                            ListItem(
                                headlineContent = { Text(c.name) },
                                supportingContent = {
                                    Text("${c.diet} ${c.currency}, nocleg ${c.hotelLimit} ${c.currency}")
                                },
                                modifier = Modifier.clickable {
                                    onSelect(c)
                                    open = false
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { open = false }) { Text("Anuluj") } },
        )
    }
}

@Composable
fun MealsRow(
    breakfasts: String, onBreakfasts: (String) -> Unit,
    dinners: String, onDinners: (String) -> Unit,
    suppers: String, onSuppers: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField("Śniadania", breakfasts, onBreakfasts, Modifier.weight(1f))
        NumberField("Obiady", dinners, onDinners, Modifier.weight(1f))
        NumberField("Kolacje", suppers, onSuppers, Modifier.weight(1f))
    }
}

@Composable
fun MileageSection(
    enabled: Boolean, onEnabled: (Boolean) -> Unit,
    km: String, onKm: (String) -> Unit,
    vehicle: Int, onVehicle: (Int) -> Unit,
) {
    CheckRow("Prywatny pojazd (kilometrówka)", enabled, onEnabled)
    if (enabled) {
        NumberField("Przejechane km", km, onKm, Modifier.fillMaxWidth(), decimal = true)
        Vehicle.entries.forEachIndexed { i, v ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = vehicle == i, onClick = { onVehicle(i) }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = vehicle == i, onClick = { onVehicle(i) })
                Text("${v.label} (${fmt(v.ratePerKm)} zł/km)")
            }
        }
    }
}

@Composable
fun NumberField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    decimal: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { s ->
            val ok = s.length <= 8 && s.all { it.isDigit() || (decimal && (it == ',' || it == '.')) }
            if (ok) onChange(s)
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(text)
    }
}

@Composable
fun ErrorCard(text: String) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Text(text, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
    }
}

@Composable
fun ResultCard(r: Result, header: String) {
    val c = r.currency
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(header, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Czas: ${r.length.describe()}", style = MaterialTheme.typography.bodyMedium)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            AmountRow("Pełne doby: ${r.fullDays} × ${fmt(r.dietRate)} $c", r.dietFull, c)
            AmountRow("Niepełna doba: ${r.partialLabel}", r.dietPartial, c)
            AmountRow("Dieta razem", r.diet, c, bold = true)

            if (r.meals.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                r.meals.forEach { AmountRow(it.label, -it.amount, c) }
                AmountRow("Dieta po odjęciu posiłków", r.dietAfterMeals, c, bold = true)
            }
            if (r.payoutPercent != 100) {
                AmountRow("Należność ${r.payoutPercent}%", r.dietPaid, c, bold = true)
            }
            if (r.extras.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                r.extras.forEach { AmountRow(it.label, it.amount, c) }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            AmountRow("Razem", r.total, c, bold = true, big = true)

            r.mileage?.let {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                AmountRow(it.label, it.amount, "PLN", bold = true)
                Text(
                    "Kilometrówka jest w złotych, osobno od kwoty w $c.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
fun AmountRow(label: String, amount: Double, currency: String, bold: Boolean = false, big: Boolean = false) {
    val style = if (big) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium
    val weight = if (bold) FontWeight.Bold else FontWeight.Normal
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = style, fontWeight = weight, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Text("${fmt(amount)} $currency", style = style, fontWeight = weight)
    }
}

// ---------- pomocnicze ----------

private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm")

private fun defaultStart(): LocalDateTime = LocalDate.now().atTime(8, 0)

private fun toEpoch(dt: LocalDateTime): Long = dt.toEpochSecond(ZoneOffset.UTC)

private fun fromEpoch(s: Long): LocalDateTime = LocalDateTime.ofEpochSecond(s, 0, ZoneOffset.UTC)

private fun String.toIntOrZero(): Int = toIntOrNull() ?: 0

private fun String.toDoubleOrZero(): Double = replace(',', '.').toDoubleOrNull() ?: 0.0
