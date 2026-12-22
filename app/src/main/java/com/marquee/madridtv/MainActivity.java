package com.marquee.madridtv;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static class AppEntry {
        final String label;
        final String packageName;
        final Drawable icon;

        AppEntry(String label, String packageName, Drawable icon) {
            this.label = label;
            this.packageName = packageName;
            this.icon = icon;
        }
    }

    private TextView tvTime;
    private TextView tvDate;
    private TextView tvTemp;
    private TextView tvWeatherDesc;
    private TextView tvRamStat;
    private TextView tvRamDetail;
    private TextView tvMatchesStatus;
    private TextView tvSyncBadge;
    private LinearLayout matchesContainer;
    private LinearLayout dockContainer;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private List<AppEntry> allInstalledApps = new ArrayList<>();

    private final Runnable clockRunnable = new Runnable() {
        @Override
        public void run() {
            updateClockAndStats();
            uiHandler.postDelayed(this, 15_000L);
        }
    };

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            loadOnlineData();
            uiHandler.postDelayed(this, 30 * 60_000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvTime = findViewById(R.id.tvTime);
        tvDate = findViewById(R.id.tvDate);
        tvTemp = findViewById(R.id.tvTemp);
        tvWeatherDesc = findViewById(R.id.tvWeatherDesc);
        tvRamStat = findViewById(R.id.tvRamStat);
        tvRamDetail = findViewById(R.id.tvRamDetail);
        tvMatchesStatus = findViewById(R.id.tvMatchesStatus);
        tvSyncBadge = findViewById(R.id.tvSyncBadge);
        matchesContainer = findViewById(R.id.matchesContainer);
        dockContainer = findViewById(R.id.dockContainer);

        ImageButton btnAllApps = findViewById(R.id.btnAllApps);
        ImageButton btnRefresh = findViewById(R.id.btnRefresh);
        ImageButton btnWifi = findViewById(R.id.btnWifi);
        ImageButton btnSettings = findViewById(R.id.btnSettings);

        btnAllApps.setOnClickListener(v -> showAllAppsDialog());
        btnRefresh.setOnClickListener(v -> loadOnlineData());
        btnWifi.setOnClickListener(v -> openSystemSettings(Settings.ACTION_WIFI_SETTINGS));
        btnSettings.setOnClickListener(v -> openSystemSettings(Settings.ACTION_SETTINGS));
        tvMatchesStatus.setOnClickListener(v -> loadOnlineData());

        loadInstalledApps();
        updateClockAndStats();
        loadOnlineData();
    }

    @Override
    protected void onResume() {
        super.onResume();
        uiHandler.removeCallbacks(clockRunnable);
        uiHandler.post(clockRunnable);
        uiHandler.removeCallbacks(refreshRunnable);
        uiHandler.postDelayed(refreshRunnable, 30 * 60_000L);
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(clockRunnable);
        uiHandler.removeCallbacks(refreshRunnable);
    }

    @Override
    public void onBackPressed() {
        // Keep user on home launcher
    }

    private void updateClockAndStats() {
        Date now = new Date();
        Locale ar = new Locale("ar", "IQ");
        tvTime.setText(new SimpleDateFormat("hh:mm", ar).format(now));
        tvDate.setText(new SimpleDateFormat("EEEE d MMMM", ar).format(now));

        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            if (mi.totalMem > 0) {
                int usedPct = (int) (((mi.totalMem - mi.availMem) * 100.0) / mi.totalMem);
                double availGb = mi.availMem / (1024.0 * 1024.0 * 1024.0);
                tvRamStat.setText("RAM " + usedPct + "%");
                tvRamDetail.setText(String.format(Locale.US, "متاح %.1f GB", availGb));
            }
        }
    }

    private void loadOnlineData() {
        tvMatchesStatus.setVisibility(View.VISIBLE);
        tvMatchesStatus.setText(getString(R.string.loading_matches));
        matchesContainer.setVisibility(View.GONE);
        tvSyncBadge.setText("جاري التحديث...");

        executor.execute(() -> {
            MatchesRepository.WeatherInfo weather = MatchesRepository.fetchBaghdadWeather();
            List<MatchesRepository.MatchItem> matches = null;
            boolean error = false;
            try {
                matches = MatchesRepository.fetchUpcomingMatches();
            } catch (Exception e) {
                error = true;
            }

            final MatchesRepository.WeatherInfo finalWeather = weather;
            final List<MatchesRepository.MatchItem> finalMatches = matches;
            final boolean finalError = error;

            uiHandler.post(() -> {
                if (finalWeather != null) {
                    tvTemp.setText(finalWeather.tempC + "°");
                    tvWeatherDesc.setText(finalWeather.descriptionArabic + " • الإحساس " + finalWeather.feelsLikeC + "°");
                }

                if (finalError || finalMatches == null) {
                    tvMatchesStatus.setVisibility(View.VISIBLE);
                    tvMatchesStatus.setText(getString(R.string.error_matches));
                    matchesContainer.setVisibility(View.GONE);
                    tvSyncBadge.setText("غير متصل");
                } else if (finalMatches.isEmpty()) {
                    tvMatchesStatus.setVisibility(View.VISIBLE);
                    tvMatchesStatus.setText(getString(R.string.no_matches));
                    matchesContainer.setVisibility(View.GONE);
                    tvSyncBadge.setText("توقيت بغداد");
                } else {
                    renderMatches(finalMatches);
                }
            });
        });
    }

    private void renderMatches(List<MatchesRepository.MatchItem> matches) {
        matchesContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);

        int count = Math.min(matches.size(), 4);
        for (int i = 0; i < count; i++) {
            MatchesRepository.MatchItem match = matches.get(i);
            View row = inflater.inflate(R.layout.item_match, matchesContainer, false);
            ((TextView) row.findViewById(R.id.tvMatchTime)).setText(match.baghdadTime);
            ((TextView) row.findViewById(R.id.tvMatchDate)).setText(match.baghdadDate);
            ((TextView) row.findViewById(R.id.tvMatchTeams)).setText(match.homeTeam + "  VS  " + match.awayTeam);
            ((TextView) row.findViewById(R.id.tvMatchVenue)).setText(match.venue);
            ((TextView) row.findViewById(R.id.tvMatchLeague)).setText(match.leagueArabic);
            row.setOnClickListener(v -> loadOnlineData());
            matchesContainer.addView(row);
        }

        tvMatchesStatus.setVisibility(View.GONE);
        matchesContainer.setVisibility(View.VISIBLE);
        tvSyncBadge.setText("توقيت بغداد • متصل");
    }

    private void loadInstalledApps() {
        executor.execute(() -> {
            PackageManager pm = getPackageManager();
            Set<String> seen = new HashSet<>();
            List<AppEntry> apps = new ArrayList<>();

            Intent[] queries = {
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            };

            for (Intent intent : queries) {
                List<ResolveInfo> resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL);
                for (ResolveInfo ri : resolved) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
                    String label = ri.loadLabel(pm).toString();
                    Drawable icon = ri.loadIcon(pm);
                    apps.add(new AppEntry(label, pkg, icon));
                }
            }

            final String[] priority = {
                    "smarttube", "youtube", "prime", "amazon", "spotify",
                    "netflix", "kodi", "vlc", "downloader", "secreto", "plex"
            };

            Collections.sort(apps, new Comparator<AppEntry>() {
                private int getPriorityIndex(AppEntry entry) {
                    String pkgLower = entry.packageName.toLowerCase(Locale.US);
                    String lblLower = entry.label.toLowerCase(Locale.US);
                    for (int i = 0; i < priority.length; i++) {
                        if (pkgLower.contains(priority[i]) || lblLower.contains(priority[i])) {
                            return i;
                        }
                    }
                    return 999;
                }

                @Override
                public int compare(AppEntry a, AppEntry b) {
                    int pa = getPriorityIndex(a);
                    int pb = getPriorityIndex(b);
                    if (pa != pb) return Integer.compare(pa, pb);
                    return a.label.toLowerCase(Locale.US).compareTo(b.label.toLowerCase(Locale.US));
                }
            });

            allInstalledApps = apps;
            List<AppEntry> dockApps = apps.subList(0, Math.min(apps.size(), 7));
            uiHandler.post(() -> renderDock(dockApps));
        });
    }

    private void renderDock(List<AppEntry> dockApps) {
        dockContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);

        for (AppEntry app : dockApps) {
            View tile = inflater.inflate(R.layout.item_dock_app, dockContainer, false);
            ((ImageView) tile.findViewById(R.id.ivAppIcon)).setImageDrawable(app.icon);
            ((TextView) tile.findViewById(R.id.tvAppName)).setText(app.label);
            tile.setOnClickListener(v -> launchApp(app.packageName));
            dockContainer.addView(tile);
        }

        View allTile = inflater.inflate(R.layout.item_dock_app, dockContainer, false);
        ((ImageView) allTile.findViewById(R.id.ivAppIcon)).setImageResource(R.drawable.ic_apps);
        ((TextView) allTile.findViewById(R.id.tvAppName)).setText(getString(R.string.all_apps));
        allTile.setOnClickListener(v -> showAllAppsDialog());
        dockContainer.addView(allTile);

        if (dockContainer.getChildCount() > 0) {
            dockContainer.getChildAt(0).requestFocus();
        }
    }

    private void launchApp(String pkg) {
        PackageManager pm = getPackageManager();
        Intent launchIntent = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (launchIntent == null) {
            launchIntent = pm.getLaunchIntentForPackage(pkg);
        }
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(launchIntent);
        }
    }

    private void showAllAppsDialog() {
        if (allInstalledApps.isEmpty()) return;
        List<String> names = new ArrayList<>();
        for (AppEntry app : allInstalledApps) {
            names.add(app.label);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, names);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(getString(R.string.all_apps))
                .setAdapter(adapter, (dialog, which) -> launchApp(allInstalledApps.get(which).packageName))
                .show();
    }

    private void openSystemSettings(String action) {
        try {
            startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
