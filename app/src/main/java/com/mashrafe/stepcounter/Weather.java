package com.mashrafe.stepcounter;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Weather via Open-Meteo (no API key). Last result is cached with its
 * time; offline shows the cached value + time, never fake data.
 * Only coordinates/city are sent to Open-Meteo for the forecast.
 *
 * Fetching is opt-in: nothing here runs on construction/class load, and
 * fetch() refuses to touch the network until the user has enabled
 * weather (chosen a city, or the UI called setEnabled(true) when the
 * user taps Location/Refresh). The UI must call fetch()/fetchIfStale()
 * only when the weather card/screen is opened or the user asks — never
 * from Application/Activity onCreate.
 */
public class Weather {
    public interface Callback{ void done(boolean ok,String error); }

    /** Cache is fresh enough for fetchIfStale() for this long. */
    public static final long STALE_MS=30*60_000L;
    /** Minimum gap between automatic (fetchIfStale) attempts, so a
     *  failing fetch is not retried on every screen render. */
    public static final long AUTO_RETRY_MS=5*60_000L;
    /** Coordinates farther than this from the stored city's coordinates
     *  mean the stored city name no longer describes the location. */
    private static final double CITY_MATCH_KM=10.0;

    // ---- opt-in state -------------------------------------------------
    /**
     * True once the user has opted in to weather. Installs from before
     * this flag existed count as opted in if they already configured a
     * city or have stored coordinates (they chose weather back then).
     */
    public static boolean isEnabled(Context ctx){
        android.content.SharedPreferences sp=Prefs.sp(ctx);
        if(sp.contains("wx_enabled")) return sp.getBoolean("wx_enabled",false);
        return !sp.getString("wx_city","").isEmpty()
                || sp.getFloat("wx_lat",0)!=0 || sp.getFloat("wx_lon",0)!=0;
    }
    /** Call when the user explicitly enables weather (Location/Refresh
     *  tap, weather toggle). Choosing a city enables it automatically. */
    public static void setEnabled(Context ctx,boolean on){
        Prefs.sp(ctx).edit().putBoolean("wx_enabled",on).apply();
    }

    private static String get(String url) throws Exception{
        HttpURLConnection con=(HttpURLConnection)new URL(url).openConnection();
        con.setConnectTimeout(10000); con.setReadTimeout(10000);
        con.setRequestProperty("User-Agent","MyStepCounter/1.0");
        try{
            if(con.getResponseCode()!=200) throw new Exception("HTTP "+con.getResponseCode());
            BufferedReader br=new BufferedReader(
                    new InputStreamReader(con.getInputStream(),"UTF-8"));
            StringBuilder sb=new StringBuilder(); String line;
            while((line=br.readLine())!=null) sb.append(line);
            br.close();
            return sb.toString();
        }finally{ con.disconnect(); }
    }

    // In-flight de-duplication: repeated fetch() calls (e.g. a screen
    // re-rendering every second) join the running request instead of
    // starting parallel ones. All joined callbacks are notified.
    private static boolean inFlight=false;
    private static double inFlightLat,inFlightLon;
    private static final List<Callback> waiting=new ArrayList<>();
    // A fetch for different coordinates (user just changed city) must
    // not join the running request — it runs right after it instead,
    // so the new city's data/coords are never overwritten by the old.
    private static boolean hasPending=false;
    private static double pendingLat,pendingLon;
    private static String pendingPlace;
    private static final List<Callback> pendingWaiting=new ArrayList<>();
    private static long lastAutoAttemptAt=0;

