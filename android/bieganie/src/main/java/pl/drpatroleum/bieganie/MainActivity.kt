package pl.drpatroleum.bieganie

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = Store(applicationContext)
        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            val scheme = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
                Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) { App(store) }
            }
        }
    }
}

@Composable
private fun App(store: Store) {
    val ctx = LocalContext.current
    var runs by remember { mutableStateOf(store.load()) }
    fun update(new: List<Run>) {
        runs = new
        store.save(new)
    }

    val thisYear = LocalDate.now().year
    var year by rememberSaveable { mutableIntStateOf(thisYear) }
    val years = remember(runs, thisYear) { (runs.map { it.year } + thisYear).distinct().sorted() }
    val chrono = remember(runs, year) { runs.filter { it.year == year }.sortedWith(Calc.chrono) }
    val newestFirst = remember(chrono) { chrono.withIndex().reversed() }
    val sum = remember(chrono) { Calc.summary(chrono) }
    var editing by remember { mutableStateOf<Run?>(null) }

    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            YearBar(
                year = year,
                prev = years.lastOrNull { it < year },
                next = years.firstOrNull { it > year },
                onYear = { year = it },
                onExport = { share(ctx, Calc.csv(runs)) },
            )
        }
        item { SummaryCard(sum) }
        item {
            AddCard { r ->
                val id = (runs.maxOfOrNull { it.id } ?: 0L) + 1
                update(runs + r.copy(id = id))
                year = r.year
                Toast.makeText(ctx, "Dodano bieg: ${Calc.km(r.km)} km", Toast.LENGTH_SHORT).show()
            }
        }
        item {
            Text("Biegi w $year", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
        }
        if (chrono.isEmpty()) item {
            Text("Brak biegów w tym roku.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(newestFirst, key = { it.value.id }) { (i, r) ->
            RunRow(i + 1, r) { editing = r }
        }
    }

    editing?.let { r ->
        EditDialog(
            run = r,
            onDismiss = { editing = null },
            onSave = { n ->
                update(runs.map { if (it.id == n.id) n else it })
                year = n.year
                editing = null
            },
            onDelete = {
                update(runs.filter { it.id != r.id })
                editing = null
            },
        )
    }
}

@Composable
private fun YearBar(year: Int, prev: Int?, next: Int?, onYear: (Int) -> Unit, onExport: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { prev?.let(onYear) }, enabled = prev != null) { Text("‹", style = MaterialTheme.typography.headlineMedium) }
        Text("$year", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        TextButton(onClick = { next?.let(onYear) }, enabled = next != null) { Text("›", style = MaterialTheme.typography.headlineMedium) }
        Text("", Modifier.weight(1f))
        TextButton(onClick = onExport) { Text("Eksport CSV") }
    }
}

