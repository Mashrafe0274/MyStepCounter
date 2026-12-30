package com.mashrafe.stepcounter;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class Db extends SQLiteOpenHelper {
    public static class Day {
        public String date; public int steps, walk, run, activeMin;
        /** Estimated active seconds (from cadence/step intervals). activeMin
         *  is derived from this (rounded), so 1 step is no longer 1 minute. */
        public double activeSec;
        /** Goal snapshot that applied on this day; 0 = unknown (legacy day
         *  recorded before snapshots existed -> caller goal is the fallback). */
        public int goal;
        /** Latched true once this day's goal was met; never un-latches when
         *  the user later raises the goal. */
        public boolean goalMet;
        public Day(String d,int s,int w,int r,int a){date=d;steps=s;walk=w;run=r;activeMin=a;activeSec=a*60.0;}
        /** Effective goal for streak/badge maths. */
        public int effectiveGoal(int fallbackGoal){ return goal>0?goal:fallbackGoal; }
        public boolean metGoal(int fallbackGoal){
            int g=effectiveGoal(fallbackGoal);
            return goalMet || (g>0 && steps>=g);
        }
    }
    public static class Notif {
        public long id, ts; public String title, body; public boolean seen;
    }

    // Badge thresholds (single source; MainActivity.badges() titles/targets
    // must stay in sync with these ids/thresholds).
    // ONLY Daily-Goal completion streak tiers (user rule): single-day and
    // total-step badges were removed. first_goal is the legacy id of the
    // 1-day tier, kept so persisted/restored badges stay earned.
    public static final String BADGE_FIRST_GOAL="first_goal"; // 1 day
    public static final String BADGE_STREAK_7="streak_7";
    public static final String BADGE_STREAK_30="streak_30";
    public static final String BADGE_STREAK_90="streak_90";
    public static final String BADGE_STREAK_180="streak_180";
    public static final String BADGE_STREAK_365="streak_365";
    public static final String BADGE_STREAK_730="streak_730";
    public static final String BADGE_STREAK_1095="streak_1095";
    public static final String BADGE_STREAK_1825="streak_1825";
    public static final int[] BADGE_STREAK_TIERS={1,7,30,90,180,365,730,1095,1825};
    public static final String[] BADGE_STREAK_IDS={BADGE_FIRST_GOAL,BADGE_STREAK_7,
        BADGE_STREAK_30,BADGE_STREAK_90,BADGE_STREAK_180,BADGE_STREAK_365,
        BADGE_STREAK_730,BADGE_STREAK_1095,BADGE_STREAK_1825};
    public static boolean isStreakBadgeId(String id){
        if(id==null) return false;
        for(String b:BADGE_STREAK_IDS) if(b.equals(id)) return true;
        return false;
    }

    private static Db inst;
    public static synchronized Db get(Context c){
        if(inst==null) inst=new Db(c.getApplicationContext());
        return inst;
    }
    private Db(Context c){ super(c,"steps.db",null,6); }

    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE days(date TEXT PRIMARY KEY, steps INTEGER, walk INTEGER, run INTEGER, active INTEGER, goal INTEGER, goal_met INTEGER, active_sec REAL)");
        db.execSQL("CREATE TABLE hours(date TEXT, hour INTEGER, steps INTEGER, PRIMARY KEY(date,hour))");
        db.execSQL("CREATE TABLE notifs(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, title TEXT, body TEXT, seen INTEGER)");
        db.execSQL("CREATE TABLE sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, ts INTEGER, duration_sec INTEGER, steps INTEGER, distance_m REAL, notes TEXT, effort INTEGER, photo_uri TEXT, route TEXT, gps_distance_m REAL)");
        db.execSQL("CREATE TABLE weight_log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, kg REAL)");
        db.execSQL("CREATE TABLE earned_badges(id TEXT PRIMARY KEY, earned_at INTEGER)");
        createHealthTables(db);
    }
    static void createHealthTables(SQLiteDatabase db){
        db.execSQL("CREATE TABLE IF NOT EXISTS water_log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, ml INTEGER)");
        db.execSQL("CREATE TABLE IF NOT EXISTS sleep_log(date TEXT PRIMARY KEY, bed_ts INTEGER, wake_ts INTEGER)");
        db.execSQL("CREATE TABLE IF NOT EXISTS food_log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, name_bn TEXT, name_en TEXT, serving TEXT, qty REAL, kcal_per REAL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS custom_foods(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, serving TEXT, kcal REAL)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int o,int n){
        if(o<2) db.execSQL("CREATE TABLE IF NOT EXISTS sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, ts INTEGER, duration_sec INTEGER, steps INTEGER, distance_m REAL)");
        if(o<3){
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN notes TEXT"); }catch(Exception ignored){}
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN effort INTEGER"); }catch(Exception ignored){}
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN photo_uri TEXT"); }catch(Exception ignored){}
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN route TEXT"); }catch(Exception ignored){}
            try{ db.execSQL("ALTER TABLE sessions ADD COLUMN gps_distance_m REAL"); }catch(Exception ignored){}
            db.execSQL("CREATE TABLE IF NOT EXISTS weight_log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, kg REAL)");
        }
        if(o<4) ensureDayColumns(db);
        if(o<5) ensureBadgeTable(db);
        if(o<6) createHealthTables(db);
    }
    private void ensureBadgeTable(SQLiteDatabase db){
        try{ db.execSQL("CREATE TABLE IF NOT EXISTS earned_badges(id TEXT PRIMARY KEY, earned_at INTEGER)"); }
        catch(Exception ignored){}
    }
    @Override public void onOpen(SQLiteDatabase db){
        super.onOpen(db);
        // Guard against a partially-applied upgrade: columns are cheap to
        // re-check and every read below assumes they exist.
        ensureDayColumns(db);
        ensureBadgeTable(db);
        createHealthTables(db);
        // One session per (kind, start-ts): makes restore/double-stop
        // idempotent at the storage layer. If legacy duplicates already
        // exist the index cannot be created; addSession()'s code guard
        // still applies, so failure here is not fatal.
        try{ db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_sessions_kind_ts ON sessions(kind,ts)"); }
        catch(Exception ignored){}
    }
    private void ensureDayColumns(SQLiteDatabase db){
        try{ db.execSQL("ALTER TABLE days ADD COLUMN goal INTEGER"); }catch(Exception ignored){}
        try{ db.execSQL("ALTER TABLE days ADD COLUMN goal_met INTEGER"); }catch(Exception ignored){}
        try{ db.execSQL("ALTER TABLE days ADD COLUMN active_sec REAL"); }catch(Exception ignored){}
        // Legacy rows: active minutes were the only record; seed seconds from
        // them once. goal stays 0/NULL (unknown then) and goal_met stays
        // unset: past goals cannot be recovered, so streak/badge maths falls
        // back to the current goal for those days only.
        try{ db.execSQL("UPDATE days SET active_sec=COALESCE(active,0)*60.0 WHERE active_sec IS NULL"); }
        catch(Exception ignored){}
    }

    public static String today(){ return fmt(new Date()); }
    private static final ThreadLocal<SimpleDateFormat> FMT=
        ThreadLocal.withInitial(()->new SimpleDateFormat("yyyy-MM-dd",Locale.US));
    public static String fmt(Date d){ return FMT.get().format(d); }
    public static String offsetDay(int off){
        Calendar c=Calendar.getInstance(); c.add(Calendar.DAY_OF_YEAR,off); return fmt(c.getTime());
    }
    /** Whole calendar days from a to b (b-a), DST-proof: both dates are
     *  re-based to UTC midnights, so a 23/25-hour local day cannot shrink
     *  or stretch the count the way a millis/86400000 division does. */
    private static long calendarDaysBetween(String a,String b){
        Calendar ca=parseDay(a), cb=parseDay(b);
        if(ca==null||cb==null) return -1;
        java.util.Calendar x=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        x.clear(); x.set(ca.get(Calendar.YEAR),ca.get(Calendar.MONTH),ca.get(Calendar.DAY_OF_MONTH));
        java.util.Calendar y=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        y.clear(); y.set(cb.get(Calendar.YEAR),cb.get(Calendar.MONTH),cb.get(Calendar.DAY_OF_MONTH));
        return (y.getTimeInMillis()-x.getTimeInMillis())/86400000L;
    }
    private static Calendar parseDay(String date){
        try{
            Date d=new SimpleDateFormat("yyyy-MM-dd",Locale.US).parse(date);
            Calendar c=Calendar.getInstance(); c.setTime(d); return c;
        }catch(Exception e){ return null; }
    }

    private Day readDay(Cursor cur){
        // date,steps,walk,run,active,goal,goal_met,active_sec
        Day d=new Day(cur.getString(0),cur.getInt(1),cur.getInt(2),cur.getInt(3),cur.getInt(4));
        d.goal=cur.isNull(5)?0:cur.getInt(5);
        d.goalMet=!cur.isNull(6)&&cur.getInt(6)==1;
        if(!cur.isNull(7)) d.activeSec=cur.getDouble(7);
        // activeMin is display rounding of the seconds estimate.
        d.activeMin=(int)Math.round(d.activeSec/60.0);
        return d;
    }
    private static final String DAY_COLS="date,steps,walk,run,active,goal,goal_met,active_sec";

    public synchronized Day day(String date){
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT "+DAY_COLS+" FROM days WHERE date=?",new String[]{date});
        Day d=new Day(date,0,0,0,0);
        if(cur.moveToFirst()) d=readDay(cur);
        cur.close(); return d;
    }

    private void writeDay(SQLiteDatabase db,Day d){
        d.activeMin=(int)Math.round(d.activeSec/60.0);
        ContentValues v=new ContentValues();
        v.put("date",d.date); v.put("steps",d.steps); v.put("walk",d.walk); v.put("run",d.run);
        v.put("active",d.activeMin); v.put("active_sec",d.activeSec);
        v.put("goal",d.goal); v.put("goal_met",d.goalMet?1:0);
        db.insertWithOnConflict("days",null,v,SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Snapshot today's (or a given day's) goal without touching steps.
     *  Called via Prefs.setGoal when the user changes the goal. A day whose
     *  goal is already met keeps its frozen snapshot (latched). */
    public synchronized void recordGoal(String date,int goal){
        if(goal<=0) return;
        Day d=day(date);
        if(d.goalMet) return;
        d.goal=goal;
        if(d.steps>=goal) d.goalMet=true;
        writeDay(getWritableDatabase(),d);
    }
    public synchronized int goalForDay(String date,int fallbackGoal){
        return day(date).effectiveGoal(fallbackGoal);
    }
    public synchronized boolean goalMet(String date,int fallbackGoal){
        return day(date).metGoal(fallbackGoal);
    }

    /** Add steps with an active-seconds estimate and the current goal.
     *  The goal snapshot for the day tracks the current goal only until the
     *  goal is met, then freezes; past days are never rewritten.
     *  Returns new total for the day. */
    public synchronized int addSteps(String date,int delta,boolean running,int hour,
                                     double activeSecDelta,int currentGoal){
        Day d=day(date);
        d.steps+=delta; if(running) d.run+=delta; else d.walk+=delta;
        if(activeSecDelta>0) d.activeSec+=activeSecDelta;
        if(!d.goalMet && currentGoal>0){
            // Only the live day's snapshot follows goal changes. A batched
            // event attributed to a past day must not rewrite that day's goal.
            if(date.equals(today()) || d.goal<=0) d.goal=currentGoal;
        }
        if(d.goal>0 && d.steps>=d.goal) d.goalMet=true;
        SQLiteDatabase db=getWritableDatabase();
        writeDay(db,d);
        // hourly
        Cursor cur=getReadableDatabase().rawQuery("SELECT steps FROM hours WHERE date=? AND hour=?",
                new String[]{date,String.valueOf(hour)});
        int h=cur.moveToFirst()?cur.getInt(0):0; cur.close();
        ContentValues hv=new ContentValues();
        hv.put("date",date); hv.put("hour",hour); hv.put("steps",h+delta);
        db.insertWithOnConflict("hours",null,hv,SQLiteDatabase.CONFLICT_REPLACE);
        return d.steps;
    }

    /** Subtract steps (provisional detector steps the hardware counter
     *  never confirmed). Clamped at zero per bucket/hour; goal latch
     *  recomputed so an inflated total cannot keep a goal 'met'. */
    public synchronized int removeSteps(String date,int delta,boolean running,int hour){
        if(delta<=0) return day(date).steps;
        Day d=day(date);
        d.steps=Math.max(0,d.steps-delta);
        if(running) d.run=Math.max(0,d.run-delta);
        else d.walk=Math.max(0,d.walk-delta);
        // Keep walk+run consistent with total after clamping.
        int excess=(d.walk+d.run)-d.steps;
        if(excess>0){ int cut=Math.min(d.walk,excess); d.walk-=cut; excess-=cut;
            if(excess>0) d.run=Math.max(0,d.run-excess); }
        d.goalMet=d.goal>0&&d.steps>=d.goal;
        SQLiteDatabase db=getWritableDatabase();
        writeDay(db,d);
        Cursor cur=getReadableDatabase().rawQuery("SELECT steps FROM hours WHERE date=? AND hour=?",
                new String[]{date,String.valueOf(hour)});
        int h=cur.moveToFirst()?cur.getInt(0):0; cur.close();
        ContentValues hv=new ContentValues();
        hv.put("date",date); hv.put("hour",hour); hv.put("steps",Math.max(0,h-delta));
        db.insertWithOnConflict("hours",null,hv,SQLiteDatabase.CONFLICT_REPLACE);
        return d.steps;
    }

    /** Legacy signature kept for compatibility. Prefer the active-seconds
     *  overload: newActiveMinute=true used to credit a full minute for even
     *  a single step. */
    public synchronized int addSteps(String date,int delta,boolean running,int hour,boolean newActiveMinute){
        return addSteps(date,delta,running,hour,newActiveMinute?60.0:0.0,0);
    }

    public synchronized int[] hourly(String date){
        int[] out=new int[24];
        Cursor cur=getReadableDatabase().rawQuery("SELECT hour,steps FROM hours WHERE date=?",new String[]{date});
        while(cur.moveToNext()){ int h=cur.getInt(0); if(h>=0&&h<24) out[h]=cur.getInt(1); }
        cur.close(); return out;
    }

    public synchronized List<Day> lastDays(int n){
        // One range query instead of n separate day() queries.
        Map<String,Day> byDate=new HashMap<>();
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT "+DAY_COLS+" FROM days WHERE date>=? AND date<=?",
            new String[]{offsetDay(-(n-1)),today()});
        while(cur.moveToNext()){ Day d=readDay(cur); byDate.put(d.date,d); }
        cur.close();
        List<Day> out=new ArrayList<>();
        for(int i=n-1;i>=0;i--){
            String date=offsetDay(-i);
            Day d=byDate.get(date);
            if(d==null) d=new Day(date,0,0,0,0);
            out.add(d);
        }
        return out;
    }
    public synchronized List<Day> allDaysDesc(){
        List<Day> out=new ArrayList<>();
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT "+DAY_COLS+" FROM days ORDER BY date DESC",null);
        while(cur.moveToNext()) out.add(readDay(cur));
        cur.close(); return out;
    }
    public synchronized long totalSteps(){
        Cursor cur=getReadableDatabase().rawQuery("SELECT COALESCE(SUM(steps),0) FROM days",null);
        long t=cur.moveToFirst()?cur.getLong(0):0; cur.close(); return t;
    }
    public synchronized Day bestDay(){
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT "+DAY_COLS+" FROM days ORDER BY steps DESC LIMIT 1",null);
        Day d=null;
        if(cur.moveToFirst()) d=readDay(cur);
        cur.close(); return d;
    }

    /** First day with any record, or null. History averages must not count
     *  pre-install days as zero-step days. */
    public synchronized String firstRecordedDate(){
        Cursor cur=getReadableDatabase().rawQuery("SELECT MIN(date) FROM days",null);
        String s=cur.moveToFirst()&&!cur.isNull(0)?cur.getString(0):null;
        cur.close(); return s;
    }
    /** Average steps/day over the last n calendar days, excluding any days
     *  before the first recorded day from the denominator. Days after first
     *  recording with no steps still count as 0 (they are real gaps).
     *  MainActivity: replace sum/n (History) and weekTotal/7 with this. */
    /** Denominator averageStepsLastDays(n) will use: calendar days in the
     *  window on/after the first recorded day. UI should label the average
     *  with this ("last 3 days") instead of claiming a full week for a
     *  brand-new user. 0 when there is no data yet. */
    public synchronized int daysCountedInAverage(int n){
        if(n<=0) return 0;
        String first=firstRecordedDate();
        if(first==null) return 0;
        String windowStart=offsetDay(-(n-1));
        String start=first.compareTo(windowStart)>0?first:windowStart;
        long span=calendarDaysBetween(start,today());
        if(span<0) return 0; // first record is future-dated (clock change)
        return (int)Math.min(n,span+1);
    }
    public synchronized long averageStepsLastDays(int n){
        int days=daysCountedInAverage(n);
        if(days<=0) return 0;
        String first=firstRecordedDate();
        String windowStart=offsetDay(-(n-1));
        String start=first.compareTo(windowStart)>0?first:windowStart;
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT COALESCE(SUM(steps),0) FROM days WHERE date>=? AND date<=?",
            new String[]{start,today()});
        long sum=cur.moveToFirst()?cur.getLong(0):0; cur.close();
        return sum/days;
    }
    /** Highlights "week daily average": last 7 calendar days, but a user
     *  who installed 3 days ago is averaged over 3 days, not 7.
     *  MainActivity hook: replace weekTotal/7 with this. */
    public synchronized long weeklyAverageSteps(){
        return averageStepsLastDays(7);
    }
    /** Average steps/day since the first recorded day (inclusive). */
    public synchronized long averageStepsSinceFirstRecorded(){
        String first=firstRecordedDate();
        if(first==null) return 0;
        long span=calendarDaysBetween(first,today());
        if(span<0) return 0;
        return totalSteps()/(span+1);
    }
    /** First day with steps>0, or null (firstRecordedDate may be a 0-step
     *  row created by setting a goal on install day). */
    public synchronized String firstActiveDate(){
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT MIN(date) FROM days WHERE steps>0",null);
        String s=cur.moveToFirst()&&!cur.isNull(0)?cur.getString(0):null;
        cur.close(); return s;
    }

    public synchronized int streak(int goal){
        // One query for the whole window instead of a query per day.
        Map<String,Day> byDate=new HashMap<>();
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT "+DAY_COLS+" FROM days WHERE date>=?",
            new String[]{offsetDay(-3650)});
        while(cur.moveToNext()){ Day d=readDay(cur); byDate.put(d.date,d); }
        cur.close();
        Day td=byDate.get(today());
        int start=(td!=null&&td.metGoal(goal))?0:1;
        int s=0;
        for(int i=start;i<3650;i++){
            Day d=byDate.get(offsetDay(-i));
            if(d!=null&&d.metGoal(goal)) s++; else break;
        }
        return s;
    }
    /** Best run of consecutive CALENDAR days meeting each day's own goal
     *  snapshot. Missing/gap days (no record) break the run — previously
     *  only recorded days were walked, so gaps silently joined two runs. */
    public synchronized int bestStreak(int goal){
        List<Day> all=allDaysDesc();
        if(all.isEmpty()) return 0;
        Map<String,Day> byDate=new HashMap<>();
        for(Day d:all) byDate.put(d.date,d);
        String first=all.get(all.size()-1).date;
        Calendar cur=parseDay(first);
        if(cur==null) return streak(goal);
        String today=today();
        int best=0,run=0;
        for(int guard=0;guard<36500;guard++){
            String date=fmt(cur.getTime());
            Day d=byDate.get(date);
            if(d!=null && d.metGoal(goal)){ run++; best=Math.max(best,run); }
            else run=0;
            if(date.equals(today)) break;
            cur.add(Calendar.DAY_OF_YEAR,1);
        }
        return Math.max(best,streak(goal));
    }

    /** Freeze legacy days (recorded before goal snapshots, goal=0) at the
     *  given goal, latching goal_met for those that met it. Without this,
     *  legacy days are judged by whatever the CURRENT goal is, so raising
     *  the goal retroactively un-meets them (streak/first_goal shrink).
     *  Freezing at the first goal seen by this version preserves exactly
     *  what the fallback was already showing, then never changes again.
     *  @return days frozen. */
    public synchronized int freezeLegacyGoalSnapshots(int fallbackGoal){
        if(fallbackGoal<=0) return 0;
        int frozen=0;
        for(Day d:allDaysDesc()){
            if(d.goal>0) continue;
            d.goal=fallbackGoal;
            if(d.steps>=fallbackGoal) d.goalMet=true;
            writeDay(getWritableDatabase(),d);
            frozen++;
        }
        return frozen;
    }

    /** True if any day met ITS OWN goal snapshot (first_goal definition).
     *  MainActivity.badges() hook: first_goal current/target must use this
     *  (e.g. target=1,current=anyGoalMetDay?1:0), not bestSteps vs today's
     *  goal, which un-earns the badge when the goal is raised. */
    public synchronized boolean anyGoalMetDay(int currentGoal){
        for(Day d:allDaysDesc()) if(d.metGoal(currentGoal)) return true;
        return false;
    }

    // ---- earned-badge persistence ----
    // A badge, once earned, is stored in earned_badges and never removed:
    // raising the goal, restoring an older backup over newer days, or any
    // other recompute cannot un-earn it. earnedBadgeIds() below unions the
    // live computation with the persisted set and persists anything new,
    // so existing callers (StepService.checkBadges) get persistence with
    // no change. Earned-at is first-seen time (0 = restored/unknown).

    /** Persisted earned badges: id -> earned_at millis (0 if unknown). */
    public synchronized Map<String,Long> earnedBadgesWithDates(){
        Map<String,Long> out=new HashMap<>();
        try{
            Cursor cur=getReadableDatabase().rawQuery(
                "SELECT id,earned_at FROM earned_badges",null);
            while(cur.moveToNext()) out.put(cur.getString(0),cur.getLong(1));
            cur.close();
        }catch(Exception ignored){}
        return out;
    }
    public synchronized Set<String> persistedBadgeIds(){
        return new HashSet<>(earnedBadgesWithDates().keySet());
    }
    public synchronized boolean isBadgeEarned(String id,int currentGoal){
        return earnedBadgeIds(currentGoal).contains(id);
    }
    /** Record badges as earned (insert-or-ignore; never deletes, keeps the
     *  earliest earned_at). @return rows newly inserted. */
    public synchronized int recordEarnedBadges(Map<String,Long> badges){
        if(badges==null||badges.isEmpty()) return 0;
        int inserted=0;
        SQLiteDatabase db=getWritableDatabase();
        for(Map.Entry<String,Long> e:badges.entrySet()){
            String id=e.getKey();
            if(!isStreakBadgeId(id)) continue;
            ContentValues v=new ContentValues();
            v.put("id",id);
            v.put("earned_at",e.getValue()==null?0L:Math.max(0L,e.getValue()));
            if(db.insertWithOnConflict("earned_badges",null,v,
                    SQLiteDatabase.CONFLICT_IGNORE)>0) inserted++;
        }
        return inserted;
    }
    public synchronized int recordEarnedBadges(Set<String> ids){
        if(ids==null||ids.isEmpty()) return 0;
        Map<String,Long> map=new HashMap<>();
        long now=System.currentTimeMillis();
        for(String id:ids) map.put(id,now);
        return recordEarnedBadges(map);
    }
    /** Merge badges from a restored backup (BackupUtil.applyBadges).
     *  Unknown ids are kept: a backup from a newer version may carry
     *  badges this version does not render yet, and dropping them would
     *  lose them permanently. */
    public synchronized int restoreEarnedBadges(Map<String,Long> badges){
        return recordEarnedBadges(badges);
    }

    /** Badge ids earned: live computation (per-day goal snapshots for
     *  first_goal/streaks) UNION persisted earned badges. Side effects by
     *  design: legacy goal snapshots are frozen at currentGoal and any
     *  newly earned badge is persisted, so neither can be lost by a later
     *  goal change. MainActivity.badges() should render earned-ness from
     *  this set; StepService diffs it against the notified set. */
    public synchronized Set<String> earnedBadgeIds(int currentGoal){
        freezeLegacyGoalSnapshots(currentGoal);
        // Only streak tiers survive: legacy single-day/total badges in the
        // persisted set are dropped from view (never re-earned/notified).
        Set<String> out=new HashSet<>();
        for(String id:persistedBadgeIds()) if(isStreakBadgeId(id)) out.add(id);
        int bs=Math.max(streak(currentGoal),bestStreak(currentGoal));
        if(anyGoalMetDay(currentGoal)) bs=Math.max(bs,1);
        for(int i=0;i<BADGE_STREAK_TIERS.length;i++)
            if(bs>=BADGE_STREAK_TIERS[i]) out.add(BADGE_STREAK_IDS[i]);
        recordEarnedBadges(out);
        return out;
    }
    /** Explicit-name alias for call sites that mean "recompute + persist"
     *  (app start, Records screen, after restore / goal change). */
    public synchronized Set<String> refreshEarnedBadges(int currentGoal){
        return earnedBadgeIds(currentGoal);
    }

    /** Restore/merge one day. @return false (nothing written) for a null
     *  day or an unparseable/future-invalid date; negative counts from a
     *  corrupt backup are clamped to 0 instead of poisoning totals. */
    public synchronized boolean putDay(Day d,int[] hours){
        if(d==null||d.date==null||parseDay(d.date)==null) return false;
        d.steps=Math.max(0,d.steps); d.walk=Math.max(0,d.walk);
        d.run=Math.max(0,d.run); d.activeMin=Math.max(0,d.activeMin);
        if(!(d.activeSec>=0)||Double.isNaN(d.activeSec)) d.activeSec=0;
        d.goal=Math.max(0,d.goal);
        // Keep an existing goal snapshot/latch if the incoming
        // day carries none (old backups), and never un-latch goalMet.
        Day existing=day(d.date);
        if(d.goal<=0) d.goal=existing.goal;
        if(existing.goalMet) d.goalMet=true;
        if(d.goal>0 && d.steps>=d.goal) d.goalMet=true;
        if(d.activeSec<=0 && d.activeMin>0) d.activeSec=d.activeMin*60.0;
        writeDay(getWritableDatabase(),d);
        if(hours!=null) for(int h=0;h<24&&h<hours.length;h++){
            ContentValues hv=new ContentValues();
            hv.put("date",d.date); hv.put("hour",h);
            hv.put("steps",Math.max(0,hours[h]));
            getWritableDatabase().insertWithOnConflict("hours",null,hv,SQLiteDatabase.CONFLICT_REPLACE);
        }
        return true;
    }
    public static class Session{
        public long id,ts; public String kind,notes,photoUri,route; public int durationSec,steps,effort; public double distanceM,gpsDistanceM;
    }
    /** Insert a session, with storage-layer guards so no caller (live UI,
     *  restore, double-tap) can create junk rows:
     *  <ul>
     *   <li>kind must be "run"/"walk", ts must be &gt; 0;</li>
     *   <li>0-second sessions are rejected (double-tap stop / corrupt
     *       backup) — durationSec must be &gt; 0;</li>
     *   <li>negative steps/distance are clamped to 0, NaN distance to 0;</li>
     *   <li>duplicate (kind, ts) returns the EXISTING row id without
     *       inserting, making restore and double-stop idempotent even
     *       when the caller's own dedupe list is capped/stale.</li>
     *  </ul>
     *  @return row id (existing id for a duplicate), or -1 if rejected.
     *  MainActivity hook: stopAndSaveSession must treat id&lt;=0 as
     *  "too short, not saved" (no shoe mileage, no effort dialog). */
    public synchronized long addSession(String kind,long ts,int durationSec,int steps,double distanceM){
        if(kind==null) return -1;
        kind=kind.trim().toLowerCase(Locale.US);
        if(!kind.equals("run")&&!kind.equals("walk")) return -1;
        if(ts<=0||durationSec<=0) return -1;
        Session existing=sessionByKindTs(kind,ts);
        if(existing!=null) return existing.id;
        ContentValues v=new ContentValues();
        v.put("kind",kind); v.put("ts",ts); v.put("duration_sec",durationSec);
        v.put("steps",Math.max(0,steps));
        v.put("distance_m",Double.isNaN(distanceM)?0.0:Math.max(0.0,distanceM));
        long id=getWritableDatabase().insertWithOnConflict(
                "sessions",null,v,SQLiteDatabase.CONFLICT_IGNORE);
        if(id<=0){ // unique index caught a race/legacy duplicate
            Session dup=sessionByKindTs(kind,ts);
            return dup==null?-1:dup.id;
        }
        return id;
    }
    public synchronized Session sessionByKindTs(String kind,long ts){
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT "+SESSION_COLS+" FROM sessions WHERE kind=? AND ts=? LIMIT 1",
            new String[]{kind,String.valueOf(ts)});
        Session ss=cur.moveToFirst()?readSession(cur,kind):null;
        cur.close(); return ss;
    }
    /** True if a session with this start time already exists (either kind).
     *  Restore dedupe should use this / rely on addSession's guard instead
     *  of building a set from the capped sessions(kind) list. */
    public synchronized boolean hasSessionAt(long ts){
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT 1 FROM sessions WHERE ts=? LIMIT 1",
            new String[]{String.valueOf(ts)});
        boolean found=cur.moveToFirst(); cur.close(); return found;
    }
    /** @return true if a row was updated. Effort is clamped to 1..10;
     *  NaN/negative GPS distance is ignored rather than stored. */
    public synchronized boolean updateSession(long id,String notes,int effort,String photoUri,String route,double gpsM){
        if(id<=0) return false;
        ContentValues v=new ContentValues();
        if(notes!=null) v.put("notes",notes);
        if(effort>0) v.put("effort",Math.min(10,effort));
        if(photoUri!=null) v.put("photo_uri",photoUri);
        if(route!=null) v.put("route",route);
        if(gpsM>0&&!Double.isNaN(gpsM)) v.put("gps_distance_m",gpsM);
        if(v.size()==0) return sessionById(id)!=null;
        return getWritableDatabase().update("sessions",v,"id=?",
                new String[]{String.valueOf(id)})>0;
    }
    /** Fix duration/distance. Rejects 0/negative duration (same guard as
     *  addSession) and negative/NaN distance. @return true if updated. */
    public synchronized boolean fixSession(long id,int durationSec,double distanceM){
        if(id<=0||durationSec<=0||Double.isNaN(distanceM)||distanceM<0) return false;
        ContentValues v=new ContentValues();
        v.put("duration_sec",durationSec); v.put("distance_m",distanceM);
        return getWritableDatabase().update("sessions",v,"id=?",
                new String[]{String.valueOf(id)})>0;
    }
    public synchronized boolean deleteSession(long id){
        if(id<=0) return false;
        return getWritableDatabase().delete("sessions","id=?",
                new String[]{String.valueOf(id)})>0;
    }
    public static class WeightEntry{
        public long id,ts; public double kg;
        public WeightEntry(long id,long ts,double kg){this.id=id;this.ts=ts;this.kg=kg;}
    }
    static boolean validKg(double kg){
        return !Double.isNaN(kg)&&kg>20&&kg<300;
    }
    /** @return row id, or -1 if kg is outside the sane 20..300 range. */
    public synchronized long addWeight(double kg){
        return addWeightAt(System.currentTimeMillis(),kg);
    }
    /** Insert a weight entry at an explicit time (backup restore).
     *  Validates ts/kg at the storage layer so a corrupt backup cannot
     *  insert 0 kg / negative-time rows. @return row id or -1. */
    public synchronized long addWeightAt(long ts,double kg){
        if(ts<=0||!validKg(kg)) return -1;
        ContentValues v=new ContentValues();
        v.put("ts",ts); v.put("kg",kg);
        return getWritableDatabase().insert("weight_log",null,v);
    }
    /** Weight entries with row ids, oldest first. UI edit/delete should
     *  use these ids (weightLog()'s double[] pairs carry no identity). */
    public synchronized List<WeightEntry> weightEntries(){
        List<WeightEntry> out=new ArrayList<>();
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT id,ts,kg FROM weight_log ORDER BY ts ASC,id ASC",null);
        while(cur.moveToNext())
            out.add(new WeightEntry(cur.getLong(0),cur.getLong(1),cur.getDouble(2)));
        cur.close(); return out;
    }
    public synchronized WeightEntry weightEntryById(long id){
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT id,ts,kg FROM weight_log WHERE id=?",
            new String[]{String.valueOf(id)});
        WeightEntry w=cur.moveToFirst()
            ?new WeightEntry(cur.getLong(0),cur.getLong(1),cur.getDouble(2)):null;
        cur.close(); return w;
    }
    /** Edit one entry's kg (and optionally its time; ts&lt;=0 keeps the
     *  existing time). @return true if a row was updated. After editing
     *  the latest entry the UI should also refresh Prefs weight. */
    public synchronized boolean updateWeight(long id,long ts,double kg){
        if(id<=0||!validKg(kg)) return false;
        ContentValues v=new ContentValues();
        v.put("kg",kg);
        if(ts>0) v.put("ts",ts);
        return getWritableDatabase().update("weight_log",v,"id=?",
                new String[]{String.valueOf(id)})>0;
    }
    public synchronized boolean updateWeight(long id,double kg){
        return updateWeight(id,0,kg);
    }
    /** Edit by timestamp, for UI rows built from weightLog() pairs. If
     *  several entries share the ts only the first is edited; prefer the
     *  id-based overload with weightEntries(). */
    public synchronized boolean updateWeightAt(long ts,double kg){
        if(ts<=0||!validKg(kg)) return false;
        for(WeightEntry w:weightEntries())
            if(w.ts==ts) return updateWeight(w.id,kg);
        return false;
    }
    public synchronized boolean deleteWeight(long id){
        if(id<=0) return false;
        return getWritableDatabase().delete("weight_log","id=?",
                new String[]{String.valueOf(id)})>0;
    }
    /** Delete by timestamp (weightLog() rows). Deletes ONE entry — the
     *  first with that ts — never every entry sharing it. */
    public synchronized boolean deleteWeightAt(long ts){
        if(ts<=0) return false;
        for(WeightEntry w:weightEntries())
            if(w.ts==ts) return deleteWeight(w.id);
        return false;
    }
    /** Most recent logged kg, or 0 if the log is empty. */
    public synchronized double latestWeightKg(){
        List<WeightEntry> all=weightEntries();
        return all.isEmpty()?0:all.get(all.size()-1).kg;
    }
    public synchronized List<double[]> weightLog(){
        List<double[]> out=new ArrayList<>();
        Cursor cur=getReadableDatabase().rawQuery("SELECT ts,kg FROM weight_log ORDER BY ts ASC",null);
        while(cur.moveToNext()) out.add(new double[]{cur.getLong(0),cur.getDouble(1)});
        cur.close(); return out;
    }
    /** Merge a restored weight log ([ts,kg] pairs, as weightLog() returns).
     *  Entries whose timestamp already exists are skipped, so restoring the
     *  same backup twice does not duplicate. Returns rows inserted.
     *  MainActivity.applyRestore must call this with the backup "weights"
     *  array — previously weights were exported but never restored. */
    public synchronized int restoreWeightLog(List<double[]> entries){
        if(entries==null) return 0;
        Set<Long> existing=new HashSet<>();
        for(double[] w:weightLog()) existing.add((long)w[0]);
        int inserted=0;
        for(double[] e:entries){
            if(e==null||e.length<2) continue;
            long ts=(long)e[0]; double kg=e[1];
            if(ts<=0||kg<=20||kg>=300||existing.contains(ts)) continue;
            addWeightAt(ts,kg); existing.add(ts); inserted++;
        }
        return inserted;
    }

    private Session readSession(Cursor cur,String kindFallback){
        // id,ts,duration_sec,steps,distance_m,notes,effort,photo_uri,route,gps_distance_m,kind
        Session ss=new Session(); ss.id=cur.getLong(0); ss.ts=cur.getLong(1);
        ss.durationSec=cur.getInt(2); ss.steps=cur.getInt(3); ss.distanceM=cur.getDouble(4);
        ss.notes=cur.getString(5); ss.effort=cur.getInt(6); ss.photoUri=cur.getString(7);
        ss.route=cur.getString(8); ss.gpsDistanceM=cur.getDouble(9);
        ss.kind=cur.getColumnCount()>10&&cur.getString(10)!=null?cur.getString(10):kindFallback;
        return ss;
    }
    private static final String SESSION_COLS=
        "id,ts,duration_sec,steps,distance_m,notes,effort,photo_uri,route,gps_distance_m,kind";

    /** Recent sessions of one kind, capped at 200 for UI lists. Do NOT use
     *  for backup/export — use allSessions()/sessionsAll(kind). */
    public synchronized List<Session> sessions(String kind){
        return sessions(kind,200);
    }
    /** limit<=0 means no cap. */
    public synchronized List<Session> sessions(String kind,int limit){
        List<Session> out=new ArrayList<>();
        String sql="SELECT "+SESSION_COLS+" FROM sessions WHERE kind=? ORDER BY ts DESC"
            +(limit>0?" LIMIT "+limit:"");
        Cursor cur=getReadableDatabase().rawQuery(sql,new String[]{kind});
        while(cur.moveToNext()) out.add(readSession(cur,kind));
        cur.close(); return out;
    }
    /** ALL sessions of one kind, uncapped (backup/export/restore-dedupe). */
    public synchronized List<Session> sessionsAll(String kind){
        return sessions(kind,0);
    }
    /** ALL sessions of every kind, uncapped, newest first. Backup and run
     *  export must use this instead of sessions("run")+sessions("walk"),
     *  which silently dropped everything past 200 per kind. */
    public synchronized List<Session> allSessions(){
        List<Session> out=new ArrayList<>();
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT "+SESSION_COLS+" FROM sessions ORDER BY ts DESC",null);
        while(cur.moveToNext()) out.add(readSession(cur,null));
        cur.close(); return out;
    }
    public synchronized Session sessionById(long id){
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT "+SESSION_COLS+" FROM sessions WHERE id=?",
            new String[]{String.valueOf(id)});
        Session ss=cur.moveToFirst()?readSession(cur,null):null;
        cur.close(); return ss;
    }
    public synchronized void addNotif(String title,String body){
        ContentValues v=new ContentValues();
        v.put("ts",System.currentTimeMillis()); v.put("title",title); v.put("body",body); v.put("seen",0);
        getWritableDatabase().insert("notifs",null,v);
    }
    public synchronized List<Notif> notifs(){
        List<Notif> out=new ArrayList<>();
        Cursor cur=getReadableDatabase().rawQuery("SELECT id,ts,title,body,seen FROM notifs ORDER BY ts DESC LIMIT 100",null);
        while(cur.moveToNext()){ Notif n=new Notif(); n.id=cur.getLong(0); n.ts=cur.getLong(1);
            n.title=cur.getString(2); n.body=cur.getString(3); n.seen=cur.getInt(4)==1; out.add(n); }
        cur.close(); return out;
    }
    public synchronized int unseenCount(){
        Cursor cur=getReadableDatabase().rawQuery("SELECT COUNT(*) FROM notifs WHERE seen=0",null);
        int c=cur.moveToFirst()?cur.getInt(0):0; cur.close(); return c;
    }
    public synchronized void markSeen(long id){
        ContentValues v=new ContentValues(); v.put("seen",1);
        getWritableDatabase().update("notifs",v,"id=?",new String[]{String.valueOf(id)});
    }
    public synchronized void markAllSeen(){
        getWritableDatabase().execSQL("UPDATE notifs SET seen=1");
    }
    /** Delete one notification (user request 2026-12-30: old
     *  notifications are useless, delete option needed). */
    public synchronized void deleteNotif(long id){
        getWritableDatabase().delete("notifs","id=?",new String[]{String.valueOf(id)});
    }
    /** Delete only the already-read notifications; returns rows removed. */
    public synchronized int deleteReadNotifs(){
        return getWritableDatabase().delete("notifs","seen=1",null);
    }
    /** Delete every notification; returns rows removed. */
    public synchronized int deleteAllNotifs(){
        return getWritableDatabase().delete("notifs",null,null);
    }

    // ---------- water / sleep / food (v1.6) ----------
    public static class WaterEntry{ public long id,ts; public int ml;
        public WaterEntry(long i,long t,int m){id=i;ts=t;ml=m;} }
    public synchronized long addWater(int ml){
        if(ml<=0||ml>5000) return -1;
        ContentValues v=new ContentValues();
        v.put("ts",System.currentTimeMillis()); v.put("ml",ml);
        return getWritableDatabase().insert("water_log",null,v);
    }
    public synchronized long addWaterAt(long ts,int ml){
        if(ts<=0||ml<=0||ml>5000) return -1;
        ContentValues v=new ContentValues(); v.put("ts",ts); v.put("ml",ml);
        return getWritableDatabase().insert("water_log",null,v);
    }
    public synchronized List<WaterEntry> waterEntries(){
        List<WaterEntry> out=new ArrayList<>();
        Cursor c=getReadableDatabase().rawQuery("SELECT id,ts,ml FROM water_log ORDER BY ts ASC,id ASC",null);
        while(c.moveToNext()) out.add(new WaterEntry(c.getLong(0),c.getLong(1),c.getInt(2)));
        c.close(); return out;
    }
    public synchronized int waterMlOn(String date){
        int total=0;
        for(WaterEntry w:waterEntries()) if(fmt(new Date(w.ts)).equals(date)) total+=w.ml;
        return total;
    }
    /** Undo: remove today's most recent water entry. @return ml removed, 0 if none. */
    public synchronized int undoLastWaterToday(){
        List<WaterEntry> all=waterEntries();
        for(int i=all.size()-1;i>=0;i--){
            WaterEntry w=all.get(i);
            if(fmt(new Date(w.ts)).equals(today())){
                getWritableDatabase().delete("water_log","id=?",new String[]{String.valueOf(w.id)});
                return w.ml;
            }
        }
        return 0;
    }
    public synchronized boolean deleteWater(long id){
        return id>0&&getWritableDatabase().delete("water_log","id=?",
            new String[]{String.valueOf(id)})>0;
    }

    public static class SleepEntry{ public String date; public long bedTs,wakeTs;
        public SleepEntry(String d,long b,long w){date=d;bedTs=b;wakeTs=w;}
        public int minutes(){ return (int)Math.max(0,(wakeTs-bedTs)/60000L); } }
    /** One sleep record per wake-up date; saving again replaces it. */
    public synchronized boolean saveSleep(String date,long bedTs,long wakeTs){
        if(date==null||date.isEmpty()||bedTs<=0||wakeTs<=bedTs) return false;
        if(wakeTs-bedTs>24L*3600*1000) return false;
        ContentValues v=new ContentValues();
        v.put("date",date); v.put("bed_ts",bedTs); v.put("wake_ts",wakeTs);
        return getWritableDatabase().replace("sleep_log",null,v)>0;
    }
    public synchronized List<SleepEntry> sleepEntries(){
        List<SleepEntry> out=new ArrayList<>();
        Cursor c=getReadableDatabase().rawQuery(
            "SELECT date,bed_ts,wake_ts FROM sleep_log ORDER BY date ASC",null);
        while(c.moveToNext()) out.add(new SleepEntry(c.getString(0),c.getLong(1),c.getLong(2)));
        c.close(); return out;
    }
    public synchronized SleepEntry sleepOn(String date){
        for(SleepEntry e:sleepEntries()) if(e.date.equals(date)) return e;
        return null;
    }
    public synchronized boolean deleteSleep(String date){
        return date!=null&&getWritableDatabase().delete("sleep_log","date=?",
            new String[]{date})>0;
    }

    public static class FoodEntry{ public long id,ts; public String nameBn,nameEn,serving;
        public double qty,kcalPer;
        public FoodEntry(long i,long t,String b,String e,String s,double q,double k){
            id=i;ts=t;nameBn=b;nameEn=e;serving=s;qty=q;kcalPer=k;}
        public double kcal(){ return qty*kcalPer; } }
    public synchronized long addFoodAt(long ts,String bn,String en,String serving,
                                       double qty,double kcalPer){
        if(ts<=0||qty<=0||qty>100||kcalPer<0||kcalPer>10000) return -1;
        if((bn==null||bn.isEmpty())&&(en==null||en.isEmpty())) return -1;
        ContentValues v=new ContentValues();
        v.put("ts",ts); v.put("name_bn",bn==null?"":bn); v.put("name_en",en==null?"":en);
        v.put("serving",serving==null?"":serving); v.put("qty",qty); v.put("kcal_per",kcalPer);
        return getWritableDatabase().insert("food_log",null,v);
    }
    public synchronized List<FoodEntry> foodEntries(){
        List<FoodEntry> out=new ArrayList<>();
        Cursor c=getReadableDatabase().rawQuery(
            "SELECT id,ts,name_bn,name_en,serving,qty,kcal_per FROM food_log ORDER BY ts ASC,id ASC",null);
        while(c.moveToNext()) out.add(new FoodEntry(c.getLong(0),c.getLong(1),
            c.getString(2),c.getString(3),c.getString(4),c.getDouble(5),c.getDouble(6)));
        c.close(); return out;
    }
    public synchronized List<FoodEntry> foodOn(String date){
        List<FoodEntry> out=new ArrayList<>();
        for(FoodEntry f:foodEntries()) if(fmt(new Date(f.ts)).equals(date)) out.add(f);
        return out;
    }
    public synchronized double foodKcalOn(String date){
        double t=0; for(FoodEntry f:foodOn(date)) t+=f.kcal(); return t;
    }
    public synchronized boolean updateFoodQty(long id,double qty){
        if(id<=0||qty<=0||qty>100) return false;
        ContentValues v=new ContentValues(); v.put("qty",qty);
        return getWritableDatabase().update("food_log",v,"id=?",
            new String[]{String.valueOf(id)})>0;
    }
    public synchronized boolean deleteFood(long id){
        return id>0&&getWritableDatabase().delete("food_log","id=?",
            new String[]{String.valueOf(id)})>0;
    }
    public static class CustomFood{ public long id; public String name,serving; public double kcal;
        public CustomFood(long i,String n,String s,double k){id=i;name=n;serving=s;kcal=k;} }
    public synchronized long addCustomFood(String name,String serving,double kcal){
        if(name==null||name.trim().isEmpty()||kcal<0||kcal>10000) return -1;
        ContentValues v=new ContentValues();
        v.put("name",name.trim()); v.put("serving",serving==null?"":serving.trim());
        v.put("kcal",kcal);
        return getWritableDatabase().insert("custom_foods",null,v);
    }
    public synchronized List<CustomFood> customFoods(){
        List<CustomFood> out=new ArrayList<>();
        Cursor c=getReadableDatabase().rawQuery(
            "SELECT id,name,serving,kcal FROM custom_foods ORDER BY name ASC",null);
        while(c.moveToNext()) out.add(new CustomFood(c.getLong(0),c.getString(1),
            c.getString(2),c.getDouble(3)));
        c.close(); return out;
    }
    public synchronized boolean deleteCustomFood(long id){
        return id>0&&getWritableDatabase().delete("custom_foods","id=?",
            new String[]{String.valueOf(id)})>0;
    }
}
