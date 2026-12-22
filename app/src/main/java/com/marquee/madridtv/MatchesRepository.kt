package com.marquee.madridtv

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class MatchItem(
    val homeTeam: String,
    val awayTeam: String,
    val leagueArabic: String,
    val venue: String,
    val baghdadTime: String,
    val baghdadDate: String
)

data class WeatherInfo(
    val tempC: Int,
    val feelsLikeC: Int,
    val descriptionArabic: String
)

object MatchesRepository {

    private const val SPORTSDB_URL =
        "https://www.thesportsdb.com/api/v1/json/123/eventsnext.php?id=133738"
    private const val ESPN_URL =
        "https://site.api.espn.com/apis/site/v2/sports/soccer/esp.1/teams/86/schedule"
    private const val WEATHER_URL =
        "https://api.open-meteo.com/v1/forecast?latitude=33.3152&longitude=44.3661&current=temperature_2m,apparent_temperature,weather_code"

    fun fetchUpcomingMatches(): List<MatchItem> {
        val fromSportsDb = runCatching { fetchFromSportsDb() }.getOrNull()
        if (!fromSportsDb.isNullOrEmpty()) return fromSportsDb

        val fromEspn = runCatching { fetchFromEspn() }.getOrNull()
        if (!fromEspn.isNullOrEmpty()) return fromEspn

        throw IllegalStateException("No match data available")
    }

    private fun fetchFromSportsDb(): List<MatchItem> {
        val jsonText = httpGet(SPORTSDB_URL)
        val root = JSONObject(jsonText)
        val events = root.optJSONArray("events") ?: return emptyList()
        val list = mutableListOf<MatchItem>()

        for (i in 0 until minOf(events.length(), 5)) {
            val ev = events.getJSONObject(i)
            val home = ev.optString("strHomeTeam", "Real Madrid")
            val away = ev.optString("strAwayTeam", "")
            if (away.isBlank()) continue

            val league = translateLeague(ev.optString("strLeague", ""))
            val venue = ev.optString("strVenue", "").ifBlank {
                if (home.contains("Real Madrid", ignoreCase = true)) "سانتياغو برنابيو" else "خارج الديار"
            }

            val ts = ev.optString("strTimestamp", "")
            val dateEv = ev.optString("dateEvent", "")
            val timeEv = ev.optString("strTime", "")
            val (bTime, bDate) = formatToBaghdad(ts, dateEv, timeEv)

            list.add(
                MatchItem(
                    homeTeam = translateTeam(home),
                    awayTeam = translateTeam(away),
                    leagueArabic = league,
                    venue = venue,
                    baghdadTime = bTime,
                    baghdadDate = bDate
                )
            )
        }
        return list
    }

    private fun fetchFromEspn(): List<MatchItem> {
        val jsonText = httpGet(ESPN_URL)
        val root = JSONObject(jsonText)
        val events = root.optJSONArray("events") ?: return emptyList()
        val now = System.currentTimeMillis()
        val list = mutableListOf<MatchItem>()

        for (i in 0 until events.length()) {
            if (list.size >= 5) break
            val ev = events.getJSONObject(i)
            val dateStr = ev.optString("date", "")
            val millis = parseIsoUtc(dateStr) ?: continue
            if (millis < now - 3 * 3600_000L) continue

            val comp = ev.optJSONArray("competitions")?.optJSONObject(0)
            val competitors = comp?.optJSONArray("competitors")
            var home = "Real Madrid"
            var away = "Opponent"
            if (competitors != null && competitors.length() >= 2) {
                for (c in 0 until competitors.length()) {
                    val item = competitors.getJSONObject(c)
                    val teamName = item.optJSONObject("team")?.optString("displayName", "") ?: ""
                    if (item.optString("homeAway") == "home") home = teamName else away = teamName
                }
            }
            val venue = comp?.optJSONObject("venue")?.optString("fullName", "") ?: ""
            val (bTime, bDate) = formatMillisBaghdad(millis)

            list.add(
                MatchItem(
                    homeTeam = translateTeam(home),
                    awayTeam = translateTeam(away),
                    leagueArabic = "الدوري الإسباني",
                    venue = venue,
                    baghdadTime = bTime,
                    baghdadDate = bDate
                )
            )
        }
        return list
    }

