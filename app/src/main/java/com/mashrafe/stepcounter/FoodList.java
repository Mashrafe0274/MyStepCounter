package com.mashrafe.stepcounter;

import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Dedicated Food List page (user request 2026-12-30): all Bangladeshi
 * foods in serial order as a compact grid of small cards (thumbnail
 * emoji tile, name, calories), category filter chips, and a special
 * search on this page only — Bangla, English or scientific name.
 * Tap a card for the full details page.
 */
public class FoodList {

    static String foodEmoji(String[] f){
        String bn=f[1];
        if(bn.contains("ডিম")) return "🥚";
        if(bn.contains("আম")&&!bn.contains("আমড়া")) return "🥭";
        if(bn.contains("কলা")) return "🍌";
        if(bn.contains("আপেল")) return "🍎";
        if(bn.contains("কমলা")||bn.contains("মাল্টা")) return "🍊";
        if(bn.contains("লেবু")||bn.contains("জাম্বুরা")) return "🍋";
        if(bn.contains("আনারস")) return "🍍";
        if(bn.contains("তরমুজ")||bn.contains("বাঙ্গি")) return "🍉";
        if(bn.contains("আঙুর")) return "🍇";
        if(bn.contains("স্ট্রবেরি")) return "🍓";
        if(bn.contains("নারকেল")||bn.contains("ডাব")) return "🥥";
        if(bn.contains("চিংড়ি")) return "🦐";
        if(bn.contains("কাঁকড়া")) return "🦀";
        if(bn.contains("মুরগি")||bn.contains("চিকেন")||bn.contains("গ্রিল")) return "🍗";
        if(bn.contains("গরু")||bn.contains("ভুঁড়ি")||bn.contains("কলিজা")) return "🥩";
        if(bn.contains("চা")) return "🍵";
        if(bn.contains("কফি")) return "☕";
        if(bn.contains("দুধ")||bn.contains("লাচ্ছি")||bn.contains("ঘোল")
            ||bn.contains("বোরহানি")) return "🥛";
        if(bn.contains("বার্গার")) return "🍔";
        if(bn.contains("পিৎজা")) return "🍕";
        if(bn.contains("ফ্রেঞ্চ ফ্রাই")) return "🍟";
        if(bn.contains("কেক")||bn.contains("পেস্ট্রি")) return "🍰";
        if(bn.contains("আইসক্রিম")||bn.contains("কুলফি")) return "🍦";
        if(bn.contains("চকলেট")) return "🍫";
        if(bn.contains("মধু")) return "🍯";
        if(bn.contains("পানি")) return "💧";
        if(bn.contains("জুস")||bn.contains("শরবত")||bn.contains("স্মুদি")) return "🧃";
        if(bn.contains("ড্রিংক")) return "🥤";
        if(bn.contains("আলু")||bn.contains("চিপস")) return "🥔";
        if(bn.contains("টমেটো")) return "🍅";
        if(bn.contains("গাজর")) return "🥕";
        if(bn.contains("বেগুন")) return "🍆";
        if(bn.contains("ভুট্টা")||bn.contains("পপকর্ন")) return "🌽";
        if(bn.contains("শাক")) return "🥬";
        if(bn.contains("মাশরুম")) return "🍄";
        if(bn.contains("মরিচ")) return "🌶️";
        if(bn.contains("পেঁয়াজ")&&f[0].equals("veg")) return "🧅";
        if(bn.contains("রসুন")) return "🧄";
        if(bn.contains("বাদাম")) return "🥜";
        if(bn.contains("ভাত")||bn.contains("খিচুড়ি")||bn.contains("পোলাও")
            ||bn.contains("বিরিয়ানি")||bn.contains("তেহারি")||bn.contains("মুড়ি")
            ||bn.contains("চিড়া")) return "🍚";
        if(bn.contains("নুডলস")||bn.contains("পাস্তা")) return "🍜";
        if(bn.contains("রুটি")||bn.contains("পরোটা")||bn.contains("লুচি")
            ||bn.contains("পাউরুটি")||bn.contains("বাকরখানি")) return "🫓";
        if(bn.contains("রসগোল্লা")||bn.contains("জিলাপি")||bn.contains("চমচম")
            ||bn.contains("সন্দেশ")||bn.contains("রসমালাই")||bn.contains("গুলাব"))
            return "🍬";
        if(bn.contains("পিঠা")||bn.contains("নাড়ু")||bn.contains("মোয়া")) return "🍡";
        if(bn.contains("বিস্কুট")||bn.contains("কুকিজ")) return "🍪";
        if(bn.contains("ডোনাট")) return "🍩";
        if(bn.contains("স্যুপ")) return "🍲";
        if(bn.contains("স্যান্ডউইচ")) return "🥪";
        if(bn.contains("মোমো")) return "🥟";
        return FoodData.catEmoji(f[0]);
    }

