package pl.drpatroleum.bieganie

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Biegi w pliku JSON w pamięci apki. Przy pierwszym uruchomieniu wczytuje historię z Excela (assets/historia.csv). */
class Store(private val ctx: Context) {
    private val file = File(ctx.filesDir, "biegi.json")

    fun load(): List<Run> {
        if (!file.exists()) {
            val seed = seed()
            save(seed)
            return seed
        }
        val arr = JSONArray(file.readText())
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Run(
                id = o.getLong("id"),
                year = o.getInt("year"),
                date = if (o.isNull("date")) null else o.getString("date"),
                seconds = o.getInt("seconds"),
                km = o.getDouble("km"),
                kcal = o.getInt("kcal"),
            )
        }
    }

    fun save(runs: List<Run>) {
        val arr = JSONArray()
        runs.forEach {
            arr.put(JSONObject().apply {
                put("id", it.id)
                put("year", it.year)
                put("date", it.date ?: JSONObject.NULL)
                put("seconds", it.seconds)
                put("km", it.km)
                put("kcal", it.kcal)
            })
        }
        // zapis przez plik tymczasowy, żeby przerwany zapis nie zepsuł danych
        val tmp = File(ctx.filesDir, "biegi.json.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) {
            file.writeText(arr.toString())
            tmp.delete()
        }
    }

    private fun seed(): List<Run> {
        var id = 0L
        return ctx.assets.open("historia.csv").bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line ->
                val p = line.split(';')
                Run(++id, p[0].toInt(), null, p[1].toInt(), p[2].toDouble(), p[3].toInt())
            }
    }
}
