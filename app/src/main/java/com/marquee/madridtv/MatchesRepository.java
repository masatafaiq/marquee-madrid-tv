package com.marquee.madridtv;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public class MatchesRepository {

    public static class MatchItem {
        public final String homeTeam;
        public final String awayTeam;
        public final String leagueArabic;
        public final String venue;
        public final String baghdadTime;
        public final String baghdadDate;

        public MatchItem(String homeTeam, String awayTeam, String leagueArabic,
                         String venue, String baghdadTime, String baghdadDate) {
            this.homeTeam = homeTeam;
            this.awayTeam = awayTeam;
            this.leagueArabic = leagueArabic;
            this.venue = venue;
            this.baghdadTime = baghdadTime;
            this.baghdadDate = baghdadDate;
        }
    }

    public static class WeatherInfo {
        public final int tempC;
        public final int feelsLikeC;
        public final String descriptionArabic;

        public WeatherInfo(int tempC, int feelsLikeC, String descriptionArabic) {
            this.tempC = tempC;
            this.feelsLikeC = feelsLikeC;
            this.descriptionArabic = descriptionArabic;
        }
    }

    private static final String SPORTSDB_URL =
            "https://www.thesportsdb.com/api/v1/json/123/eventsnext.php?id=133738";
    private static final String ESPN_URL =
            "https://site.api.espn.com/apis/site/v2/sports/soccer/esp.1/teams/86/schedule";
    private static final String WEATHER_URL =
            "https://api.open-meteo.com/v1/forecast?latitude=33.3152&longitude=44.3661&current=temperature_2m,apparent_temperature,weather_code";

    public static List<MatchItem> fetchUpcomingMatches() throws Exception {
        try {
            List<MatchItem> list = fetchFromSportsDb();
            if (!list.isEmpty()) return list;
        } catch (Exception ignored) {
        }

        List<MatchItem> espnList = fetchFromEspn();
        if (!espnList.isEmpty()) return espnList;

        throw new IllegalStateException("No match data available");
    }

    private static List<MatchItem> fetchFromSportsDb() throws Exception {
        String jsonText = httpGet(SPORTSDB_URL);
        JSONObject root = new JSONObject(jsonText);
        JSONArray events = root.optJSONArray("events");
        List<MatchItem> list = new ArrayList<>();
        if (events == null) return list;

        int count = Math.min(events.length(), 5);
        for (int i = 0; i < count; i++) {
            JSONObject ev = events.getJSONObject(i);
            String home = ev.optString("strHomeTeam", "Real Madrid");
            String away = ev.optString("strAwayTeam", "");
            if (away.trim().isEmpty()) continue;

            String league = translateLeague(ev.optString("strLeague", ""));
            String venue = ev.optString("strVenue", "").trim();
            if (venue.isEmpty()) {
                venue = home.toLowerCase(Locale.US).contains("real madrid")
                        ? "سانتياغو برنابيو" : "خارج الديار";
            }

            String ts = ev.optString("strTimestamp", "");
            String dateEv = ev.optString("dateEvent", "");
            String timeEv = ev.optString("strTime", "");
            String[] formatted = formatToBaghdad(ts, dateEv, timeEv);

            list.add(new MatchItem(
                    translateTeam(home),
                    translateTeam(away),
                    league,
                    venue,
                    formatted[0],
                    formatted[1]
            ));
        }
        return list;
    }

    private static List<MatchItem> fetchFromEspn() throws Exception {
        String jsonText = httpGet(ESPN_URL);
        JSONObject root = new JSONObject(jsonText);
        JSONArray events = root.optJSONArray("events");
        List<MatchItem> list = new ArrayList<>();
        if (events == null) return list;

        long now = System.currentTimeMillis();
        for (int i = 0; i < events.length() && list.size() < 5; i++) {
            JSONObject ev = events.getJSONObject(i);
            String dateStr = ev.optString("date", "");
            Long millis = parseIsoUtc(dateStr);
            if (millis == null || millis < now - 3 * 3600_000L) continue;

            JSONArray comps = ev.optJSONArray("competitions");
            JSONObject comp = (comps != null && comps.length() > 0) ? comps.optJSONObject(0) : null;
            JSONArray competitors = (comp != null) ? comp.optJSONArray("competitors") : null;

            String home = "Real Madrid";
            String away = "Opponent";
            if (competitors != null && competitors.length() >= 2) {
                for (int c = 0; c < competitors.length(); c++) {
                    JSONObject item = competitors.getJSONObject(c);
                    JSONObject teamObj = item.optJSONObject("team");
                    String teamName = (teamObj != null) ? teamObj.optString("displayName", "") : "";
                    if ("home".equals(item.optString("homeAway"))) {
                        home = teamName;
                    } else {
                        away = teamName;
                    }
                }
            }

            String venue = "";
            if (comp != null && comp.optJSONObject("venue") != null) {
                venue = comp.optJSONObject("venue").optString("fullName", "");
            }
            String[] formatted = formatMillisBaghdad(millis);

            list.add(new MatchItem(
                    translateTeam(home),
                    translateTeam(away),
                    "الدوري الإسباني",
                    venue,
                    formatted[0],
                    formatted[1]
            ));
        }
        return list;
    }

    public static WeatherInfo fetchBaghdadWeather() {
        try {
            String jsonText = httpGet(WEATHER_URL);
            JSONObject current = new JSONObject(jsonText).getJSONObject("current");
            int temp = (int) Math.round(current.getDouble("temperature_2m"));
            int feels = (int) Math.round(current.getDouble("apparent_temperature"));
            int code = current.optInt("weather_code", 0);
            return new WeatherInfo(temp, feels, weatherCodeToArabic(code));
        } catch (Exception e) {
            return null;
        }
    }

    private static String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setRequestProperty("User-Agent", "MarqueeMadridTV/1.0");
        try {
            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code <= 299) ? conn.getInputStream() : conn.getErrorStream();
            BufferedReader br = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            br.close();
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    private static String[] formatToBaghdad(String ts, String dateEv, String timeEv) {
        Long millis = parseIsoUtc(ts);
        if (millis == null && !dateEv.trim().isEmpty()) {
            String t = timeEv.trim().isEmpty() ? "19:00:00" : timeEv.trim();
            millis = parseIsoUtc(dateEv.trim() + "T" + t);
        }
        if (millis != null) {
            return formatMillisBaghdad(millis);
        }
        String shortTime = timeEv.length() >= 5 ? timeEv.substring(0, 5) : "--:--";
        return new String[]{shortTime, dateEv};
    }

    private static Long parseIsoUtc(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        String cleaned = raw.trim();
        if (cleaned.endsWith("Z")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        String[] patterns = {"yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm"};
        for (String p : patterns) {
            try {
                SimpleDateFormat sdf = new SimpleDateFormat(p, Locale.US);
                sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date d = sdf.parse(cleaned);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String[] formatMillisBaghdad(long millis) {
        TimeZone baghdadTz = TimeZone.getTimeZone("Asia/Baghdad");
        Locale arLocale = new Locale("ar", "IQ");
        SimpleDateFormat timeFmt = new SimpleDateFormat("hh:mm a", arLocale);
        timeFmt.setTimeZone(baghdadTz);
        SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE d MMM", arLocale);
        dateFmt.setTimeZone(baghdadTz);
        Date dateObj = new Date(millis);
        return new String[]{timeFmt.format(dateObj), dateFmt.format(dateObj)};
    }

    private static String translateTeam(String name) {
        String lower = name.toLowerCase(Locale.US);
        if (lower.contains("real madrid")) return "ريال مدريد";
        if (lower.contains("barcelona")) return "برشلونة";
        if (lower.contains("atletico") || lower.contains("atlético")) return "أتلتيكو مدريد";
        if (lower.contains("sevilla")) return "إشبيلية";
        if (lower.contains("valencia")) return "فالنسيا";
        if (lower.contains("villarreal")) return "فياريال";
        if (lower.contains("getafe")) return "خيتافي";
        if (lower.contains("betis")) return "ريال بيتيس";
        if (lower.contains("athletic")) return "أتلتيك بيلباو";
        if (lower.contains("sociedad")) return "ريال سوسيداد";
        if (lower.contains("girona")) return "جيرونا";
        if (lower.contains("osasuna")) return "أوساسونا";
        if (lower.contains("celta")) return "سيلتا فيغو";
        if (lower.contains("mallorca")) return "مايوركا";
        if (lower.contains("alaves") || lower.contains("alavés")) return "ألافيس";
        if (lower.contains("espanyol")) return "إسبانيول";
        if (lower.contains("rayo")) return "رايو فاييكانو";
        if (lower.contains("las palmas")) return "لاس بالماس";
        if (lower.contains("leganes") || lower.contains("leganés")) return "ليغانيس";
        if (lower.contains("valladolid")) return "بلد الوليد";
        if (lower.contains("manchester city")) return "مانشستر سيتي";
        if (lower.contains("liverpool")) return "ليفربول";
        if (lower.contains("arsenal")) return "أرسنال";
        if (lower.contains("bayern")) return "بايرن ميونخ";
        if (lower.contains("paris") || lower.contains("psg")) return "باريس سان جيرمان";
        if (lower.contains("inter")) return "إنتر ميلان";
        if (lower.contains("milan")) return "ميلان";
        if (lower.contains("juventus")) return "يوفنتوس";
        if (lower.contains("dortmund")) return "بوروسيا دورتموند";
        return name;
    }

    private static String translateLeague(String league) {
        String lower = league.toLowerCase(Locale.US);
        if (lower.contains("la liga")) return "الدوري الإسباني";
        if (lower.contains("champions")) return "دوري أبطال أوروبا";
        if (lower.contains("copa del rey")) return "كأس ملك إسبانيا";
        if (lower.contains("supercopa")) return "السوبر الإسباني";
        if (lower.contains("club world")) return "كأس العالم للأندية";
        if (lower.contains("friendly")) return "مباراة ودية";
        return league.trim().isEmpty() ? "بطولة رسمية" : league;
    }

    private static String weatherCodeToArabic(int code) {
        switch (code) {
            case 0: return "صافي";
            case 1:
            case 2: return "غائم جزئياً";
            case 3: return "غائم";
            case 45:
            case 48: return "ضباب";
            case 51: case 53: case 55:
            case 61: case 63: case 65:
            case 80: case 81: case 82: return "ممطر";
            case 95: case 96: case 99: return "عاصفة رعدية";
            default: return "معتدل";
        }
    }
}