@Composable
private fun SummaryCard(s: Summary) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Big(Calc.km(s.km), "kilometry", Modifier.weight(1f))
                Big(Calc.hms(s.seconds), "czas", Modifier.weight(1f))
                Big(Calc.kg(s.kcal), "kilogramy", Modifier.weight(1f))
            }
            if (s.count > 0) {
                HorizontalDivider()
                Text(
                    "${Calc.runs(s.count)} · średnio ${Calc.km(s.km / s.count)} km · tempo ${Calc.pace(s.seconds, s.km)} · ${s.kcal} kcal",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Big(value: String, label: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Stan formularza biegu: osobne pola na datę, godziny, minuty, sekundy, km i kcal. */
private class RunForm(run: Run?, defaultDate: LocalDate?) {
    var date by mutableStateOf(run?.date?.let { LocalDate.parse(it) } ?: defaultDate)
    var h by mutableStateOf(run?.let { if (it.seconds >= 3600) (it.seconds / 3600).toString() else "" } ?: "")
    var m by mutableStateOf(run?.let { (it.seconds % 3600 / 60).toString() } ?: "")
    var s by mutableStateOf(run?.let { (it.seconds % 60).toString() } ?: "")
    var km by mutableStateOf(run?.let { Calc.km(it.km) } ?: "")
    var kcal by mutableStateOf(run?.kcal?.toString() ?: "")
    var error by mutableStateOf<String?>(null)

    fun build(id: Long, fallbackYear: Int): Run? {
        val sec = Calc.seconds(h, m, s)
        val k = Calc.parseKm(km)
        val c = kcal.trim().toIntOrNull()
        error = when {
            sec == null -> "Sprawdź czas: minuty i sekundy od 0 do 59."
            k == null -> "Wpisz dystans w km, np. 5,07."
            c == null || c < 0 -> "Wpisz kalorie aktywne z zegarka."
            else -> null
        }
        if (error != null) return null
        val d = date
        return Run(id, d?.year ?: fallbackYear, d?.toString(), sec!!, k!!, c!!)
    }
}

@Composable
private fun FormFields(f: RunForm) {
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { pickDate(ctx, f.date ?: LocalDate.now()) { f.date = it } },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Data: ${f.date?.format(Calc.DMY) ?: "bez daty"}") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("godz.", f.h, { f.h = digits(it, 2) }, KeyboardType.Number, Modifier.weight(1f))
            Field("min", f.m, { f.m = digits(it, 2) }, KeyboardType.Number, Modifier.weight(1f))
            Field("s", f.s, { f.s = digits(it, 2) }, KeyboardType.Number, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("km", f.km, { v -> f.km = v.filter { it.isDigit() || it == ',' || it == '.' }.take(6) },
                KeyboardType.Decimal, Modifier.weight(1f))
            Field("kcal z zegarka", f.kcal, { f.kcal = digits(it, 5) }, KeyboardType.Number, Modifier.weight(1f), ImeAction.Done)
        }
        val pace = Calc.seconds(f.h, f.m, f.s)?.let { sec -> Calc.parseKm(f.km)?.let { Calc.pace(sec.toLong(), it) } }
        if (pace != null) Text("Tempo: $pace", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        f.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun digits(v: String, max: Int) = v.filter { it.isDigit() }.take(max)

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType,
    modifier: Modifier,
    ime: ImeAction = ImeAction.Next,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = ime),
        modifier = modifier,
    )
}

@Composable
private fun AddCard(onAdd: (Run) -> Unit) {
    var formKey by remember { mutableIntStateOf(0) }
    val form = remember(formKey) { RunForm(null, LocalDate.now()) }
    val focus = LocalFocusManager.current
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Nowy bieg", style = MaterialTheme.typography.titleMedium)
            FormFields(form)
            Button(
                onClick = {
                    form.build(0, LocalDate.now().year)?.let {
                        focus.clearFocus()
                        onAdd(it)
                        formKey++
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Dodaj bieg") }
        }
    }
}

@Composable
private fun RunRow(n: Int, r: Run, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (r.date != null) Calc.date(r.date) else "Bieg nr $n",
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                )
                Text(
                    "${Calc.hms(r.seconds.toLong())} · ${Calc.pace(r.seconds.toLong(), r.km)} · ${r.kcal} kcal",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("${Calc.km(r.km)} km", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End)
        }
        HorizontalDivider()
    }
}

@Composable
private fun EditDialog(run: Run, onDismiss: () -> Unit, onSave: (Run) -> Unit, onDelete: () -> Unit) {
    val form = remember(run.id) { RunForm(run, null) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edytuj bieg") },
        text = { FormFields(form) },
        confirmButton = {
            TextButton(onClick = { form.build(run.id, run.year)?.let(onSave) }) { Text("Zapisz") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { if (confirmDelete) onDelete() else confirmDelete = true }) {
                    Text(if (confirmDelete) "Na pewno usunąć?" else "Usuń", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onDismiss) { Text("Anuluj") }
            }
        },
    )
}

private fun pickDate(ctx: Context, initial: LocalDate, onPick: (LocalDate) -> Unit) {
    DatePickerDialog(
        ctx,
        { _, y, m, d -> onPick(LocalDate.of(y, m + 1, d)) },
        initial.year, initial.monthValue - 1, initial.dayOfMonth,
    ).show()
}

private fun share(ctx: Context, csv: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Bieganie - eksport")
        putExtra(Intent.EXTRA_TEXT, csv)
    }
    ctx.startActivity(Intent.createChooser(send, "Eksport biegów"))
}
