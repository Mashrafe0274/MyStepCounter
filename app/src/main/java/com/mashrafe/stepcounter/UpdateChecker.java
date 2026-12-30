package com.mashrafe.stepcounter;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Update check via GitHub Releases.
 * TODO(Mashrafe): set these to your GitHub username and repo name, e.g.
 * GITHUB_OWNER = "your-username"; GITHUB_REPO = "my-step-counter";
 * Until then the app honestly says the update source is not set up yet.
 * Internet is used ONLY here (checking/downloading updates). Step counting
 * and all user data stay fully offline on the phone.
 */
public class UpdateChecker {
    public static final String GITHUB_OWNER="OWNER";
    public static final String GITHUB_REPO="REPO";
    public static final String CURRENT_VERSION="1.0";

    public static boolean configured(){
        return !"OWNER".equals(GITHUB_OWNER) && !"REPO".equals(GITHUB_REPO);
    }

    public interface Callback{ void done(boolean ok,String latestTag,String url,String error); }

    public static void check(Context ctx,Callback cb){
        if(!configured()){ cb.done(false,null,null,"not_configured"); return; }
        new Thread(()->{
            try{
                URL u=new URL("https://api.github.com/repos/"+GITHUB_OWNER+"/"+GITHUB_REPO+"/releases/latest");
                HttpURLConnection con=(HttpURLConnection)u.openConnection();
                con.setConnectTimeout(10000); con.setReadTimeout(10000);
                con.setRequestProperty("Accept","application/vnd.github+json");
                con.setRequestProperty("User-Agent","MyStepCounter/"+CURRENT_VERSION);
                int code=con.getResponseCode();
                if(code!=200){ cb.done(false,null,null,"HTTP "+code); return; }
                BufferedReader br=new BufferedReader(new InputStreamReader(con.getInputStream(),"UTF-8"));
                StringBuilder sb=new StringBuilder(); String line;
                while((line=br.readLine())!=null) sb.append(line);
                JSONObject o=new JSONObject(sb.toString());
                String tag=o.optString("tag_name","");
                String url=o.optString("html_url","");
                Prefs.sp(ctx).edit()
                        .putLong("update_last_check",System.currentTimeMillis())
                        .putString("update_latest",tag)
                        .putString("update_url",url).apply();
                cb.done(true,tag,url,null);
            }catch(Exception e){
                cb.done(false,null,null,e.getMessage());
            }
        }).start();
    }

    /** true if latest tag (e.g. v1.1) is newer than current 1.0 */
    public static boolean isNewer(String tag){
        if(tag==null||tag.isEmpty()) return false;
        String t=tag.startsWith("v")||tag.startsWith("V")?tag.substring(1):tag;
        String[] a=t.split("\\."), b=CURRENT_VERSION.split("\\.");
        for(int i=0;i<Math.max(a.length,b.length);i++){
            int x=i<a.length?parse(a[i]):0, y=i<b.length?parse(b[i]):0;
            if(x!=y) return x>y;
        }
        return false;
    }
    private static int parse(String s){
        try{ return Integer.parseInt(s.replaceAll("[^0-9]","")); }catch(Exception e){ return 0; }
    }
}
