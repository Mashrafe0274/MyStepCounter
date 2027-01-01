package com.mashrafe.stepcounter;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * Backup JSON + auto-backup writing, usable from UI and background receiver.
 *
 * <p>Integrity rules (group B audit):
 * <ul>
 *   <li>{@link #backupJson(Context)} returns {@code null} on failure — never
 *       {@code "{}"} — so an empty/invalid backup can never be reported as a
 *       successful save. Callers MUST null-check before writing/toasting.</li>
 *   <li>Settings are exported with an explicit type map
 *       ({@code settings_types}) next to the raw {@code settings} object.
 *       JSON numbers lose the Integer/Long/Float distinction (a small Long
 *       parses back as Integer and {@code getLong()} then throws
 *       ClassCastException), so restore must go through
 *       {@link #applySettings(Context, JSONObject)}, which coerces by the
 *       recorded type and falls back to a known-key type table for old
 *       (version &le; 2) backups that have no type map.</li>
 *   <li>Sensitive data: a MANUAL export ({@code backupJson(ctx)}) is a file
 *       the user explicitly creates, so it includes GPS session routes,
 *       session photo URIs and weather coordinates, and says so via
 *       {@code includes_gps_routes}/{@code includes_location}. AUTO backup
 *       ({@link #autoBackupJson(Context)}, used by
 *       {@link #writeAutoBackup(Context)}) writes unattended into a folder
 *       that may be cloud-synced, so it EXCLUDES routes, photo URIs and all
 *       coordinates (GPS distance totals are kept). Restoring an auto
 *       backup therefore never resurrects routes/coords; restoring a manual
 *       backup does — the restore UI should warn using those flags.</li>
 *   <li>Transient/device state is never exported and is refused on restore
 *       even if an old/tampered backup contains it: in-progress session keys
 *       ({@code run_*}/{@code walk_*}/{@code session_*} incl. the live GPS
 *       route), sensor baseline ({@code last_raw}, cadence), pending update/
 *       install state, weather cache, and device URIs
 *       ({@code auto_backup_folder}, {@code user_photo_uri} — the persistable
 *       permission does not travel with the file, and restoring a dead folder
 *       URI is exactly what caused the permission-loss retry loop).
 *       Backup timestamps are not restored either, so a restore cannot fake
 *       a recent backup. Notifications are not backed up (transient alerts).
 *   <li>Auto backup writes a temp document first, verifies it, and only then
 *       swaps it into place (old same-day file renamed aside, temp renamed
 *       to the final name, old deleted). A failure at any point leaves the
 *       previous good backup untouched.</li>
 *   <li>Auto-backup failure backs off exponentially (1h, 6h, 24h, 3d, then
 *       7d cap) instead of retrying every minute, and sets
 *       {@code auto_backup_needs_attention} for the UI to surface.</li>
 * </ul>
 */
public class BackupUtil {
    private static final Object AUTO_LOCK=new Object();
    public static final String APP_ID = "MyStepCounter";
    /** v3 adds settings_types, badges, includes_* flags, profile goal_set/
     *  height_unit. Older versions are still accepted on restore. */
    public static final int BACKUP_VERSION = 3;
    public static final int MIN_SUPPORTED_VERSION = 1;

    private static final String FILE_PREFIX = "my-step-counter-backup-";
    private static final int KEEP_AUTO_BACKUPS = 10;

    // ---- preference keys that must never leave / re-enter the device ----
    private static boolean isTransientKey(String k) {
        return k.startsWith("pending_") || k.startsWith("install_")
                || k.startsWith("run_") || k.startsWith("walk_")
                || k.startsWith("session_") || k.startsWith("update_")
                || k.equals("notified_version") || k.equals("last_raw")
                || k.equals("last_cadence") || k.equals("last_cadence_at")
                || k.equals("baseline_pending") || k.equals("gps_pending")
                || k.equals("sensor_name") || k.equals("sensor_hardware")
                || k.equals("has_barometer")
                // weather cache (stale on another device/day)
                || k.equals("wx_temp") || k.equals("wx_code") || k.equals("wx_rain")
                || k.equals("wx_time") || k.equals("wx_timezone")
                || k.equals("wx_utc_offset") || k.equals("weather_code")
                || k.equals("utc_offset_seconds")
                // backup bookkeeping: restoring must not fake recency/state
                || k.equals("last_backup_at") || k.equals("last_auto_backup_at")
                || k.equals("backup_reminded_at")
                || k.startsWith("auto_backup_fail") || k.startsWith("auto_backup_next")
                || k.startsWith("auto_backup_needs") || k.startsWith("auto_backup_last")
                || k.startsWith("auto_backup_")
                || k.startsWith("countdown_") || k.startsWith("goal_notif_pending")
                || k.startsWith("rem_fired_") || k.equals("wake_scheduled_for")
                || k.equals("perm_missing_seen") || k.equals("goal_done_date")
                || k.equals("badges_notified") || k.equals("badges_inapp")
                || k.equals("first_open_at") || k.equals("setup_done")
                || k.equals("activity_perm_asked") || k.equals("appicon");
    }
    /** Keys whose value is a location or a device-local URI. */
    private static boolean isSensitiveKey(String k) {
        return k.equals("wx_lat") || k.equals("wx_lon")
                || k.equals("wx_city") || k.equals("wx_place")
                || k.equals("wx_city_lat") || k.equals("wx_city_lon")
                || k.equals("auto_backup_folder") || k.equals("user_photo_uri");
    }
    /** Device-local URIs are excluded even from a manual export: the grant
     *  behind them does not transfer, so the value would only be a dead
     *  pointer (and a dead auto-backup folder causes retry loops). */
    private static boolean isDeviceUriKey(String k) {
        return k.equals("auto_backup_folder") || k.equals("auto_backup_folder_kind")
                || k.equals("user_photo_uri");
    }

    // Known preference types, for restoring pre-v3 backups whose raw JSON
    // numbers no longer say whether they were Integer, Long or Float.
    private static final Map<String, String> KNOWN_TYPES = new HashMap<>();
    static {
        for (String k : new String[]{"backup_reminded_at", "first_open_at",
                "last_auto_backup_at", "last_backup_at", "last_cadence_at",
                "last_raw", "rem_blocked_ts", "run_start_ts", "walk_start_ts",
                "update_last_check", "wx_time"})
            KNOWN_TYPES.put(k, "long");
        for (String k : new String[]{"height", "last_cadence", "monthly_km",
                "session_elev_gain", "session_gps_m", "shoe_km",
                "target_dist_km", "weekly_run_km", "weight", "wx_city_lat",
                "wx_city_lon", "wx_lat", "wx_lon", "wx_temp"})
            KNOWN_TYPES.put(k, "float");
        for (String k : new String[]{"age", "cal_target", "cooldown_min",
                "dist_alert_m", "goal", "hydration_min", "interval_rounds",
                "interval_run_min", "interval_walk_min", "metronome_bpm",
                "pace_target_sec", "rem_goal_h", "rem_goal_m", "rem_run_h", "water_goal_ml",
                "rem_run_m", "rem_walk_h", "rem_walk_m", "target_time_min",
                "utc_offset_seconds", "warmup_min", "weather_code", "wx_code",
                "wx_rain", "wx_utc_offset"})
            KNOWN_TYPES.put(k, "int");
        for (String k : new String[]{"activity_perm_asked","animation_on",
                "auto_backup_on","backup_reminder","counting_enabled",
                "dark","goal_set","gps_enabled","height_set","livenotif",
                "paused","rem_goal_on","rem_run_on","rem_walk_on",
                "setup_done","water_reminder_on","weather_on","weight_set"})
            KNOWN_TYPES.put(k, "boolean");
        for (String k : new String[]{"accent","appearance","appicon",
                "auto_backup_freq","bgdesign","distunit","font","height_unit",
                "lang","name","sex","textsize","wx_city","wx_place"})
            KNOWN_TYPES.put(k, "string");
    }

    // ============================ export ============================

    /** Full manual-export JSON (includes GPS routes/coords), or null. */
    public static String backupJson(Context ctx) {
        return backupJson(ctx, true);
    }

    /** Auto-backup JSON: no GPS routes, photo URIs or coordinates. */
    public static String autoBackupJson(Context ctx) {
        return backupJson(ctx, false);
    }

    /**
     * @param includeSensitive true only for a user-initiated manual export.
     * @return pretty JSON that passes {@link #validateBackup(JSONObject)},
     *         or {@code null} if generation/validation failed. Never "{}".
     */
    public static String backupJson(Context ctx, boolean includeSensitive) {
        try {
            SharedPreferences sp = Prefs.sp(ctx);
            JSONObject root = new JSONObject();
            root.put("app", APP_ID);
            root.put("version", BACKUP_VERSION);
            root.put("created_at", System.currentTimeMillis());
            root.put("includes_gps_routes", includeSensitive);
            root.put("includes_location", includeSensitive);

            JSONObject profile = new JSONObject();
            profile.put("name", Prefs.name(ctx));
            profile.put("height", Prefs.heightCm(ctx));
            profile.put("weight", Prefs.weightKg(ctx));
            profile.put("goal", Prefs.goal(ctx));
            profile.put("goal_set", Prefs.isGoalSet(ctx));
            profile.put("age", sp.getInt("age", 0));
            profile.put("sex", sp.getString("sex", ""));
            profile.put("height_set", sp.getBoolean("height_set", false));
            profile.put("height_unit", sp.getString("height_unit", "ft"));
            profile.put("weight_set", sp.getBoolean("weight_set", false));
            root.put("profile", profile);

            JSONObject settings = new JSONObject();
            JSONObject types = new JSONObject();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                String k = e.getKey();
                if (isTransientKey(k) || isDeviceUriKey(k)) continue;
                if (!includeSensitive && isSensitiveKey(k)) continue;
                Object v = e.getValue();
                if (v instanceof String) { settings.put(k, v); types.put(k, "string"); }
                else if (v instanceof Boolean) { settings.put(k, v); types.put(k, "boolean"); }
                else if (v instanceof Integer) { settings.put(k, v); types.put(k, "int"); }
                else if (v instanceof Long) { settings.put(k, v); types.put(k, "long"); }
                else if (v instanceof Float) { settings.put(k, ((Float) v).doubleValue()); types.put(k, "float"); }
                else if (v instanceof Set) {
                    JSONArray a = new JSONArray();
                    for (Object o : (Set<?>) v) if (o instanceof String) a.put(o);
                    settings.put(k, a); types.put(k, "stringset");
                }
                // Unknown value types are skipped rather than stringified.
            }
            root.put("settings", settings);
            root.put("settings_types", types);

            Db db = Db.get(ctx);
            JSONArray days = new JSONArray();
            for (Db.Day d : db.allDaysDesc()) {
                JSONObject o = new JSONObject();
                o.put("date", d.date); o.put("steps", d.steps);
                o.put("walk", d.walk); o.put("run", d.run);
                o.put("active", d.activeMin); o.put("active_sec", d.activeSec);
                // Per-day goal snapshot + latch: without these a restore
                // would judge old days by today's goal.
                o.put("goal", d.goal); o.put("goal_met", d.goalMet);
                JSONArray hours = new JSONArray();
                for (int h : db.hourly(d.date)) hours.put(h);
                o.put("hours", hours);
                days.put(o);
            }
            root.put("days", days);

            JSONArray sessions = new JSONArray();
            for (Db.Session ss : db.allSessions()) {
                JSONObject o = new JSONObject();
                o.put("kind", ss.kind == null ? "run" : ss.kind);
                o.put("ts", ss.ts);
                o.put("duration", ss.durationSec); o.put("steps", ss.steps);
                o.put("distance_m", ss.distanceM); o.put("gps_m", ss.gpsDistanceM);
                o.put("effort", ss.effort);
                if (ss.notes != null) o.put("notes", ss.notes);
                if (includeSensitive && ss.route != null && !ss.route.isEmpty())
                    o.put("route", ss.route);
                if (includeSensitive && ss.photoUri != null && !ss.photoUri.isEmpty())
                    o.put("photo_uri", ss.photoUri);
                sessions.put(o);
            }
            root.put("sessions", sessions);

            JSONArray weights = new JSONArray();
            for (Db.WeightEntry w : db.weightEntries()) {
                JSONObject o = new JSONObject();
                o.put("ts", w.ts); o.put("kg", w.kg);
                weights.put(o);
            }
            root.put("weights", weights);

            // Earned badges persist even if the goal is later raised; carry
            // them so a restore on a new phone keeps them too.
            JSONArray badges = new JSONArray();
            for (Map.Entry<String, Long> e : db.earnedBadgesWithDates().entrySet()) {
                JSONObject o = new JSONObject();
                o.put("id", e.getKey()); o.put("earned_at", e.getValue());
                badges.put(o);
            }
            root.put("badges", badges);

            // Health features (v1.6): water, sleep, food.
            JSONArray water = new JSONArray();
            for (Db.WaterEntry w : db.waterEntries()) {
                JSONObject o = new JSONObject();
                o.put("ts", w.ts); o.put("ml", w.ml);
                water.put(o);
            }
            root.put("water", water);
            JSONArray sleep = new JSONArray();
            for (Db.SleepEntry e : db.sleepEntries()) {
                JSONObject o = new JSONObject();
                o.put("date", e.date); o.put("bed_ts", e.bedTs); o.put("wake_ts", e.wakeTs);
                sleep.put(o);
            }
            root.put("sleep", sleep);
            JSONArray food = new JSONArray();
            for (Db.FoodEntry f : db.foodEntries()) {
                JSONObject o = new JSONObject();
                o.put("ts", f.ts); o.put("name_bn", f.nameBn); o.put("name_en", f.nameEn);
                o.put("serving", f.serving); o.put("qty", f.qty); o.put("kcal_per", f.kcalPer);
                food.put(o);
            }
            root.put("food", food);
            JSONArray customFoods = new JSONArray();
            for (Db.CustomFood cf : db.customFoods()) {
                JSONObject o = new JSONObject();
                o.put("name", cf.name); o.put("serving", cf.serving); o.put("kcal", cf.kcal);
                customFoods.put(o);
            }
            root.put("custom_foods", customFoods);

            String json = root.toString(2);
            // Honest result: only hand back JSON our own validator accepts.
            if (validateBackup(new JSONObject(json)) != null) return null;
            return json;
        } catch (Exception e) {
            return null;
        }
    }

    // ============================ validation ============================

    /** Counts for the restore-confirmation dialog; only well-formed
     *  entries are counted, so the dialog never promises more than the
     *  restore will actually apply. */
    public static class Summary {
        public int version, days, sessions, weights, badges;
        public int water, sleep, food;
        public long createdAt, totalSteps;
        public boolean hasSettings, hasProfile, includesGpsRoutes, includesLocation;
    }

    /**
     * @return null if {@code root} is a restorable My Step Counter backup,
     *         otherwise a short English reason (UI maps it to Bangla/English
     *         copy). Rejects null/empty objects, other apps' files, backups
     *         from a newer app version, and sections of the wrong type.
     */
    public static String validateBackup(JSONObject root) {
        if (root == null || root.length() == 0) return "empty backup";
        if (!APP_ID.equals(root.optString("app", "")))
            return "not a My Step Counter backup";
        if (!root.has("version") || !(root.opt("version") instanceof Number))
            return "missing backup version";
        int version = root.optInt("version", -1);
        if (version < MIN_SUPPORTED_VERSION) return "missing backup version";
        if (version > BACKUP_VERSION)
            return "backup was made by a newer app version";
        boolean anySection = false;
        for (String key : new String[]{"days", "sessions", "weights", "badges",
                "water", "sleep", "food", "custom_foods"}) {
            if (!root.has(key)) continue;
            if (!(root.opt(key) instanceof JSONArray))
                return "corrupt backup: " + key;
            anySection = true;
        }
        for (String key : new String[]{"settings", "profile"}) {
            if (!root.has(key)) continue;
            if (!(root.opt(key) instanceof JSONObject))
                return "corrupt backup: " + key;
            anySection = true;
        }
        if (!anySection) return "backup contains no data";
        return null;
    }

    /** Parse + validate raw file text. Returns null reason via
     *  {@link #validateBackup(JSONObject)} semantics; unparseable text is
     *  reported, never treated as an empty-but-valid backup. */
    public static String validateBackupJson(String text) {
        if (text == null || text.trim().isEmpty()) return "empty backup";
        try {
            return validateBackup(new JSONObject(text));
        } catch (Exception e) {
            return "not a valid backup file";
        }
    }

    public static boolean isValidBackup(JSONObject root) {
        return validateBackup(root) == null;
    }

    public static Summary summarize(JSONObject root) {
        Summary s = new Summary();
        if (root == null) return s;
        s.version = root.optInt("version", 0);
        s.createdAt = root.optLong("created_at", 0);
        s.hasSettings = root.optJSONObject("settings") != null;
        s.hasProfile = root.optJSONObject("profile") != null;
        s.includesGpsRoutes = root.optBoolean("includes_gps_routes", false);
        s.includesLocation = root.optBoolean("includes_location", false);
        JSONArray days = root.optJSONArray("days");
        if (days != null) for (int i = 0; i < days.length(); i++) {
            JSONObject o = days.optJSONObject(i);
            if (o == null || o.optString("date", "").isEmpty()) continue;
            s.days++;
            s.totalSteps += Math.max(0, o.optInt("steps", 0));
            if (o.has("route")) s.includesGpsRoutes = true;
        }
        JSONArray sessions = root.optJSONArray("sessions");
        if (sessions != null) for (int i = 0; i < sessions.length(); i++) {
            JSONObject o = sessions.optJSONObject(i);
            if (o == null || o.optLong("ts", 0) <= 0) continue;
            s.sessions++;
            if (!o.optString("route", "").isEmpty()) s.includesGpsRoutes = true;
        }
        JSONArray weights = root.optJSONArray("weights");
        if (weights != null) for (int i = 0; i < weights.length(); i++) {
            JSONObject o = weights.optJSONObject(i);
            if (o != null && o.optLong("ts", 0) > 0) s.weights++;
        }
        JSONArray badges = root.optJSONArray("badges");
        if (badges != null) s.badges = badges.length();
        JSONArray water = root.optJSONArray("water");
        if (water != null) s.water = water.length();
        JSONArray sleep = root.optJSONArray("sleep");
        if (sleep != null) s.sleep = sleep.length();
        JSONArray food = root.optJSONArray("food");
        if (food != null) s.food = food.length();
        return s;
    }

    // ============================ restore helpers ============================

    /**
     * Apply the {@code settings} section with correct Java types.
     * Uses {@code settings_types} when present, else the known-key table
     * (pre-v3 backups), else the JSON value's own type. Transient/sensitive
     * device keys are refused (see class doc). Values that cannot be coerced
     * to the declared type are skipped, never stored with a wrong type.
     * @return number of settings applied, or -1 if the backup is invalid.
     */
    public static int applySettings(Context ctx, JSONObject root) {
        if (validateBackup(root) != null) return -1;
        JSONObject settings = root.optJSONObject("settings");
        if (settings == null) return 0;
        JSONObject types = root.optJSONObject("settings_types");
        SharedPreferences.Editor ed = Prefs.sp(ctx).edit();
        int applied = 0;
        Iterator<String> keys = settings.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (isTransientKey(k) || isDeviceUriKey(k)) continue;
            Object v = settings.opt(k);
            if (v == null || v == JSONObject.NULL) continue;
            // Canonical type wins: a tampered backup must not store a
            // String where the app later reads getInt/getBoolean.
            String type = KNOWN_TYPES.get(k);
            if (type == null) type = types != null ? types.optString(k, "") : "";
            if (type == null) type = "";
            try {
                switch (type) {
                    case "long":
                        if (v instanceof Number) { ed.putLong(k, ((Number) v).longValue()); applied++; }
                        break;
                    case "int":
                        if (v instanceof Number) { ed.putInt(k, ((Number) v).intValue()); applied++; }
                        break;
                    case "float":
                        if (v instanceof Number) { ed.putFloat(k, ((Number) v).floatValue()); applied++; }
                        break;
                    case "boolean":
                        if (v instanceof Boolean) { ed.putBoolean(k, (Boolean) v); applied++; }
                        break;
                    case "string":
                        if (v instanceof String) { ed.putString(k, (String) v); applied++; }
                        break;
                    case "stringset":
                        if (v instanceof JSONArray) {
                            Set<String> set = new HashSet<>();
                            JSONArray a = (JSONArray) v;
                            for (int i = 0; i < a.length(); i++)
                                if (a.opt(i) instanceof String) set.add(a.optString(i));
                            ed.putStringSet(k, set); applied++;
                        }
                        break;
                    default:
                        // Unknown key, no declared type: keep the JSON type.
                        // Numbers that fit in int stay Integer, larger ones
                        // Long, decimals Float — matching how org.json
                        // parsed them, so no later getX() can ClassCast on
                        // a type this app itself wrote.
                        if (v instanceof Boolean) { ed.putBoolean(k, (Boolean) v); applied++; }
                        else if (v instanceof Integer) { ed.putInt(k, (Integer) v); applied++; }
                        else if (v instanceof Long) { ed.putLong(k, (Long) v); applied++; }
                        else if (v instanceof Number) { ed.putFloat(k, ((Number) v).floatValue()); applied++; }
                        else if (v instanceof String) { ed.putString(k, (String) v); applied++; }
                        break;
                }
            } catch (Exception ignored) {
                // One bad key must not abort the whole restore.
            }
        }
        ed.apply();
        return applied;
    }

    /** Restore persisted earned badges from the {@code badges} section.
     *  @return badges newly recorded, or -1 if the backup is invalid. */
    public static int applyBadges(Context ctx, JSONObject root) {
        if (validateBackup(root) != null) return -1;
        JSONArray badges = root.optJSONArray("badges");
        if (badges == null) return 0;
        Map<String, Long> map = new HashMap<>();
        for (int i = 0; i < badges.length(); i++) {
            JSONObject o = badges.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id", "");
            if (!id.isEmpty()) map.put(id, o.optLong("earned_at", 0));
        }
        return Db.get(ctx).restoreEarnedBadges(map);
    }

    // ============================ auto backup ============================

    // Failure/backoff state keys (excluded from backups themselves).
    private static final String K_FAIL_COUNT = "auto_backup_fail_count";
    private static final String K_NEXT_RETRY = "auto_backup_next_retry_at";
    private static final String K_ATTENTION = "auto_backup_needs_attention";
    private static final String K_LAST_ERROR = "auto_backup_last_error";
    private static final String K_LAST_FAILURE = "auto_backup_last_failure_at";

    public static boolean autoBackupNeedsAttention(Context ctx) {
        return Prefs.sp(ctx).getBoolean(K_ATTENTION, false);
    }
    public static int autoBackupFailCount(Context ctx) {
        return Prefs.sp(ctx).getInt(K_FAIL_COUNT, 0);
    }
    public static long autoBackupNextRetryAt(Context ctx) {
        return Prefs.sp(ctx).getLong(K_NEXT_RETRY, 0);
    }
    public static String autoBackupLastError(Context ctx) {
        String s = Prefs.sp(ctx).getString(K_LAST_ERROR, "");
        return s == null ? "" : s;
    }
    /** Call when the user re-picks the folder (or dismisses the notice):
     *  clears backoff so the next attempt is due immediately. */
    public static void clearAutoBackupFailure(Context ctx) {
        Prefs.sp(ctx).edit().remove(K_FAIL_COUNT).remove(K_NEXT_RETRY)
                .remove(K_ATTENTION).remove(K_LAST_ERROR)
                .remove(K_LAST_FAILURE).apply();
    }

    private static long backoffMs(int failCount) {
        // 1h, 6h, 24h, 3d, then capped at 7d. Never a 1-minute loop.
        switch (Math.min(failCount, 5)) {
            case 1: return 60L * 60 * 1000;
            case 2: return 6L * 60 * 60 * 1000;
            case 3: return 24L * 60 * 60 * 1000;
            case 4: return 3L * 24 * 60 * 60 * 1000;
            default: return 7L * 24 * 60 * 60 * 1000;
        }
    }

    private static void recordFailure(Context ctx, String error, boolean permissionLoss) {
        SharedPreferences sp = Prefs.sp(ctx);
        int count = sp.getInt(K_FAIL_COUNT, 0) + 1;
        long now = System.currentTimeMillis();
        sp.edit().putInt(K_FAIL_COUNT, count)
                .putLong(K_NEXT_RETRY, now + backoffMs(count))
                .putLong(K_LAST_FAILURE, now)
                .putString(K_LAST_ERROR, error == null ? "write failed" : error)
                // Folder-permission loss needs the user; other failures
                // only after repeated tries.
                .putBoolean(K_ATTENTION, permissionLoss || count >= 3)
                .apply();
    }

    private static boolean isPermissionError(Exception e) {
        return e instanceof SecurityException
                || (e.getMessage() != null
                    && e.getMessage().toLowerCase(Locale.US).contains("permission"));
    }

    /**
     * Write today's auto backup (no routes/coords) into the picked folder.
     * Temp-then-replace: the previous good backup is only removed after the
     * new file is fully written and verified, and pruning happens only
     * after a successful swap. On failure the backoff state is recorded
     * (see {@link #schedule(Context)}); the caller should still call
     * {@code schedule()} to arm the (backed-off) retry.
     * @return true only if a verified backup file is in place.
     */
    public static boolean writeAutoBackup(Context ctx) {
        synchronized (AUTO_LOCK) { return writeAutoBackupLocked(ctx); }
    }
    private static boolean writeAutoBackupLocked(Context ctx) {
        SharedPreferences sp = Prefs.sp(ctx);
        String folder = sp.getString("auto_backup_folder", "");
        if (folder == null || folder.isEmpty()) return false;
        String json = autoBackupJson(ctx);
        if (json == null) {
            recordFailure(ctx, "could not generate backup data", false);
            return false;
        }
        byte[] bytes;
        try { bytes = json.getBytes("UTF-8"); }
        catch (Exception e) { recordFailure(ctx, "encoding failed", false); return false; }

        Uri treeUri;
        String docId;
        try {
            treeUri = Uri.parse(folder);
            docId = DocumentsContract.getTreeDocumentId(treeUri);
        } catch (Exception e) {
            recordFailure(ctx, "backup folder is no longer valid", true);
            return false;
        }
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        String finalName = FILE_PREFIX + today + ".json";
        String tempName = FILE_PREFIX + today + ".tmp.json";
        String asideName = FILE_PREFIX + today + ".old.json";

        // List children first. If listing fails (permission lost) we must
        // not delete or create anything blindly.
        List<String[]> found = new ArrayList<>(); // [docId, displayName]
        try {
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
            try (Cursor cur = ctx.getContentResolver().query(children,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null)) {
                if (cur == null) throw new SecurityException("cannot list backup folder");
                while (cur.moveToNext()) {
                    String dn = cur.getString(1);
                    if (dn != null && dn.startsWith(FILE_PREFIX))
                        found.add(new String[]{cur.getString(0), dn});
                }
            }
        } catch (Exception e) {
            recordFailure(ctx, "cannot access backup folder", isPermissionError(e));
            return false;
        }

        Uri tempUri = null;
        try {
            // Clear stale temp files from an interrupted earlier run. A
            // stale ".old.json" is the previous good backup that was moved
            // aside before an interruption: if no final file exists it is
            // the ONLY copy, so restore it to the final name instead of
            // deleting it; only delete it when a final already exists.
            boolean finalExists = false;
            for (String[] f : found) if (f[1].equals(finalName)) finalExists = true;
            for (String[] f : found) {
                boolean staleTemp = f[1].endsWith(".tmp.json");
                boolean staleAside = f[1].endsWith(".old.json");
                if (!staleTemp && !staleAside) continue;
                Uri staleUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, f[0]);
                try {
                    if (staleAside && !finalExists
                            && f[1].equals(asideName)) {
                        if (DocumentsContract.renameDocument(
                                ctx.getContentResolver(), staleUri, finalName) != null) {
                            finalExists = true;
                            // Refresh the listing entry so the swap below
                            // treats it as today's existing final.
                            f[1] = finalName;
                            continue;
                        }
                    }
                    if (staleAside && !finalExists) continue; // keep only copy
                    DocumentsContract.deleteDocument(ctx.getContentResolver(), staleUri);
                } catch (Exception ignored) {}
            }
            tempUri = DocumentsContract.createDocument(
                    ctx.getContentResolver(), parent, "application/json", tempName);
            if (tempUri == null) throw new java.io.IOException("could not create backup file");
            try (OutputStream os = ctx.getContentResolver().openOutputStream(tempUri, "wt")) {
                if (os == null) throw new java.io.IOException("could not open backup file");
                os.write(bytes);
                os.flush();
            }
            // Verify the provider really stored the bytes before touching
            // the previous backup.
            long stored = documentSize(ctx, tempUri);
            if (stored >= 0 && stored != bytes.length)
                throw new java.io.IOException("backup file incomplete");
            // Corruption guard: read the temp file back and validate it
            // fully before the previous good backup is touched. A cloud
            // provider that silently truncated/corrupted the write fails
            // here and the old backup stays in place.
            try (InputStream is = ctx.getContentResolver().openInputStream(tempUri)) {
                if (is == null) throw new java.io.IOException("backup verify failed");
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                byte[] back = bos.toByteArray();
                if (back.length != bytes.length
                        || validateBackupJson(new String(back, "UTF-8")) != null)
                    throw new java.io.IOException("backup verify failed");
            }

            // Swap: move today's old final aside, move temp into place,
            // then delete the old one. Any failure before the temp lands
            // leaves a good backup under the final name (restored below).
            String[] oldFinal = null;
            for (String[] f : found) if (f[1].equals(finalName)) oldFinal = f;
            Uri asideUri = null;
            if (oldFinal != null) {
                asideUri = DocumentsContract.renameDocument(ctx.getContentResolver(),
                        DocumentsContract.buildDocumentUriUsingTree(treeUri, oldFinal[0]),
                        asideName);
                if (asideUri == null)
                    throw new java.io.IOException("could not replace previous backup");
            }
            Uri landed;
            try {
                landed = DocumentsContract.renameDocument(
                        ctx.getContentResolver(), tempUri, finalName);
            } catch (Exception e) {
                landed = null;
                if (asideUri != null) {
                    try {
                        DocumentsContract.renameDocument(ctx.getContentResolver(),
                                asideUri, finalName);
                    } catch (Exception ignored) {}
                }
                throw e;
            }
            if (landed == null) {
                if (asideUri != null) {
                    try {
                        DocumentsContract.renameDocument(ctx.getContentResolver(),
                                asideUri, finalName);
                    } catch (Exception ignored) {}
                }
                throw new java.io.IOException("could not finish backup file");
            }
            tempUri = null; // now the final file; never delete it below
            if (asideUri != null) {
                try {
                    DocumentsContract.deleteDocument(ctx.getContentResolver(), asideUri);
                } catch (Exception ignored) {}
            }
            pruneOldBackups(ctx, treeUri, found, finalName);

            long now = System.currentTimeMillis();
            sp.edit().putLong("last_backup_at", now)
                    .putLong("last_auto_backup_at", now).apply();
            clearAutoBackupFailure(ctx);
            return true;
        } catch (Exception e) {
            if (tempUri != null) {
                try {
                    DocumentsContract.deleteDocument(ctx.getContentResolver(), tempUri);
                } catch (Exception ignored) {}
            }
            recordFailure(ctx,
                    e.getMessage() == null ? "backup write failed" : e.getMessage(),
                    isPermissionError(e));
            return false;
        }
    }

    private static long documentSize(Context ctx, Uri uri) {
        try (Cursor cur = ctx.getContentResolver().query(uri,
                new String[]{DocumentsContract.Document.COLUMN_SIZE},
                null, null, null)) {
            if (cur != null && cur.moveToFirst() && !cur.isNull(0))
                return cur.getLong(0);
        } catch (Exception ignored) {}
        return -1; // provider does not report size; write-close is our check
    }

    /** Keep the newest {@link #KEEP_AUTO_BACKUPS} dated finals. Only called
     *  after a successful write, and never deletes the file just written. */
    private static void pruneOldBackups(Context ctx, Uri treeUri,
                                        List<String[]> found, String keepName) {
        List<String[]> finals = new ArrayList<>();
        for (String[] f : found) {
            String n = f[1];
            if (n.endsWith(".tmp.json") || n.endsWith(".old.json")) continue;
            if (!n.equals(keepName)) finals.add(f);
        }
        Collections.sort(finals, (a, b) -> b[1].compareTo(a[1]));
        // keepName occupies one of the KEEP slots.
        for (int i = KEEP_AUTO_BACKUPS - 1; i < finals.size(); i++) {
            try {
                DocumentsContract.deleteDocument(ctx.getContentResolver(),
                        DocumentsContract.buildDocumentUriUsingTree(
                                treeUri, finals.get(i)[0]));
            } catch (Exception ignored) {}
        }
    }

    // Fixed daily auto-backup time: 9:00 pm Asia/Dhaka, every day,
    // whether the app is open or closed (wakeup alarm + boot re-arm).
    public static final String BACKUP_ZONE = "Asia/Dhaka";
    public static final int BACKUP_HOUR = 21;

    /** Most recent 9:00 pm Asia/Dhaka boundary at or before now. */
    public static long lastDailyBoundary(long now) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone(BACKUP_ZONE));
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, BACKUP_HOUR);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() > now) c.add(Calendar.DAY_OF_YEAR, -1);
        return c.getTimeInMillis();
    }

    /** Next 9:00 pm Asia/Dhaka strictly after now. */
    public static long nextDailyBoundary(long now) {
        long last = lastDailyBoundary(now);
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone(BACKUP_ZONE));
        c.setTimeInMillis(last);
        c.add(Calendar.DAY_OF_YEAR, 1);
        return c.getTimeInMillis();
    }

    /** True if the chosen folder still holds a persisted write grant.
     *  False = permission lost (folder deleted / grant revoked): the UI
     *  must warn and ask the user to pick the folder again. */
    public static boolean hasFolderPermission(Context ctx) {
        String folder = Prefs.sp(ctx).getString("auto_backup_folder", "");
        if (folder == null || folder.isEmpty()) return false;
        try {
            Uri want = Uri.parse(folder);
            for (android.content.UriPermission perm
                    : ctx.getContentResolver().getPersistedUriPermissions()) {
                if (perm.isWritePermission() && want.equals(perm.getUri()))
                    return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** "drive" only if the folder really lives in Google Drive
     *  (exact provider authority), else "file". Never guessed from
     *  the folder name or from which button was tapped. */
    public static String folderKind(Context ctx) {
        String folder = Prefs.sp(ctx).getString("auto_backup_folder", "");
        try {
            String a = Uri.parse(folder).getAuthority();
            if ("com.google.android.apps.docs.storage".equals(a)
                    || "com.google.android.apps.docs.storage.legacy".equals(a))
                return "drive";
        } catch (Exception ignored) {}
        return "file";
    }

    /** URI of the newest finished auto-backup file in the folder, or
     *  null if none / folder unreachable. Used by Restore. */
    public static Uri latestAutoBackupUri(Context ctx) {
        String folder = Prefs.sp(ctx).getString("auto_backup_folder", "");
        if (folder == null || folder.isEmpty()) return null;
        try {
            Uri treeUri = Uri.parse(folder);
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
            String bestName = null, bestId = null;
            try (Cursor cur = ctx.getContentResolver().query(children,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null)) {
                if (cur == null) return null;
                while (cur.moveToNext()) {
                    String dn = cur.getString(1);
                    if (dn == null || !dn.startsWith(FILE_PREFIX)
                            || dn.endsWith(".tmp.json") || dn.endsWith(".old.json"))
                        continue;
                    if (bestName == null || dn.compareTo(bestName) > 0) {
                        bestName = dn; bestId = cur.getString(0);
                    }
                }
            }
            return bestId == null ? null
                    : DocumentsContract.buildDocumentUriUsingTree(treeUri, bestId);
        } catch (Exception e) { return null; }
    }

    /** Due when no backup has landed since the last 9:00 pm boundary
     *  (missed days catch up at once), and not in failure backoff.
     *  A manual Refresh earlier the same evening does not skip that
     *  night's 9:00 pm backup. */
    public static boolean isAutoBackupDue(Context ctx) {
        SharedPreferences sp = Prefs.sp(ctx);
        String folder = sp.getString("auto_backup_folder", "");
        if (folder == null || folder.isEmpty()) return false;
        long now = System.currentTimeMillis();
        if (now < sp.getLong(K_NEXT_RETRY, 0)) return false;
        long last = sp.getLong("last_auto_backup_at", 0);
        return last == 0 || last < lastDailyBoundary(now);
    }

    /**
     * Arm the daily 9:00 pm Asia/Dhaka wakeup alarm. After a failure
     * the exponential-backoff retry time wins (never a wakeup loop);
     * if a backup is already due (missed while off/closed) it fires
     * within a minute. Exact alarm is used only if the system already
     * allows it; otherwise the allow-while-idle alarm still wakes the
     * app with the app closed (force-stop / OEM kill can still delay).
     * No notification is ever posted for auto backup.
     */
    public static void schedule(Context ctx) {
        SharedPreferences sp = Prefs.sp(ctx);
        android.app.AlarmManager am = (android.app.AlarmManager)
                ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        android.content.Intent i = new android.content.Intent(ctx, AutoBackupReceiver.class);
        android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(ctx, 4711, i,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT
                        | android.app.PendingIntent.FLAG_IMMUTABLE);
        String folder = sp.getString("auto_backup_folder", "");
        if (folder == null || folder.isEmpty()) {
            am.cancel(pi);
            return;
        }
        long now = System.currentTimeMillis();
        long retryAt = sp.getLong(K_NEXT_RETRY, 0);
        long when;
        if (retryAt > now) when = retryAt;
        else if (isAutoBackupDue(ctx)) when = now + 60000L;
        else when = nextDailyBoundary(now);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms())
                am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, when, pi);
            else
                am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, when, pi);
        } catch (Exception e) {
            try { am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, when, pi); }
            catch (Exception ignored) {}
        }
    }

    /**
     * Re-arm the auto-backup alarm after reboot (alarms do not survive it).
     * HOOK NEEDED (outside this file): BootReceiver must call
     * {@code BackupUtil.rescheduleAfterBoot(c)} — or the manifest must give
     * AutoBackupReceiver a BOOT_COMPLETED intent-filter (it handles the
     * action). Until one of those lands, auto backup only resumes when the
     * app is next opened and something calls {@link #schedule(Context)}.
     */
    public static void rescheduleAfterBoot(Context ctx) {
        schedule(ctx);
    }
}
