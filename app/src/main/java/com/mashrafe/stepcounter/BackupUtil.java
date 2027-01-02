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
import java.util.ArrayList;
import java.util.Collections;
import java.util.Calendar;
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
 *   <li>Auto backup keeps exactly ONE file in the folder
 *       ({@link #FIXED_NAME}) and overwrites that same document on every
 *       run — no new timestamp-named file is created, so Google Drive
 *       does not raise a fresh-upload notification each time. The file
 *       holds two independent slot lines (previous good backup first,
 *       new backup second), each with a SHA-256 checksum of its inner
 *       backup JSON: the new data is validated before anything is
 *       written, and if a write is torn or fails verification the
 *       previous slot line still parses and restores. Old
 *       timestamp-named backups are still readable for Restore and are
 *       removed only after a verified single-file write that already
 *       carries their newest valid data as its previous slot.</li>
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
    /** The one and only auto-backup file in the chosen folder. Every
     *  Refresh / daily 9:00 pm run overwrites this same document. */
    public static final String FIXED_NAME = "my-step-counter-backup.json";
    private static final String SLOT_MAGIC = "msc_slot";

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
        if (extractBestBackupJson(text) != null) return null;
        try {
            return validateBackup(new JSONObject(text));
        } catch (Exception e) {
            return "not a valid backup file";
        }
    }

    // ===================== single-file slot format =====================
    // The auto-backup file is one or two lines. Each line is a JSON
    // object {"msc_slot":1,"seq":N,"created_at":ms,"sha256":hex,
    // "data":"<inner backup JSON as a string>"}. Line 1 is the previous
    // good backup, line 2 the newest. Lines parse independently, so a
    // torn overwrite that cuts line 2 still leaves line 1 restorable,
    // and the checksum proves a line was not silently corrupted.
    // A plain (pre-slot) backup JSON — old timestamp files and manual
    // exports — is also accepted everywhere via extractBestBackupJson.

    static class Slot {
        long seq, createdAt;
        String data, line;
    }

    static String sha256Hex(String text) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    /** One slot line for {@code innerJson}, or null if it is not a
     *  valid backup (nothing invalid is ever written). */
    static String makeSlotLine(long seq, long createdAt, String innerJson) {
        if (innerJson == null || validateBackupJsonPlain(innerJson) != null)
            return null;
        try {
            JSONObject o = new JSONObject();
            o.put(SLOT_MAGIC, 1);
            o.put("seq", seq);
            o.put("created_at", createdAt);
            o.put("sha256", sha256Hex(innerJson));
            o.put("data", innerJson);
            return o.toString();
        } catch (Exception e) { return null; }
    }

    private static String validateBackupJsonPlain(String text) {
        if (text == null || text.trim().isEmpty()) return "empty backup";
        try {
            return validateBackup(new JSONObject(text));
        } catch (Exception e) {
            return "not a valid backup file";
        }
    }

    /** All checksum-valid, restorable slots in file text, oldest first.
     *  A plain backup file counts as one seq-0 slot. */
    static List<Slot> parseSlots(String text) {
        List<Slot> out = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return out;
        for (String rawLine : text.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || !line.contains("\"" + SLOT_MAGIC + "\""))
                continue;
            try {
                JSONObject o = new JSONObject(line);
                if (o.optInt(SLOT_MAGIC, 0) != 1) continue;
                String data = o.optString("data", "");
                if (data.isEmpty()) continue;
                if (!sha256Hex(data).equals(o.optString("sha256", "")))
                    continue;
                if (validateBackupJsonPlain(data) != null) continue;
                Slot sl = new Slot();
                sl.seq = o.optLong("seq", 0);
                sl.createdAt = o.optLong("created_at", 0);
                if (sl.createdAt <= 0) {
                    try {
                        sl.createdAt = new JSONObject(data)
                                .optLong("created_at", 0);
                    } catch (Exception ignored) {}
                }
                sl.data = data;
                sl.line = line;
                out.add(sl);
            } catch (Exception ignored) {
            }
        }
        if (out.isEmpty() && validateBackupJsonPlain(text) == null) {
            Slot sl = new Slot();
            sl.seq = 0;
            sl.data = text;
            try {
                sl.createdAt = new JSONObject(text).optLong("created_at", 0);
            } catch (Exception ignored) {}
            sl.line = makeSlotLine(0, sl.createdAt, text);
            if (sl.line != null) out.add(sl);
        }
        Collections.sort(out, (a, b) -> a.seq != b.seq
                ? Long.compare(a.seq, b.seq)
                : Long.compare(a.createdAt, b.createdAt));
        return out;
    }

    static Slot bestSlot(String text) {
        List<Slot> slots = parseSlots(text);
        return slots.isEmpty() ? null : slots.get(slots.size() - 1);
    }

    /**
     * Inner backup JSON of the newest valid slot in {@code text}, the
     * text itself if it is a plain (old/manual) backup, or null if no
     * restorable backup is in there. Restore paths must use this so
     * both the single slot file and old timestamp files restore.
     */
    public static String extractBestBackupJson(String text) {
        Slot best = bestSlot(text);
        return best == null ? null : best.data;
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

    /** One child document of the backup folder. */
    private static class Child {
        String docId, name;
        long size = -1, lastModified = 0;
        Uri uri;
    }

    private static boolean isFixedName(String name) {
        if (name == null) return false;
        if (name.equals(FIXED_NAME)) return true;
        return name.startsWith("my-step-counter-backup (")
                && name.endsWith(").json");
    }

    /** Files this app owns in the folder (fixed file, old timestamp
     *  backups, stale temp/old files). Nothing else is ever touched. */
    private static boolean isOurBackupName(String name) {
        return name != null && (isFixedName(name)
                || name.startsWith(FILE_PREFIX));
    }

    private static List<Child> listChildren(Context ctx, Uri treeUri,
                                            String docId) throws Exception {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, docId);
        String[] cols = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED};
        List<Child> out = new ArrayList<>();
        Cursor cur = null;
        try {
            try {
                cur = ctx.getContentResolver().query(children, cols,
                        null, null, null);
            } catch (Exception e) {
                cur = ctx.getContentResolver().query(children,
                        new String[]{cols[0], cols[1]}, null, null, null);
            }
            if (cur == null)
                throw new SecurityException("cannot list backup folder");
            int sizeIdx = cur.getColumnIndex(
                    DocumentsContract.Document.COLUMN_SIZE);
            int modIdx = cur.getColumnIndex(
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED);
            while (cur.moveToNext()) {
                Child c = new Child();
                c.docId = cur.getString(0);
                c.name = cur.getString(1);
                if (sizeIdx >= 0 && !cur.isNull(sizeIdx))
                    c.size = cur.getLong(sizeIdx);
                if (modIdx >= 0 && !cur.isNull(modIdx))
                    c.lastModified = cur.getLong(modIdx);
                c.uri = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri, c.docId);
                out.add(c);
            }
        } finally {
            if (cur != null) cur.close();
        }
        return out;
    }

    /** Read a whole document. Throws on any read failure; a short read
     *  against a known size is a failure too (provider still syncing),
     *  never silently treated as the file's real content. */
    private static byte[] readDocument(Context ctx, Child c) throws Exception {
        try (InputStream is = ctx.getContentResolver().openInputStream(c.uri)) {
            if (is == null) throw new java.io.IOException("cannot open file");
            java.io.ByteArrayOutputStream bos =
                    new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            byte[] bytes = bos.toByteArray();
            if (c.size > 0 && bytes.length < c.size)
                throw new java.io.IOException("short read");
            return bytes;
        }
    }

    /** Overwrite the SAME document in place (truncate + write). No new
     *  file, no rename, no delete: Drive sees one file being updated. */
    private static void overwriteDocument(Context ctx, Uri uri, byte[] bytes)
            throws Exception {
        Exception last = null;
        for (String mode : new String[]{"wt", "w"}) {
            try (OutputStream os = ctx.getContentResolver()
                    .openOutputStream(uri, mode)) {
                if (os == null)
                    throw new java.io.IOException("could not open backup file");
                os.write(bytes);
                os.flush();
                return;
            } catch (Exception e) {
                last = e;
            }
        }
        throw last;
    }

    /**
     * Write the auto backup (no routes/coords) into the picked folder,
     * overwriting the one fixed file. Manual Refresh and the daily
     * 9:00 pm run both come through here, so both behave identically.
     * The new backup is generated and validated before the folder is
     * touched; the previous good backup is carried as the first slot
     * line of the same file, so a failed/torn write still leaves a
     * restorable backup. Old timestamp files are deleted only after
     * the single file is verified to hold both slots.
     * @return true only if the new backup is in place (or, on Google
     *         Drive, written and merely awaiting read-back sync — in
     *         that case nothing is deleted yet).
     */
    public static boolean writeAutoBackup(Context ctx) {
        synchronized (AUTO_LOCK) { return writeAutoBackupLocked(ctx); }
    }
    private static boolean writeAutoBackupLocked(Context ctx) {
        SharedPreferences sp = Prefs.sp(ctx);
        String folder = sp.getString("auto_backup_folder", "");
        if (folder == null || folder.isEmpty()) return false;

        String json = autoBackupJson(ctx);
        if (json == null || validateBackupJsonPlain(json) != null) {
            recordFailure(ctx, "could not generate backup data", false);
            return false;
        }
        long now = System.currentTimeMillis();
        long createdAt = now;
        try {
            long ca = new JSONObject(json).optLong("created_at", 0);
            if (ca > 0) createdAt = ca;
        } catch (Exception ignored) {}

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
        boolean isDrive = "drive".equals(folderKind(ctx));

        List<Child> ours = new ArrayList<>();
        try {
            for (Child c : listChildren(ctx, treeUri, docId))
                if (isOurBackupName(c.name)) ours.add(c);
        } catch (Exception e) {
            recordFailure(ctx, "cannot access backup folder",
                    isPermissionError(e));
            return false;
        }
        Child fixed = null;
        List<Child> others = new ArrayList<>();
        for (Child c : ours) {
            if (isFixedName(c.name)
                    && (fixed == null || c.name.equals(FIXED_NAME))) {
                if (fixed != null) others.add(fixed);
                fixed = c;
            } else {
                others.add(c);
            }
        }
        Collections.sort(others, (a, b) -> {
            boolean aTmp = a.name.endsWith(".tmp.json")
                    || a.name.endsWith(".old.json");
            boolean bTmp = b.name.endsWith(".tmp.json")
                    || b.name.endsWith(".old.json");
            if (aTmp != bTmp) return aTmp ? 1 : -1;
            return nameKey(b.name).compareTo(nameKey(a.name));
        });

        Slot prev = null;
        byte[] originalFixedBytes = null;
        boolean fixedReadFailed = false;
        boolean cleanupSafe = true;
        List<Child> toRead = new ArrayList<>();
        if (fixed != null) toRead.add(fixed);
        for (int k = 0; k < Math.min(2, others.size()); k++)
            toRead.add(others.get(k));
        for (Child c : toRead) {
            try {
                byte[] bytes = readDocument(ctx, c);
                if (c == fixed) originalFixedBytes = bytes;
                Slot best = bestSlot(new String(bytes, "UTF-8"));
                if (best != null && (prev == null
                        || best.createdAt > prev.createdAt
                        || (best.createdAt == prev.createdAt
                            && best.seq > prev.seq)))
                    prev = best;
                if (best == null && bytes.length == 0 && c == fixed
                        && isDrive && c.lastModified > 0
                        && now - c.lastModified < 10L * 60 * 1000) {
                    fixedReadFailed = true;
                }
            } catch (Exception e) {
                cleanupSafe = false;
                if (c == fixed) fixedReadFailed = true;
            }
        }
        if (fixed != null && fixedReadFailed && prev == null) {
            recordFailure(ctx, "previous backup could not be read", false);
            return false;
        }
        if (prev == null && !others.isEmpty()) cleanupSafe = false;

        long newSeq = (prev == null ? 0 : prev.seq) + 1;
        String newLine = makeSlotLine(newSeq, createdAt, json);
        if (newLine == null) {
            recordFailure(ctx, "could not generate backup data", false);
            return false;
        }
        String fileText = (prev == null ? "" : prev.line + "\n")
                + newLine + "\n";
        Slot check = bestSlot(fileText);
        if (check == null || check.seq != newSeq
                || !json.equals(check.data)
                || (prev != null && parseSlots(fileText).size() < 2)) {
            recordFailure(ctx, "backup validation failed", false);
            return false;
        }
        byte[] bytes;
        try { bytes = fileText.getBytes("UTF-8"); }
        catch (Exception e) {
            recordFailure(ctx, "encoding failed", false);
            return false;
        }

        Uri targetUri;
        String targetDocId;
        try {
            if (fixed != null) {
                targetUri = fixed.uri;
                targetDocId = fixed.docId;
            } else {
                targetUri = DocumentsContract.createDocument(
                        ctx.getContentResolver(), parent,
                        "application/json", FIXED_NAME);
                if (targetUri == null)
                    throw new java.io.IOException(
                            "could not create backup file");
                targetDocId = DocumentsContract.getDocumentId(targetUri);
            }
            overwriteDocument(ctx, targetUri, bytes);
        } catch (Exception e) {
            recordFailure(ctx,
                    e.getMessage() == null ? "backup write failed"
                            : e.getMessage(),
                    isPermissionError(e));
            return false;
        }

        Child target = new Child();
        target.docId = targetDocId;
        target.name = FIXED_NAME;
        target.uri = targetUri;
        target.size = -1;
        boolean verified = false;
        boolean prevStillThere = false;
        boolean sawAnyValid = false;
        for (int attempt = 0; attempt < 6 && !verified; attempt++) {
            if (attempt > 0) {
                try { Thread.sleep(1500); }
                catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            try {
                byte[] back = readDocument(ctx, target);
                List<Slot> slots = parseSlots(new String(back, "UTF-8"));
                for (Slot sl : slots) {
                    sawAnyValid = true;
                    if (sl.seq == newSeq && json.equals(sl.data))
                        verified = true;
                    if (prev != null && sl.seq == prev.seq
                            && prev.data.equals(sl.data))
                        prevStillThere = true;
                }
            } catch (Exception ignored) {
            }
        }

        if (!verified) {
            if (isDrive && !prevStillThere && !sawAnyValid) {
                sp.edit().putLong("last_backup_at", now)
                        .putLong("last_auto_backup_at", now).apply();
                clearAutoBackupFailure(ctx);
                return true;
            }
            if (prevStillThere) {
                recordFailure(ctx, "backup verify failed", false);
                return false;
            }
            if (!isDrive) {
                try {
                    byte[] repair = originalFixedBytes != null
                            ? originalFixedBytes
                            : prev != null
                                ? (prev.line + "\n").getBytes("UTF-8")
                                : bytes;
                    overwriteDocument(ctx, targetUri, repair);
                } catch (Exception ignored) {}
            }
            recordFailure(ctx, "backup verify failed", false);
            return false;
        }

        if (cleanupSafe) {
            for (Child c : ours) {
                if (c.docId != null && c.docId.equals(targetDocId)) continue;
                try {
                    DocumentsContract.deleteDocument(
                            ctx.getContentResolver(), c.uri);
                } catch (Exception ignored) {
                }
            }
        }

        sp.edit().putLong("last_backup_at", now)
                .putLong("last_auto_backup_at", now).apply();
        clearAutoBackupFailure(ctx);
        return true;
    }

    /** Sortable key for backup names: "yyyy-MM-dd" (old) and
     *  "yyyy-MM-dd-HHmmss" (new) must order chronologically, which plain
     *  lexicographic order gets wrong ('-' < '.'). */
    private static String nameKey(String name) {
        String core = name;
        if (core.startsWith(FILE_PREFIX)) core = core.substring(FILE_PREFIX.length());
        if (core.endsWith(".json")) core = core.substring(0, core.length() - 5);
        if (core.length() == 10) core = core + "-000000";
        return core;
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

    /** Backup documents in restore order: the fixed single file first,
     *  then old timestamp backups newest-first. */
    private static List<Child> backupCandidates(Context ctx) {
        List<Child> out = new ArrayList<>();
        String folder = Prefs.sp(ctx).getString("auto_backup_folder", "");
        if (folder == null || folder.isEmpty()) return out;
        try {
            Uri treeUri = Uri.parse(folder);
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            List<Child> fixed = new ArrayList<>();
            List<Child> others = new ArrayList<>();
            for (Child c : listChildren(ctx, treeUri, docId)) {
                if (!isOurBackupName(c.name)) continue;
                if (isFixedName(c.name)) fixed.add(c);
                else others.add(c);
            }
            Collections.sort(others, (a, b) -> {
                boolean aTmp = a.name.endsWith(".tmp.json")
                        || a.name.endsWith(".old.json");
                boolean bTmp = b.name.endsWith(".tmp.json")
                        || b.name.endsWith(".old.json");
                if (aTmp != bTmp) return aTmp ? 1 : -1;
                return nameKey(b.name).compareTo(nameKey(a.name));
            });
            out.addAll(fixed);
            out.addAll(others);
        } catch (Exception ignored) {}
        return out;
    }

    /** URI of the single auto-backup file (or, before migration, the
     *  newest old timestamp backup), or null if none / unreachable. */
    public static Uri latestAutoBackupUri(Context ctx) {
        List<Child> candidates = backupCandidates(ctx);
        return candidates.isEmpty() ? null : candidates.get(0).uri;
    }

    /**
     * Inner backup JSON of the newest restorable backup in the chosen
     * folder — from the single slot file, or from an old timestamp
     * backup if that is newer / the single file is unreadable. Null if
     * no valid backup is found. Used by Restore.
     */
    public static String readLatestBackupJson(Context ctx) {
        Slot best = null;
        int checked = 0;
        for (Child c : backupCandidates(ctx)) {
            if (checked >= 5) break;
            checked++;
            try {
                Slot sl = bestSlot(new String(
                        readDocument(ctx, c), "UTF-8"));
                if (sl != null && (best == null
                        || sl.createdAt > best.createdAt))
                    best = sl;
            } catch (Exception ignored) {
            }
        }
        return best == null ? null : best.data;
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