    /**
     * Explicit fetch (user tapped Refresh/Location, or just chose a
     * city). No network at all if weather was never enabled.
     * Callback runs on a background thread.
     */
    public static void fetch(Context ctx,double lat,double lon,String place,Callback cb){
        final Context app=ctx.getApplicationContext();
        if(!isEnabled(app)){ if(cb!=null) cb.done(false,"weather_disabled"); return; }
        if((lat==0&&lon==0)||lat<-90||lat>90||lon<-180||lon>180){
            if(cb!=null) cb.done(false,"no_location"); return;
        }
        synchronized(Weather.class){
            if(inFlight){
                if(Math.abs(lat-inFlightLat)<0.001
                        &&Math.abs(lon-inFlightLon)<0.001){
                    if(cb!=null) waiting.add(cb);
                }else{
                    hasPending=true; pendingLat=lat; pendingLon=lon;
                    pendingPlace=place;
                    if(cb!=null) pendingWaiting.add(cb);
                }
                return;
            }
            inFlight=true; inFlightLat=lat; inFlightLon=lon;
            if(cb!=null) waiting.add(cb);
        }
        new Thread(()->{
            boolean ok=false; String error=null;
            try{
                String url="https://api.open-meteo.com/v1/forecast?latitude="
                        +String.format(Locale.US,"%.6f",lat)
                        +"&longitude="+String.format(Locale.US,"%.6f",lon)
                        +"&current=temperature_2m,weather_code"
                        +"&hourly=precipitation_probability&forecast_days=1&timezone=auto";
                JSONObject o=new JSONObject(get(url));
                JSONObject cur=o.getJSONObject("current");
                double temp=cur.getDouble("temperature_2m");
                int code=cur.getInt("weather_code");
                int rain=rainChanceNow(o,cur);
                String resolvedPlace=resolvePlace(app,lat,lon,place);
                android.content.SharedPreferences.Editor ed=Prefs.sp(app).edit()
                        .putFloat("wx_temp",(float)temp)
                        .putInt("wx_code",code)
                        .putInt("wx_rain",rain)
                        .putString("wx_place",resolvedPlace)
                        .putFloat("wx_lat",(float)lat)
                        .putFloat("wx_lon",(float)lon)
                        .putLong("wx_time",System.currentTimeMillis());
                if(o.has("utc_offset_seconds"))
                    ed.putInt("wx_utc_offset",o.optInt("utc_offset_seconds"));
                if(o.has("timezone"))
                    ed.putString("wx_timezone",o.optString("timezone",""));
                ed.apply();
                ok=true;
            }catch(Exception e){ error=e.getMessage(); }
            List<Callback> cbs;
            boolean runPending; double pLat=0,pLon=0; String pPlace=null;
            List<Callback> pCbs=new ArrayList<>();
            synchronized(Weather.class){
                inFlight=false;
                cbs=new ArrayList<>(waiting);
                waiting.clear();
                runPending=hasPending; hasPending=false;
                if(runPending){
                    pLat=pendingLat; pLon=pendingLon; pPlace=pendingPlace;
                    pCbs.addAll(pendingWaiting); pendingWaiting.clear();
                }
            }
            for(Callback c:cbs) c.done(ok,error);
            if(runPending){
                final List<Callback> pc=pCbs;
                fetch(app,pLat,pLon,pPlace,(ok2,err2)->{
                    for(Callback c:pc) c.done(ok2,err2);
                });
            }
        }).start();
    }

    /**
     * Automatic fetch for when the weather card/screen is opened.
     * Starts a fetch only if weather is enabled, the cached value is
     * older than STALE_MS, and the last automatic attempt was at least
     * AUTO_RETRY_MS ago. Returns true if a fetch was started; the
     * callback is invoked only in that case (never when skipped, so
     * calling this from a render path cannot loop). Call it once when
     * the weather UI becomes visible, not on every render tick.
     */
    public static boolean fetchIfStale(Context ctx,double lat,double lon,
                                       String place,Callback cb){
        if(!isEnabled(ctx)) return false;
        long now=System.currentTimeMillis();
        long cachedAt=Prefs.sp(ctx).getLong("wx_time",0);
        synchronized(Weather.class){
            if(inFlight) return false;
            if(cachedAt>0&&now-cachedAt<STALE_MS) return false;
            if(now-lastAutoAttemptAt<AUTO_RETRY_MS) return false;
            lastAutoAttemptAt=now;
        }
        fetch(ctx,lat,lon,place,cb);
        return true;
    }

