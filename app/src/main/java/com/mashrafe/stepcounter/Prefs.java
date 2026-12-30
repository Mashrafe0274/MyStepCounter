package com.mashrafe.stepcounter;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

public class Prefs {
    public static SharedPreferences sp(Context c){
        return c.getSharedPreferences("settings",Context.MODE_PRIVATE);
    }
    public static boolean bn(Context c){ return !"en".equals(sp(c).getString("lang","bn")); }
    public static boolean dark(Context c){ return sp(c).getBoolean("dark",true); }
    public static float textScale(Context c){
        String t=sp(c).getString("textsize","normal");
        return "small".equals(t)?0.88f:("large".equals(t)?1.16f:("xlarge".equals(t)?1.30f:1.0f));
    }
    /** Suggestion shown only as a hint when prompting for a goal.
     *  It is never saved or treated as the user's goal. */
    public static final int SUGGESTED_GOAL=10000;
    /** True only if the user actually set a goal. Legacy installs that
     *  stored a "goal" value before the goal_set flag existed count as set
     *  (their value is kept); a fresh install has no goal. */
    public static boolean isGoalSet(Context c){
        SharedPreferences s=sp(c);
        return s.getInt("goal",0)>0
                && (s.getBoolean("goal_set",false) || s.contains("goal"));
    }
    /** The user's daily goal, or 0 while unset (no pre-filled goal).
     *  Callers must handle 0: show a prompt, never "Goal 0". */
    public static int goal(Context c){
        return isGoalSet(c) ? sp(c).getInt("goal",0) : 0;
    }
    /** Store a new daily goal AND snapshot it onto today's Db row, so past
     *  days keep the goal that applied then (streak/badges are not rewritten
     *  retroactively). MainActivity should call this instead of
     *  sp().edit().putInt("goal",g) at every goal-change site. */
    public static void setGoal(Context c,int goal){
        if(goal<=0) return;
        sp(c).edit().putInt("goal",goal).putBoolean("goal_set",true).apply();
        try{ Db.get(c).recordGoal(Db.today(),goal); }catch(Exception ignored){}
    }

