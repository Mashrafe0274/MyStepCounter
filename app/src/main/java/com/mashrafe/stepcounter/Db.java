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
    public static final String BADGE_FIRST_GOAL="first_goal";
    public static final String BADGE_DAY_20K="day_20k";
    public static final String BADGE_TOTAL_100K="total_100k";
    public static final String BADGE_TOTAL_1M="total_1m";
    public static final String BADGE_STREAK_7="streak_7";
    public static final String BADGE_STREAK_30="streak_30";

    private static Db inst;
    public static synchronized Db get(Context c){
        if(inst==null) inst=new Db(c.getApplicationContext());
        return inst;
    }
    private Db(Context c){ super(c,"steps.db",null,4); }

    @Override public void onCreate(SQLiteDatabase db){
        db.execSQL("CREATE TABLE days(date TEXT PRIMARY KEY, steps INTEGER, walk INTEGER, run INTEGER, active INTEGER, goal INTEGER, goal_met INTEGER, active_sec REAL)");
        db.execSQL("CREATE TABLE hours(date TEXT, hour INTEGER, steps INTEGER, PRIMARY KEY(date,hour))");
        db.execSQL("CREATE TABLE notifs(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, title TEXT, body TEXT, seen INTEGER)");
        db.execSQL("CREATE TABLE sessions(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, ts INTEGER, duration_sec INTEGER, steps INTEGER, distance_m REAL, notes TEXT, effort INTEGER, photo_uri TEXT, route TEXT, gps_distance_m REAL)");
        db.execSQL("CREATE TABLE weight_log(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER, kg REAL)");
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
    }
    @Override public void onOpen(SQLiteDatabase db){
        super.onOpen(db);
        // Guard against a partially-applied upgrade: columns are cheap to
        // re-check and every read below assumes they exist.
        ensureDayColumns(db);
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
    public static String fmt(Date d){ return new SimpleDateFormat("yyyy-MM-dd",Locale.US).format(d); }
    public static String offsetDay(int off){
        Calendar c=Calendar.getInstance(); c.add(Calendar.DAY_OF_YEAR,off); return fmt(c.getTime());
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
        List<Day> out=new ArrayList<>();
        for(int i=n-1;i>=0;i--) out.add(day(offsetDay(-i)));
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
    public synchronized long averageStepsLastDays(int n){
        if(n<=0) return 0;
        String first=firstRecordedDate();
        if(first==null) return 0;
        String windowStart=offsetDay(-(n-1));
        String start=first.compareTo(windowStart)>0?first:windowStart;
        Calendar cs=parseDay(start), ct=parseDay(today());
        if(cs==null||ct==null) return 0;
        long days=(ct.getTimeInMillis()-cs.getTimeInMillis())/86400000L+1;
        if(days<=0) days=1;
        Cursor cur=getReadableDatabase().rawQuery(
            "SELECT COALESCE(SUM(steps),0) FROM days WHERE date>=? AND date<=?",
            new String[]{start,today()});
        long sum=cur.moveToFirst()?cur.getLong(0):0; cur.close();
        return sum/days;
    }
    /** Average steps/day since the first recorded day (inclusive). */
    public synchronized long averageStepsSinceFirstRecorded(){
        String first=firstRecordedDate();
        if(first==null) return 0;
        Calendar cs=parseDay(first), ct=parseDay(today());
        if(cs==null||ct==null) return 0;
        long days=(ct.getTimeInMillis()-cs.getTimeInMillis())/86400000L+1;
        if(days<=0) days=1;
        return totalSteps()/days;
    }

    public synchronized int streak(int goal){
        int s=0;
        // today counts if goal met; otherwise start from yesterday
        int start = day(today()).metGoal(goal) ? 0 : 1;
        for(int i=start;i<3650;i++){
            if(day(offsetDay(-i)).metGoal(goal)) s++; else break;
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

    /** Badge ids currently earned, using per-day goal snapshots for
     *  first_goal/streaks. StepService diffs this against the notified set
     *  to fire the earned notification; MainActivity.badges() should mirror
     *  these definitions (first_goal = any day met its own goal, not
     *  bestSteps vs today's goal). */
    public synchronized Set<String> earnedBadgeIds(int currentGoal){
        Set<String> out=new HashSet<>();
        long total=totalSteps();
        Day best=bestDay();
        int bestSteps=best==null?0:best.steps;
        boolean anyGoal=false;
        for(Day d:allDaysDesc()) if(d.metGoal(currentGoal)){ anyGoal=true; break; }
        if(anyGoal) out.add(BADGE_FIRST_GOAL);
        if(bestSteps>=20000) out.add(BADGE_DAY_20K);
        if(total>=100000) out.add(BADGE_TOTAL_100K);
        if(total>=1000000) out.add(BADGE_TOTAL_1M);
        int bs=Math.max(streak(currentGoal),bestStreak(currentGoal));
        if(bs>=7) out.add(BADGE_STREAK_7);
        if(bs>=30) out.add(BADGE_STREAK_30);
        return out;
    }

    public synchronized void putDay(Day d,int[] hours){
        // Restore/merge: keep an existing goal snapshot/latch if the incoming
        // day carries none (old backups), and never un-latch goalMet.
        Day existing=day(d.date);
        if(d.goal<=0) d.goal=existing.goal;
        if(existing.goalMet) d.goalMet=true;
        if(d.goal>0 && d.steps>=d.goal) d.goalMet=true;
        if(d.activeSec<=0 && d.activeMin>0) d.activeSec=d.activeMin*60.0;
        writeDay(getWritableDatabase(),d);
        if(hours!=null) for(int h=0;h<24&&h<hours.length;h++){
            ContentValues hv=new ContentValues();
            hv.put("date",d.date); hv.put("hour",h); hv.put("steps",hours[h]);
            getWritableDatabase().insertWithOnConflict("hours",null,hv,SQLiteDatabase.CONFLICT_REPLACE);
        }
    }
    public static class Session{
        public long id,ts; public String kind,notes,photoUri,route; public int durationSec,steps,effort; public double distanceM,gpsDistanceM;
    }
    public synchronized long addSession(String kind,long ts,int durationSec,int steps,double distanceM){
        ContentValues v=new ContentValues();
        v.put("kind",kind); v.put("ts",ts); v.put("duration_sec",durationSec);
        v.put("steps",steps); v.put("distance_m",distanceM);
        return getWritableDatabase().insert("sessions",null,v);
    }
    public synchronized void updateSession(long id,String notes,int effort,String photoUri,String route,double gpsM){
        ContentValues v=new ContentValues();
        if(notes!=null) v.put("notes",notes);
        if(effort>0) v.put("effort",effort);
        if(photoUri!=null) v.put("photo_uri",photoUri);
        if(route!=null) v.put("route",route);
        if(gpsM>0) v.put("gps_distance_m",gpsM);
        getWritableDatabase().update("sessions",v,"id=?",new String[]{String.valueOf(id)});
    }
    public synchronized void fixSession(long id,int durationSec,double distanceM){
        ContentValues v=new ContentValues();
        v.put("duration_sec",durationSec); v.put("distance_m",distanceM);
        getWritableDatabase().update("sessions",v,"id=?",new String[]{String.valueOf(id)});
    }
    public synchronized void deleteSession(long id){
        getWritableDatabase().delete("sessions","id=?",new String[]{String.valueOf(id)});
    }
    public synchronized void addWeight(double kg){
        addWeightAt(System.currentTimeMillis(),kg);
    }
    /** Insert a weight entry at an explicit time (backup restore). */
    public synchronized long addWeightAt(long ts,double kg){
        ContentValues v=new ContentValues();
        v.put("ts",ts); v.put("kg",kg);
        return getWritableDatabase().insert("weight_log",null,v);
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
    public synchronized void markAllSeen(){
        getWritableDatabase().execSQL("UPDATE notifs SET seen=1");
    }
}