    /**
     * Rain probability (%) for the current hour AT THE WEATHER
     * LOCATION, not the phone's hour. With timezone=auto Open-Meteo
     * returns hourly times in the location's local time, so the entry
     * matching current.time's hour is the right one even when the
     * phone is in another timezone (or the user picked a far city).
     * Falls back to computing the location hour from utc_offset_seconds.
     * Returns -1 when unknown.
     */
    private static int rainChanceNow(JSONObject o,JSONObject cur){
        try{
            JSONObject hourly=o.getJSONObject("hourly");
            JSONArray probs=hourly.getJSONArray("precipitation_probability");
            JSONArray times=hourly.optJSONArray("time");
            String curTime=cur.optString("time","");
            if(times!=null&&curTime.length()>=13){
                String curHour=curTime.substring(0,13); // yyyy-MM-ddTHH
                for(int i=0;i<times.length()&&i<probs.length();i++){
                    String t=times.optString(i,"");
                    if(t.length()>=13&&t.substring(0,13).equals(curHour))
                        return probs.isNull(i)?-1:probs.getInt(i);
                }
            }
            if(o.has("utc_offset_seconds")){
                long localSec=System.currentTimeMillis()/1000L
                        +o.getInt("utc_offset_seconds");
                int hour=(int)((localSec/3600)%24);
                if(hour<0) hour+=24;
                // hourly[0] is location-local midnight today.
                if(hour<probs.length()&&!probs.isNull(hour))
                    return probs.getInt(hour);
            }
        }catch(Exception ignored){}
        return -1;
    }

    /**
     * The place name to show for these coordinates. The caller passes
     * the stored city, but GPS may have moved wx_lat/wx_lon far away
     * from that city since — then the stored name is stale and must
     * not be shown. In that case reverse-geocode the coordinates and
     * update the stored city to the new name; if that fails, show no
     * place rather than the wrong city.
     */
    private static String resolvePlace(Context ctx,double lat,double lon,String place){
        android.content.SharedPreferences sp=Prefs.sp(ctx);
        String storedCity=sp.getString("wx_city","");
        float cityLat=sp.getFloat("wx_city_lat",0), cityLon=sp.getFloat("wx_city_lon",0);
        boolean cityCoordsKnown=!(cityLat==0&&cityLon==0);
        boolean placeIsStoredCity=place!=null&&!place.isEmpty()
                &&place.equals(storedCity);
        if(place!=null&&!place.isEmpty()&&!placeIsStoredCity)
            return place; // caller gave an explicit label for these coords
        if(placeIsStoredCity&&cityCoordsKnown
                &&distanceKm(lat,lon,cityLat,cityLon)<=CITY_MATCH_KM)
            return place; // stored city really is where we are
        // No place, a stale stored city, or a legacy install whose
        // stored city has no coordinates to check against: look the
        // coordinates up instead of trusting the old name.
        String name=reverseGeocode(ctx,lat,lon);
        if(name!=null&&!name.isEmpty()){
            sp.edit().putString("wx_city",name)
                    .putFloat("wx_city_lat",(float)lat)
                    .putFloat("wx_city_lon",(float)lon).apply();
            return name;
        }
        if(placeIsStoredCity&&!cityCoordsKnown)
            return place; // cannot prove it stale; keep, retry next fetch
        return ""; // known-stale city and lookup failed: show nothing
    }