    fun fetchBaghdadWeather(): WeatherInfo? {
        return runCatching {
            val jsonText = httpGet(WEATHER_URL)
            val current = JSONObject(jsonText).getJSONObject("current")
            val temp = Math.round(current.getDouble("temperature_2m")).toInt()
            val feels = Math.round(current.getDouble("apparent_temperature")).toInt()
            val code = current.optInt("weather_code", 0)
            WeatherInfo(temp, feels, weatherCodeToArabic(code))
        }.getOrNull()
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "MarqueeMadridTV/1.0")
        }
        return try {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            BufferedReader(InputStreamReader(stream)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun formatToBaghdad(ts: String, dateEv: String, timeEv: String): Pair<String, String> {
        val millis = parseIsoUtc(ts)
            ?: parseIsoUtc("${dateEv}T${timeEv.ifBlank { "19:00:00" }}")
        if (millis != null) {
            return formatMillisBaghdad(millis)
        }
        return Pair(timeEv.take(5).ifBlank { "--:--" }, dateEv)
    }

    private fun parseIsoUtc(raw: String): Long? {
        if (raw.isBlank()) return null
        val cleaned = raw.trim().removeSuffix("Z")
        val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm")
        for (p in patterns) {
            runCatching {
                val sdf = SimpleDateFormat(p, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                return sdf.parse(cleaned)?.time
            }
        }
        return null
    }

    private fun formatMillisBaghdad(millis: Long): Pair<String, String> {
        val baghdadTz = TimeZone.getTimeZone("Asia/Baghdad")
        val arLocale = Locale("ar", "IQ")
        val timeFmt = SimpleDateFormat("hh:mm a", arLocale).apply { timeZone = baghdadTz }
        val dateFmt = SimpleDateFormat("EEEE d MMM", arLocale).apply { timeZone = baghdadTz }
        val dateObj = Date(millis)
        return Pair(timeFmt.format(dateObj), dateFmt.format(dateObj))
    }

    private fun translateTeam(name: String): String {
        return when {
            name.contains("Real Madrid", true) -> "ريال مدريد"
            name.contains("Barcelona", true) -> "برشلونة"
            name.contains("Atletico", true) || name.contains("Atlético", true) -> "أتلتيكو مدريد"
            name.contains("Sevilla", true) -> "إشبيلية"
            name.contains("Valencia", true) -> "فالنسيا"
            name.contains("Villarreal", true) -> "فياريال"
            name.contains("Getafe", true) -> "خيتافي"
            name.contains("Betis", true) -> "ريال بيتيس"
            name.contains("Athletic", true) -> "أتلتيك بيلباو"
            name.contains("Sociedad", true) -> "ريال سوسيداد"
            name.contains("Girona", true) -> "جيرونا"
            name.contains("Osasuna", true) -> "أوساسونا"
            name.contains("Celta", true) -> "سيلتا فيغو"
            name.contains("Mallorca", true) -> "مايوركا"
            name.contains("Alaves", true) || name.contains("Alavés", true) -> "ألافيس"
            name.contains("Espanyol", true) -> "إسبانيول"
            name.contains("Rayo", true) -> "رايو فاييكانو"
            name.contains("Las Palmas", true) -> "لاس بالماس"
            name.contains("Leganes", true) || name.contains("Leganés", true) -> "ليغانيس"
            name.contains("Valladolid", true) -> "بلد الوليد"
            name.contains("Manchester City", true) -> "مانشستر سيتي"
            name.contains("Liverpool", true) -> "ليفربول"
            name.contains("Arsenal", true) -> "أرسنال"
            name.contains("Bayern", true) -> "بايرن ميونخ"
            name.contains("Paris", true) || name.contains("PSG", true) -> "باريس سان جيرمان"
            name.contains("Inter", true) -> "إنتر ميلان"
            name.contains("Milan", true) -> "ميلان"
            name.contains("Juventus", true) -> "يوفنتوس"
            name.contains("Dortmund", true) -> "بوروسيا دورتموند"
            else -> name
        }
    }

    private fun translateLeague(league: String): String {
        return when {
            league.contains("La Liga", true) -> "الدوري الإسباني"
            league.contains("Champions", true) -> "دوري أبطال أوروبا"
            league.contains("Copa del Rey", true) -> "كأس ملك إسبانيا"
            league.contains("Supercopa", true) -> "السوبر الإسباني"
            league.contains("Club World", true) -> "كأس العالم للأندية"
            league.contains("Friendly", true) -> "مباراة ودية"
            else -> league.ifBlank { "بطولة رسمية" }
        }
    }

    private fun weatherCodeToArabic(code: Int): String {
        return when (code) {
            0 -> "صافي"
            1, 2 -> "غائم جزئياً"
            3 -> "غائم"
            45, 48 -> "ضباب"
            51, 53, 55, 61, 63, 65, 80, 81, 82 -> "ممطر"
            95, 96, 99 -> "عاصفة رعدية"
            else -> "معتدل"
        }
    }
}
