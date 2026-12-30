package com.mashrafe.stepcounter;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * Weather via Open-Meteo (no API key). Fetched only when the user opens
 * Home/Run screen and internet is available. Last result is cached with
 * its time; offline shows the cached value + time, never fake data.
 * Only coordinates/city are sent to Open-Meteo for the forecast.
 */
public class Weather {
    public interface Callback{ void done(boolean ok,String error); }

    private static String get(String url) throws Exception{
        HttpURLConnection con=(HttpURLConnection)new URL(url).openConnection();
        con.setConnectTimeout(10000); con.setReadTimeout(10000);
        con.setRequestProperty("User-Agent","MyStepCounter/1.0");
        if(con.getResponseCode()!=200) throw new Exception("HTTP "+con.getResponseCode());
        BufferedReader br=new BufferedReader(new InputStreamReader(con.getInputStream(),"UTF-8"));
        StringBuilder sb=new StringBuilder(); String line;
        while((line=br.readLine())!=null) sb.append(line);
        return sb.toString();
    }

    public static void fetch(Context ctx,double lat,double lon,String place,Callback cb){
        new Thread(()->{
            try{
                String url="https://api.open-meteo.com/v1/forecast?latitude="+lat+"&longitude="+lon
                        +"&current=temperature_2m,weather_code"
                        +"&hourly=precipitation_probability&forecast_days=1&timezone=auto";
                JSONObject o=new JSONObject(get(url));
                JSONObject cur=o.getJSONObject("current");
                double temp=cur.getDouble("temperature_2m");
                int code=cur.getInt("weather_code");
                int rain=-1;
                try{
                    JSONArray probs=o.getJSONObject("hourly").getJSONArray("precipitation_probability");
                    int hour=java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
                    if(hour<probs.length()&&!probs.isNull(hour)) rain=probs.getInt(hour);
                }catch(Exception ignored){}
                Prefs.sp(ctx).edit()
                        .putFloat("wx_temp",(float)temp)
                        .putInt("wx_code",code)
                        .putInt("wx_rain",rain)
                        .putString("wx_place",place==null?"":place)
                        .putLong("wx_time",System.currentTimeMillis())
                        .apply();
                cb.done(true,null);
            }catch(Exception e){ cb.done(false,e.getMessage()); }
        }).start();
    }

    public static void geocodeCity(Context ctx,String city,Callback cb){
        new Thread(()->{
            try{
                String url="https://geocoding-api.open-meteo.com/v1/search?name="
                        +URLEncoder.encode(city,"UTF-8")+"&count=1&language=en&format=json";
                JSONObject o=new JSONObject(get(url));
                JSONArray results=o.optJSONArray("results");
                if(results==null||results.length()==0){ cb.done(false,"not_found"); return; }
                JSONObject r=results.getJSONObject(0);
                double lat=r.getDouble("latitude"), lon=r.getDouble("longitude");
                String name=r.optString("name",city);
                Prefs.sp(ctx).edit()
                        .putFloat("wx_lat",(float)lat).putFloat("wx_lon",(float)lon)
                        .putString("wx_city",name).apply();
                fetch(ctx,lat,lon,name,cb);
            }catch(Exception e){ cb.done(false,e.getMessage()); }
        }).start();
    }

    public static String conditionBn(int code){
        if(code==0) return "☀️ পরিষ্কার আকাশ";
        if(code<=2) return "🌤️ হালকা মেঘ";
        if(code==3) return "☁️ মেঘলা";
        if(code==45||code==48) return "🌫️ কুয়াশা";
        if(code>=51&&code<=57) return "🌦️ গুঁড়ি গুঁড়ি বৃষ্টি";
        if(code>=61&&code<=67) return "🌧️ বৃষ্টি";
        if(code>=71&&code<=77) return "🌨️ তুষার";
        if(code>=80&&code<=82) return "🌧️ ভারী বৃষ্টি";
        if(code>=95) return "⛈️ বজ্রঝড়";
        return "🌡️ আবহাওয়া";
    }
    public static String conditionEn(int code){
        if(code==0) return "☀️ Clear sky";
        if(code<=2) return "🌤️ Partly cloudy";
        if(code==3) return "☁️ Overcast";
        if(code==45||code==48) return "🌫️ Fog";
        if(code>=51&&code<=57) return "🌦️ Drizzle";
        if(code>=61&&code<=67) return "🌧️ Rain";
        if(code>=71&&code<=77) return "🌨️ Snow";
        if(code>=80&&code<=82) return "🌧️ Heavy rain";
        if(code>=95) return "⛈️ Thunderstorm";
        return "🌡️ Weather";
    }
}