    private static String reverseGeocode(Context ctx,double lat,double lon){
        try{
            if(!Geocoder.isPresent()) return null;
            List<Address> list=new Geocoder(ctx,Locale.ENGLISH)
                    .getFromLocation(lat,lon,1);
            if(list==null||list.isEmpty()) return null;
            Address a=list.get(0);
            String name=a.getLocality();
            if(name==null||name.isEmpty()) name=a.getSubAdminArea();
            if(name==null||name.isEmpty()) name=a.getAdminArea();
            return name;
        }catch(Exception e){ return null; }
    }

    private static double distanceKm(double lat1,double lon1,double lat2,double lon2){
        double dLat=Math.toRadians(lat2-lat1), dLon=Math.toRadians(lon2-lon1);
        double a=Math.sin(dLat/2)*Math.sin(dLat/2)
                +Math.cos(Math.toRadians(lat1))*Math.cos(Math.toRadians(lat2))
                *Math.sin(dLon/2)*Math.sin(dLon/2);
        return 6371.0*2*Math.atan2(Math.sqrt(a),Math.sqrt(1-a));
    }

    /** User explicitly typed a city: this enables weather. */
    public static void geocodeCity(Context ctx,String city,Callback cb){
        final Context app=ctx.getApplicationContext();
        final String query=city==null?"":city.trim();
        if(query.isEmpty()){ if(cb!=null) cb.done(false,"not_found"); return; }
        new Thread(()->{
            try{
                String url="https://geocoding-api.open-meteo.com/v1/search?name="
                        +URLEncoder.encode(query,"UTF-8")+"&count=1&language=en&format=json";
                JSONObject o=new JSONObject(get(url));
                JSONArray results=o.optJSONArray("results");
                if(results==null||results.length()==0){
                    if(cb!=null) cb.done(false,"not_found"); return;
                }
                JSONObject r=results.getJSONObject(0);
                double lat=r.getDouble("latitude"), lon=r.getDouble("longitude");
                String name=r.optString("name",query);
                Prefs.sp(app).edit()
                        .putBoolean("wx_enabled",true)
                        .putFloat("wx_lat",(float)lat).putFloat("wx_lon",(float)lon)
                        .putFloat("wx_city_lat",(float)lat)
                        .putFloat("wx_city_lon",(float)lon)
                        .putString("wx_city",name).apply();
                fetch(app,lat,lon,name,cb);
            }catch(Exception e){ if(cb!=null) cb.done(false,e.getMessage()); }
        }).start();
    }

    // Condition text uses only long-supported emoji (no variation
    // selectors, no newer weather glyphs): the previous 🌫️/🌡️/⛈️-style
    // sequences rendered as a broken � box on some phones/fonts.
    public static String conditionBn(int code){
        if(code==0) return "☀ পরিষ্কার আকাশ";
        if(code==1||code==2) return "⛅ হালকা মেঘ";
        if(code==3) return "☁ মেঘলা";
        if(code==45||code==48) return "🌁 কুয়াশা";
        if(code>=51&&code<=57) return "💧 গুঁড়ি গুঁড়ি বৃষ্টি";
        if(code>=61&&code<=67) return "☔ বৃষ্টি";
        if(code>=71&&code<=77) return "❄ তুষার";
        if(code>=80&&code<=82) return "☔ ভারী বৃষ্টি";
        if(code==85||code==86) return "❄ তুষারঝড়";
        if(code>=95) return "⚡ বজ্রঝড়";
        return "আবহাওয়া";
    }
    public static String conditionEn(int code){
        if(code==0) return "☀ Clear sky";
        if(code==1||code==2) return "⛅ Partly cloudy";
        if(code==3) return "☁ Overcast";
        if(code==45||code==48) return "🌁 Fog";
        if(code>=51&&code<=57) return "💧 Drizzle";
        if(code>=61&&code<=67) return "☔ Rain";
        if(code>=71&&code<=77) return "❄ Snow";
        if(code>=80&&code<=82) return "☔ Heavy rain";
        if(code==85||code==86) return "❄ Snow showers";
        if(code>=95) return "⚡ Thunderstorm";
        return "Weather";
    }
}
