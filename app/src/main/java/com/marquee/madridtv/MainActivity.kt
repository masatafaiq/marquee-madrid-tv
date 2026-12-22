package com.marquee.madridtv

import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

data class AppEntry(
    val label: String,
    val packageName: String,
    val icon: Drawable
)

class MainActivity : AppCompatActivity() {

    private lateinit var tvTime: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvTemp: TextView
    private lateinit var tvWeatherDesc: TextView
    private lateinit var tvRamStat: TextView
    private lateinit var tvRamDetail: TextView
    private lateinit var tvMatchesStatus: TextView
    private lateinit var tvSyncBadge: TextView
    private lateinit var matchesContainer: LinearLayout
    private lateinit var dockContainer: LinearLayout

    private val uiHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(2)
    private var allInstalledApps: List<AppEntry> = emptyList()

    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockAndStats()
            uiHandler.postDelayed(this, 15_000L)
        }
    }

    private val refreshRunnable = object : Runnable {
        override fun run() {
            loadOnlineData()
            uiHandler.postDelayed(this, 30 * 60_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvTime = findViewById(R.id.tvTime)
        tvDate = findViewById(R.id.tvDate)
        tvTemp = findViewById(R.id.tvTemp)
        tvWeatherDesc = findViewById(R.id.tvWeatherDesc)
        tvRamStat = findViewById(R.id.tvRamStat)
        tvRamDetail = findViewById(R.id.tvRamDetail)
        tvMatchesStatus = findViewById(R.id.tvMatchesStatus)
        tvSyncBadge = findViewById(R.id.tvSyncBadge)
        matchesContainer = findViewById(R.id.matchesContainer)
        dockContainer = findViewById(R.id.dockContainer)

        findViewById<ImageButton>(R.id.btnAllApps).setOnClickListener { showAllAppsDialog() }
        findViewById<ImageButton>(R.id.btnRefresh).setOnClickListener { loadOnlineData() }
        findViewById<ImageButton>(R.id.btnWifi).setOnClickListener {
            openSystemSettings(Settings.ACTION_WIFI_SETTINGS)
        }
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            openSystemSettings(Settings.ACTION_SETTINGS)
        }
        tvMatchesStatus.setOnClickListener { loadOnlineData() }

        loadInstalledApps()
        updateClockAndStats()
        loadOnlineData()
    }

    override fun onResume() {
        super.onResume()
        uiHandler.removeCallbacks(clockRunnable)
        uiHandler.post(clockRunnable)
        uiHandler.removeCallbacks(refreshRunnable)
        uiHandler.postDelayed(refreshRunnable, 30 * 60_000L)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(clockRunnable)
        uiHandler.removeCallbacks(refreshRunnable)
    }

    @Deprecated("Launcher should not exit on back press")
    override fun onBackPressed() {
        // Keep user on home screen
    }

    private fun updateClockAndStats() {
        val now = Date()
        val ar = Locale("ar", "IQ")
        tvTime.text = SimpleDateFormat("hh:mm", ar).format(now)
        tvDate.text = SimpleDateFormat("EEEE d MMMM", ar).format(now)

        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        if (mi.totalMem > 0) {
            val usedPct = (((mi.totalMem - mi.availMem) * 100.0) / mi.totalMem).toInt()
            val availGb = mi.availMem / (1024.0 * 1024.0 * 1024.0)
            tvRamStat.text = "RAM $usedPct%"
            tvRamDetail.text = String.format(Locale.US, "متاح %.1f GB", availGb)
        }
    }

    private fun loadOnlineData() {
        tvMatchesStatus.visibility = View.VISIBLE
        tvMatchesStatus.text = getString(R.string.loading_matches)
        matchesContainer.visibility = View.GONE
        tvSyncBadge.text = "جاري التحديث..."

        executor.execute {
            val weather = MatchesRepository.fetchBaghdadWeather()
            val matchesResult = runCatching { MatchesRepository.fetchUpcomingMatches() }

            uiHandler.post {
                if (weather != null) {
                    tvTemp.text = "${weather.tempC}°"
                    tvWeatherDesc.text = "${weather.descriptionArabic} • الإحساس ${weather.feelsLikeC}°"
                }

                matchesResult.onSuccess { matches ->
                    if (matches.isEmpty()) {
                        tvMatchesStatus.visibility = View.VISIBLE
                        tvMatchesStatus.text = getString(R.string.no_matches)
                        matchesContainer.visibility = View.GONE
                        tvSyncBadge.text = "توقيت بغداد"
                    } else {
                        renderMatches(matches)
                    }
                }.onFailure {
                    tvMatchesStatus.visibility = View.VISIBLE
                    tvMatchesStatus.text = getString(R.string.error_matches)
                    matchesContainer.visibility = View.GONE
                    tvSyncBadge.text = "غير متصل"
                }
            }
        }
    }

    private fun renderMatches(matches: List<MatchItem>) {
        matchesContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)

        for (match in matches.take(4)) {
            val row = inflater.inflate(R.layout.item_match, matchesContainer, false)
            row.findViewById<TextView>(R.id.tvMatchTime).text = match.baghdadTime
            row.findViewById<TextView>(R.id.tvMatchDate).text = match.baghdadDate
            row.findViewById<TextView>(R.id.tvMatchTeams).text = "${match.homeTeam}  VS  ${match.awayTeam}"
            row.findViewById<TextView>(R.id.tvMatchVenue).text = match.venue
            row.findViewById<TextView>(R.id.tvMatchLeague).text = match.leagueArabic
            row.setOnClickListener { loadOnlineData() }
            matchesContainer.addView(row)
        }

        tvMatchesStatus.visibility = View.GONE
        matchesContainer.visibility = View.VISIBLE
        tvSyncBadge.text = "توقيت بغداد • متصل"
    }

    private fun loadInstalledApps() {
        executor.execute {
            val pm = packageManager
            val seen = HashSet<String>()
            val apps = mutableListOf<AppEntry>()

            val queries = listOf(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            )

            for (intent in queries) {
                val resolved: List<ResolveInfo> = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                for (ri in resolved) {
                    val pkg = ri.activityInfo.packageName
                    if (pkg == packageName || !seen.add(pkg)) continue
                    val label = ri.loadLabel(pm).toString()
                    val icon = ri.loadIcon(pm)
                    apps.add(AppEntry(label, pkg, icon))
                }
            }

            val priority = listOf(
                "smarttube", "youtube", "prime", "amazon", "spotify",
                "netflix", "kodi", "vlc", "downloader", "secreto", "plex"
            )

            val sorted = apps.sortedWith(compareBy<AppEntry> { entry ->
                val idx = priority.indexOfFirst { p ->
                    entry.packageName.contains(p, true) || entry.label.contains(p, true)
                }
                if (idx == -1) 999 else idx
            }.thenBy { it.label.lowercase(Locale.US) })

            allInstalledApps = sorted

            uiHandler.post {
                renderDock(sorted.take(7))
            }
        }
    }

    private fun renderDock(dockApps: List<AppEntry>) {
        dockContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)

        for (app in dockApps) {
            val tile = inflater.inflate(R.layout.item_dock_app, dockContainer, false)
            tile.findViewById<ImageView>(R.id.ivAppIcon).setImageDrawable(app.icon)
            tile.findViewById<TextView>(R.id.tvAppName).text = app.label
            tile.setOnClickListener { launchApp(app.packageName) }
            dockContainer.addView(tile)
        }

        // Add "All Apps" tile at the end of dock
        val allTile = inflater.inflate(R.layout.item_dock_app, dockContainer, false)
        allTile.findViewById<ImageView>(R.id.ivAppIcon).setImageResource(R.drawable.ic_apps)
        allTile.findViewById<TextView>(R.id.tvAppName).text = getString(R.string.all_apps)
        allTile.setOnClickListener { showAllAppsDialog() }
        dockContainer.addView(allTile)

        dockContainer.getChildAt(0)?.requestFocus()
    }

    private fun launchApp(pkg: String) {
        val leanbackIntent = packageManager.getLeanbackLaunchIntentForPackage(pkg)
        val launchIntent = leanbackIntent ?: packageManager.getLaunchIntentForPackage(pkg)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)
        }
    }

    private fun showAllAppsDialog() {
        if (allInstalledApps.isEmpty()) return
        val names = allInstalledApps.map { it.label }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, names)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(getString(R.string.all_apps))
            .setAdapter(adapter) { _, which ->
                launchApp(allInstalledApps[which].packageName)
            }
            .show()
    }

    private fun openSystemSettings(action: String) {
        runCatching {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }
}