    static void screenFoodList(MainActivity a,LinearLayout root){
        LinearLayout c=a.card(root);
        HealthFeatures.sectionTitle(a,c,a.t("🍽️ খাবারের তালিকা","🍽️ Food List"));
        c.addView(a.tv(a.t("বাংলাদেশের সব খাবার এক জায়গায় — শাক-সবজি, ফলমূল, মাছ, মাংস, স্ন্যাকস, পানীয়, জাত-প্রজাতিসহ। খাবারে চাপ দিলে পুরো বিবরণ দেখা যাবে।",
            "All Bangladeshi foods in one place — vegetables, fruits, fish, meat, snacks, drinks, with varieties. Tap a food for full details."),
            12.5f,false,a.MUTED));
        a.gap(c,8);
        EditText search=new EditText(a);
        search.setHint(a.t("🔍 খাবার খুঁজুন — প্রথম ২-৩ অক্ষর লিখলেই মিল থাকা খাবার দেখাবে",
            "🔍 Search — type the first 2-3 letters to see matching foods"));
        search.setTextColor(a.TEXT); search.setHintTextColor(a.MUTED);
        search.setTextSize(a.ts(14.5f));
        search.setBackground(a.roundBg(a.BG,a.BORDER,12));
        search.setSingleLine(true);
        a.pad(search,12,10,12,10);
        c.addView(search,a.lpW());
        a.gap(c,8);
        final String[] selectedCat={""};
        HorizontalScrollView hsv=new HorizontalScrollView(a);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout chips=a.row();
        hsv.addView(chips);
        c.addView(hsv,a.lpW());
        TextView countTv=a.tv("",12,true,a.MUTED);
        a.gap(c,6);
        c.addView(countTv);
        LinearLayout results=a.col();
        c.addView(results);
        final int COLS=4;
        Runnable renderResults=()->{
            results.removeAllViews();
            String q=search.getText().toString().trim();
            List<String[]> filtered=new ArrayList<>();
            if(q.isEmpty()){
                for(String[] f:FoodData.ITEMS){
                    if(!selectedCat[0].isEmpty()&&!f[0].equals(selectedCat[0])) continue;
                    filtered.add(f);
                }
            }else{
                // Live partial search: prefix matches first, then word
                // prefix, then contains; small spelling differences and
                // Banglish spellings tolerated (see FoodSearch).
                List<int[]> scored=new ArrayList<>();
                for(int i=0;i<FoodData.ITEMS.length;i++){
                    String[] f=FoodData.ITEMS[i];
                    if(!selectedCat[0].isEmpty()&&!f[0].equals(selectedCat[0])) continue;
                    int r=FoodSearch.rank(q,f[1],f[2],f[3]);
                    if(r!=FoodSearch.NO_MATCH) scored.add(new int[]{r,i});
                }
                scored.sort((x,y)->x[0]!=y[0]?Integer.compare(x[0],y[0])
                                             :Integer.compare(x[1],y[1]));
                for(int[] s:scored) filtered.add(FoodData.ITEMS[s[1]]);
            }
            int serial=0;
            String lastCat=null;
            LinearLayout gridRow=null;
            int inRow=0;
            for(String[] f:filtered){
                serial++;
                if(selectedCat[0].isEmpty()&&q.isEmpty()&&!f[0].equals(lastCat)){
                    lastCat=f[0];
                    gridRow=null; inRow=0;
                    a.gap(results,10);
                    results.addView(a.tv(FoodData.catEmoji(f[0])+" "
                        +FoodData.catName(a,f[0]),14.5f,true,a.ACCENT2));
                    a.gap(results,4);
                }
                if(gridRow==null||inRow>=COLS){
                    gridRow=a.row();
                    gridRow.setGravity(Gravity.TOP);
                    LinearLayout.LayoutParams rp=a.lpW(); rp.bottomMargin=a.dp(5);
                    gridRow.setLayoutParams(rp);
                    results.addView(gridRow);
                    inRow=0;
                }
                final String[] food=f;
                LinearLayout cell=a.col();
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setBackground(a.roundBg(a.BG,a.BORDER,10));
                a.pad(cell,3,5,3,5);
                LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,-2,1f);
                cp.leftMargin=a.dp(inRow==0?0:2);
                cp.rightMargin=a.dp(inRow==COLS-1?0:2);
                cell.setLayoutParams(cp);
                TextView serialTv=a.tv(HealthFeatures.num(a,serial),8.5f,true,a.MUTED);
                serialTv.setGravity(Gravity.CENTER);
                cell.addView(serialTv);
                TextView thumb=a.tv(foodEmoji(f),20,false,a.TEXT);
                thumb.setGravity(Gravity.CENTER);
                thumb.setIncludeFontPadding(false);
                thumb.setLayoutParams(new LinearLayout.LayoutParams(a.dp(36),a.dp(36)));
                thumb.setBackground(a.roundBg(a.iconBg(),0,10));
                cell.addView(thumb);
                a.gap(cell,3);
                TextView nm=a.tv(a.bn()?f[1]:f[2],10.5f,true,a.TEXT);
                nm.setGravity(Gravity.CENTER);
                nm.setLineSpacing(0,1.05f);
                nm.setMaxLines(2);
                cell.addView(nm);
                TextView kcal=a.tv(HealthFeatures.num(a,f[6])+" kcal",10,true,a.ACCENT2);
                kcal.setGravity(Gravity.CENTER);
                cell.addView(kcal);
                cell.setOnClickListener(v->a.go("fooddetail",food[1]));
                gridRow.addView(cell);
                inRow++;
                boolean lastOfCat=serial==filtered.size()
                    ||(selectedCat[0].isEmpty()&&q.isEmpty()
                        &&!filtered.get(serial)[0].equals(f[0]));
                if(lastOfCat){
                    while(inRow<COLS){
                        View spacer=new View(a);
                        LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(0,1,1f);
                        sp.leftMargin=a.dp(inRow==0?0:2);
                        sp.rightMargin=a.dp(inRow==COLS-1?0:2);
                        spacer.setLayoutParams(sp);
                        gridRow.addView(spacer);
                        inRow++;
                    }
                    gridRow=null; inRow=0;
                }
            }
            countTv.setText(a.t("মোট ","")+HealthFeatures.num(a,filtered.size())
                +a.t("টি খাবার"," foods"));
            if(filtered.isEmpty())
                results.addView(a.tv(a.t("কিছু পাওয়া যায়নি — অন্য নামে খুঁজুন (বাংলা, English বা Scientific নাম)।",
                    "Nothing found — try another name (Bangla, English or scientific)."),
                    13,false,a.MUTED));
        };
        List<String[]> chipDefs=new ArrayList<>();
        chipDefs.add(new String[]{"",a.t("সব","All")});
        for(String[] cat:FoodData.CATS)
            chipDefs.add(new String[]{cat[0],cat[1]+" "+(a.bn()?cat[2]:cat[3])});
        for(String[] def:chipDefs){
            TextView chip=a.tv(def[1],12.5f,true,
                selectedCat[0].equals(def[0])?a.ONACCENT:a.TEXT);
            chip.setBackground(a.roundBg(
                selectedCat[0].equals(def[0])?a.ACCENT:a.BG,
                selectedCat[0].equals(def[0])?a.ACCENT:a.BORDER,999));
            a.pad(chip,12,7,12,7);
            LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-2,-2);
            cp.rightMargin=a.dp(6);
            chip.setLayoutParams(cp);
            final String key=def[0];
            chip.setOnClickListener(v->{
                selectedCat[0]=key;
                for(int i=0;i<chips.getChildCount();i++){
                    TextView ch=(TextView)chips.getChildAt(i);
                    boolean sel=chipDefs.get(i)[0].equals(key);
                    ch.setTextColor(sel?a.ONACCENT:a.TEXT);
                    ch.setBackground(a.roundBg(sel?a.ACCENT:a.BG,
                        sel?a.ACCENT:a.BORDER,999));
                }
                renderResults.run();
            });
            chips.addView(chip);
        }
        renderResults.run();
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int st,int c2,int af){}
            public void onTextChanged(CharSequence s,int st,int b,int c2){}
            public void afterTextChanged(Editable e){ renderResults.run(); }
        });
        a.gap(c,8);
        c.addView(a.tv(a.t("ক্যালোরি আনুমানিক — রান্না ও পরিবেশন অনুযায়ী কম-বেশি হতে পারে। Source: USDA FoodData Central ও সাধারণ পুষ্টি তালিকা।",
            "Calories are approximate — cooking and serving sizes vary. Source: USDA FoodData Central and standard nutrition tables."),
            11.5f,false,a.MUTED));
    }

    static void detailRow(MainActivity a,LinearLayout c,String label,String value){
        LinearLayout r=a.row();
        LinearLayout.LayoutParams lp=a.lpW(); lp.topMargin=a.dp(3); lp.bottomMargin=a.dp(3);
        r.setLayoutParams(lp);
        r.addView(a.tv(label,13.5f,false,a.MUTED),
            new LinearLayout.LayoutParams(0,-2,1f));
        TextView v=a.tv(value,14,true,a.TEXT);
        v.setGravity(Gravity.END);
        r.addView(v);
        c.addView(r);
    }

    static void screenFoodDetail(MainActivity a,LinearLayout root,String bnName){
        String[] f=FoodData.byBn(bnName);
        LinearLayout c=a.card(root);
        if(f==null){
            c.addView(a.tv(a.t("খাবারটি পাওয়া যায়নি।","Food not found."),15,false,a.TEXT));
            return;
        }
        LinearLayout head=a.row();
        TextView thumb=a.tv(foodEmoji(f),34,false,a.TEXT);
        thumb.setGravity(Gravity.CENTER);
        thumb.setIncludeFontPadding(false);
        thumb.setLayoutParams(new LinearLayout.LayoutParams(a.dp(68),a.dp(68)));
        thumb.setBackground(a.roundBg(a.iconBg(),a.BORDER,16));
        head.addView(thumb);
        a.gapH(head,12);
        LinearLayout names=a.col();
        names.addView(a.tv(a.bn()?f[1]:f[2],21,true,a.TEXT));
        names.addView(a.tv(a.bn()?f[2]:f[1],14,false,a.MUTED));
        if(!f[3].isEmpty()){
            TextView sci=a.tv(f[3],13,false,a.ACCENT2);
            sci.setTypeface(android.graphics.Typeface.defaultFromStyle(
                android.graphics.Typeface.ITALIC));
            names.addView(sci);
        }
        names.addView(a.tv(FoodData.catEmoji(f[0])+" "+FoodData.catName(a,f[0]),
            12,true,a.MUTED));
        head.addView(names,new LinearLayout.LayoutParams(0,-2,1f));
        c.addView(head);
        a.gap(c,10);
        LinearLayout big=a.row();
        big.addView(a.tv(HealthFeatures.num(a,f[6]),34,true,a.ACCENT2));
        a.gapH(big,6);
        big.addView(a.tv(a.t("kcal / পরিবেশন","kcal / serving"),14,false,a.MUTED));
        c.addView(big);
        a.gap(c,6);
        detailRow(a,c,a.t("বাংলা নাম","Bangla name"),f[1]);
        detailRow(a,c,a.t("English নাম","English name"),f[2]);
        detailRow(a,c,a.t("Scientific নাম","Scientific name"),
            f[3].isEmpty()?"—":f[3]);
        detailRow(a,c,a.t("পরিবেশন","Serving"),a.bn()?f[4]:f[5]);
        detailRow(a,c,a.t("ক্যালোরি (পরিবেশন)","Calories (serving)"),
            HealthFeatures.num(a,f[6])+" kcal");
        if(!f[7].isEmpty())
            detailRow(a,c,a.t("ক্যালোরি (প্রতি ১০০ গ্রাম)","Calories (per 100 g)"),
                HealthFeatures.num(a,f[7])+" kcal");
        if(!f[8].isEmpty())
            detailRow(a,c,a.t("প্রোটিন (পরিবেশন)","Protein (serving)"),
                HealthFeatures.num(a,f[8])+" g");
        if(!f[9].isEmpty())
            detailRow(a,c,a.t("কার্বোহাইড্রেট (পরিবেশন)","Carbohydrates (serving)"),
                HealthFeatures.num(a,f[9])+" g");
        if(!f[10].isEmpty())
            detailRow(a,c,a.t("ফ্যাট (পরিবেশন)","Fat (serving)"),
                HealthFeatures.num(a,f[10])+" g");
        a.gap(c,8);
        c.addView(a.tv(a.t("মানগুলো আনুমানিক — রান্না ও পরিবেশন অনুযায়ী কম-বেশি হতে পারে। Source: USDA FoodData Central ও সাধারণ পুষ্টি তালিকা।",
            "Values are approximate — cooking and serving sizes vary. Source: USDA FoodData Central and standard nutrition tables."),
            11.5f,false,a.MUTED));
        a.gap(c,12);
        final String[] food=f;
        Button add=a.btn(a.t("➕ আজকে খেয়েছি যোগ করুন","➕ Add to Today's Food"),true);
        add.setOnClickListener(v->HealthFeatures.qtyDialog(a,
            a.bn()?food[1]:food[2],food[1],
            a.bn()?food[4]:food[5],Double.parseDouble(food[6])));
        c.addView(add,a.lpW());
        a.gap(c,8);
        Button back=a.btn(a.t("🍽️ খাবারের তালিকায় ফিরুন","🍽️ Back to Food List"),false);
        back.setOnClickListener(v->a.go("foodlist"));
        c.addView(back,a.lpW());
    }
}