    // ---------- counting on/off (explicit user opt-in) ----------
    public static boolean hasActivityPermission(Context c){
        return Build.VERSION.SDK_INT<29
            || c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)
                ==PackageManager.PERMISSION_GRANTED;
    }
    /** True only if the user explicitly enabled counting.
     *  Legacy installs (from before this flag existed) are migrated once:
     *  permission granted + evidence the service already counted for them
     *  (last_raw / sensor_hardware / goal_done_date) means they had counting
     *  on, so we persist counting_enabled=true for them. A fresh install has
     *  none of that evidence and stays OFF until setCountingEnabled(true). */
    public static boolean isCountingEnabled(Context c){
        SharedPreferences s=sp(c);
        if(s.contains("counting_enabled")) return s.getBoolean("counting_enabled",false);
        boolean legacy = hasActivityPermission(c)
            && (s.contains("last_raw") || s.contains("sensor_hardware")
                || s.contains("goal_done_date"));
        if(legacy) s.edit().putBoolean("counting_enabled",true).apply();
        return legacy;
    }
    public static void setCountingEnabled(Context c,boolean on){
        sp(c).edit().putBoolean("counting_enabled",on).apply();
    }

    // ---------- height / weight: NO silent sample defaults ----------
    // heightCm()/weightKg() return 0 when the user has not entered a real
    // value. The old silent 168 cm / 65 kg defaults made Distance/Calories/
    // BMI look real for a user who never entered anything. Callers that
    // display the value must check isHeightSet()/isWeightSet() and show
    // "Not set" (or prompt) instead of 0. Distance/calories/speed return 0
    // and formatDistance() returns "—" while unset.
    public static boolean isHeightSet(Context c){
        float h=sp(c).getFloat("height",0f);
        return sp(c).getBoolean("height_set",false) && h>80f && h<250f;
    }
    public static boolean isWeightSet(Context c){
        float w=sp(c).getFloat("weight",0f);
        return sp(c).getBoolean("weight_set",false) && w>20f && w<300f;
    }
    public static float heightCm(Context c){
        return isHeightSet(c) ? sp(c).getFloat("height",0f) : 0f;
    }
    public static float weightKg(Context c){
        return isWeightSet(c) ? sp(c).getFloat("weight",0f) : 0f;
    }
    public static void setHeightCm(Context c,float cm){
        if(cm>80f&&cm<250f)
            sp(c).edit().putFloat("height",cm).putBoolean("height_set",true).apply();
    }
    public static void setWeightKg(Context c,float kg){
        if(kg>20f&&kg<300f)
            sp(c).edit().putFloat("weight",kg).putBoolean("weight_set",true).apply();
    }
    /** The user's own name, empty until they enter it. Nothing personal
     *  is pre-filled (user rule 2026-12-30); the developer credit name is
     *  separate and lives only on the Developer Info screen. */
    public static String name(Context c){
        String n=sp(c).getString("name","");
        return n==null?"":n.trim();
    }
    public static boolean isNameSet(Context c){ return !name(c).isEmpty(); }
    public static boolean paused(Context c){ return sp(c).getBoolean("paused",false); }
    public static boolean liveNotif(Context c){ return sp(c).getBoolean("livenotif",true); }
    /** stride in metres from height (walking stride ~0.414*height); 0 if height unset */
    public static double strideM(Context c){
        return isHeightSet(c) ? heightCm(c)/100.0*0.414 : 0.0;
    }
    public static boolean hasDistanceEstimate(Context c){ return isHeightSet(c); }
    public static boolean hasCaloriesEstimate(Context c){
        return isHeightSet(c) && isWeightSet(c);
    }
    public static double distanceKm(Context c,int steps){ return steps*strideM(c)/1000.0; }
    public static boolean mile(Context c){ return "mile".equals(sp(c).getString("distunit","km")); }
    public static double distanceM(Context c,long steps){ return steps*strideM(c); }
    /** User rule: Km mode -> below 1000 m show meters ("45 m","800 m"),
        at/above 1 km show km with decimals ("1.25 km").
        Mile mode -> below 0.1 mile show meters, else miles with decimals.
        NOTE: this formats a real measured distance (e.g. GPS/session metres)
        and is unaffected by height being unset. */
    public static String formatDistanceM(Context c,double meters){
        if(mile(c)){
            double miles=meters/1609.344;
            if(miles<0.1) return Math.round(meters)+" m";
            return String.format(java.util.Locale.US,"%.2f mile",miles);
        }
        if(meters<1000) return Math.round(meters)+" m";
        return String.format(java.util.Locale.US,"%.2f km",meters/1000.0);
    }
    /** Step-derived distance. Returns "—" (not a fake 0/sample value) while
     *  height is unset; UI should prompt for height next to it. */
    public static String formatDistance(Context c,long steps){
        if(!isHeightSet(c)) return "—";
        return formatDistanceM(c,distanceM(c,steps));
    }
    /** kcal approx: 0.75 kcal per kg per km walking; 0 unless height AND
     *  weight are really set. */
    public static double calories(Context c,int steps){
        if(!hasCaloriesEstimate(c)) return 0.0;
        return distanceKm(c,steps)*weightKg(c)*0.75;
    }

    // ---------- cadence / speed expiry ----------
    /** Cadence older than this is stale (user stopped walking). 90 s covers
     *  the 60 s sensor batching latency plus margin. */
    public static final long CADENCE_TTL_MS=90_000L;
    /** Current cadence in steps/min, or 0 if the last step event is stale.
     *  MainActivity must use this instead of reading "last_cadence" raw,
     *  otherwise Speed/Cadence keep showing the last walk forever. */
    public static float currentCadence(Context c){
        SharedPreferences s=sp(c);
        long at=s.getLong("last_cadence_at",0);
        if(at<=0 || System.currentTimeMillis()-at>CADENCE_TTL_MS) return 0f;
        if(paused(c) || !isCountingEnabled(c)) return 0f;
        return s.getFloat("last_cadence",0f);
    }
    public static void clearCadence(Context c){
        sp(c).edit().putFloat("last_cadence",0f).putLong("last_cadence_at",0).apply();
    }
    /** Current speed km/h from live cadence; 0 when not walking / height unset. */
    public static double currentSpeedKmh(Context c){
        float cad=currentCadence(c);
        if(cad<=0 || !isHeightSet(c)) return 0.0;
        return cad*strideM(c)*60.0/1000.0;
    }
}
