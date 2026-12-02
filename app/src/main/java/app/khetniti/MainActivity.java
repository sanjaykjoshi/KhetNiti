package app.khetniti;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {

    // Palette from the author's website: deep indigo + saffron; green/red only for good/bad.
    private static final int INDIGO = 0xFF2F2A85;
    private static final int INDIGO_DEEP = 0xFF1F1A5E;
    private static final int INDIGO_TOP = 0xFF332A8C;
    private static final int ORANGE = 0xFFEC8A2C;
    private static final int LINE = 0xFFD9D8E4;
    private static final int GREEN = 0xFF2E7D32;
    private static final int RED = 0xFFC62828;
    private static final int GREEN_LIGHT = 0xFFE8F5E9;
    private static final int BG = 0xFFF3F3F7;
    private static final int TEXT = 0xFF16152B;
    private static final int DIM = 0xFF55546B;
    private static final int AMBER = 0xFFD9731B;
    private static final double NEARBY_KM = 70;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private float dp;
    private Data data;
    private boolean loading;

    private TextView subtitle;
    private FrameLayout body;
    private final TextView[] tabs = new TextView[3];
    private int tab = 0;

    // prices tab
    private String district;
    private boolean nearby = true;
    private boolean showAll = false;

    // trends tab
    private String trendCrop;
    private int trendDays = 90;

    // planner tab
    private final Planner.Input input = new Planner.Input();
    private List<Planner.Plan> lastPlans;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        installCrashLog();
        if (safeModeReport()) return;
        prefs = getSharedPreferences("khetniti", MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
        district = prefs.getString("district", null);
        nearby = prefs.getBoolean("nearby", true);
        input.acres = prefs.getFloat("acres", 2f);
        input.soil = prefs.getString("soil", "loam");
        input.water = prefs.getString("water", "good");

        buildShell();
        data = new Data(this);
        try {
            data.loadCached();
        } catch (Throwable e) {
            data.log.add("loadCached crashed: " + shortTrace(e));
        }
        try {
            RefreshJob.schedule(this);
        } catch (Throwable e) {
            data.log.add("job: " + e);
        }
        render();
        if (!takeKeyFrom(getIntent())) refresh();
        showLastCrash();
    }

    // ------------------------------------------------------------ crash report (for the pilot)

    private void installCrashLog() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        final java.io.File f = new java.io.File(getFilesDir(), "crash.txt");
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try (java.io.PrintWriter w = new java.io.PrintWriter(f)) {
                w.println("v1.3 " + new java.util.Date());
                e.printStackTrace(w);
            } catch (Throwable ignored) {
            }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    /** After a crash, the next opening shows only the error report (nothing else that could crash). */
    private boolean safeModeReport() {
        java.io.File f = new java.io.File(getFilesDir(), "crash.txt");
        if (!f.exists()) return false;
        String s = "";
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 8000)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int n = in.read(b);
                s = new String(b, 0, Math.max(n, 0), "UTF-8");
            }
        } catch (Throwable ignored) {
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
        TextView tv = new TextView(this);
        tv.setText("पिछली बार ऐप बंद हो गया था। इसका स्क्रीनशॉट भेजें, फिर ऐप दोबारा खोलें।\n\n" + s);
        tv.setTextSize(11);
        tv.setTextColor(0xFF000000);
        tv.setBackgroundColor(0xFFFFFFFF);
        tv.setTextIsSelectable(true);
        tv.setPadding(30, 80, 30, 30);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFFFFFFFF);
        sv.addView(tv);
        setContentView(sv);
        return true;
    }

    private static String shortTrace(Throwable e) {
        java.io.StringWriter sw = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(sw));
        String s = sw.toString();
        return s.length() > 1500 ? s.substring(0, 1500) : s;
    }

    private void showLastCrash() {
        java.io.File f = new java.io.File(getFilesDir(), "crash.txt");
        if (!f.exists()) return;
        String s = "";
        try {
            byte[] b = new byte[(int) Math.min(f.length(), 8000)];
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                int n = in.read(b);
                s = new String(b, 0, Math.max(n, 0), "UTF-8");
            }
        } catch (Throwable ignored) {
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
        if (s.length() > 1500) s = s.substring(0, 1500);
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(11);
        tv.setTextIsSelectable(true);
        tv.setPadding(px(16), px(8), px(16), px(8));
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("पिछली बार ऐप बंद हो गया था")
                .setMessage("इसका स्क्रीनशॉट ऐप बनाने वाले को भेजें।")
                .setView(sv)
                .setPositiveButton("ठीक है", null)
                .show();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        takeKeyFrom(intent);
    }

    // ------------------------------------------------------------ setup message

    private static final java.util.regex.Pattern KEY = java.util.regex.Pattern.compile("\\b([0-9a-fA-F]{40,64})\\b");
    private boolean askedClipboard;

    private static String findKey(CharSequence text) {
        if (text == null) return null;
        java.util.regex.Matcher m = KEY.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /** Key from a shared message or a khetniti://setup?key= link. */
    private boolean takeKeyFrom(android.content.Intent intent) {
        if (intent == null) return false;
        String key = null;
        if (android.content.Intent.ACTION_SEND.equals(intent.getAction())) {
            key = findKey(intent.getStringExtra(android.content.Intent.EXTRA_TEXT));
        } else if (android.content.Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            key = findKey(intent.getData().getQueryParameter("key"));
        }
        if (key == null) return false;
        saveKey(key);
        return true;
    }

    private void saveKey(String key) {
        prefs.edit().putString("api_key", key.trim()).apply();
        toast("सेटअप हो गया! भाव ला रहे हैं…");
        refresh();
    }

    /** On opening, offer a key the farmer has just copied from WhatsApp. */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || askedClipboard || data == null || data.hasKey() || !Data.SERVER.isEmpty()) return;
        String key = clipboardKey();
        if (key == null) return;
        askedClipboard = true;
        new AlertDialog.Builder(this)
                .setTitle("सेटअप key मिल गई")
                .setMessage("आपने जो मैसेज कॉपी किया है उसमें खेतनीति की key है। लगा दें?")
                .setPositiveButton("हाँ, लगाएँ", (d, w) -> saveKey(key))
                .setNegativeButton("नहीं", null)
                .show();
    }

    private String clipboardKey() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) return null;
            CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (t == null || !t.toString().toUpperCase(Locale.US).contains("KHETNITI")) return null;
            return findKey(t);
        } catch (Exception e) {
            return null;
        }
    }

    /** Ready-made WhatsApp message for pilot farmers. */
    private void shareSetup() {
        String key = data.key();
        if (key.isEmpty()) {
            toast("पहले इस फ़ोन में key डालें");
            return;
        }
        String msg = "🌱 खेतनीति ऐप — हरियाणा मंडी भाव और फसल योजना\n\n"
                + "1️⃣ ऐप डाउनलोड करके इंस्टॉल करें:\n"
                + "https://github.com/sanjaykjoshi/khetniti/releases/latest/download/KhetNiti.apk\n\n"
                + "2️⃣ इस पूरे मैसेज को दबाकर रखें → कॉपी करें\n\n"
                + "3️⃣ खेतनीति खोलें और \"हाँ, लगाएँ\" दबाएँ\n\n"
                + "KHETNITI-KEY: " + key + "\n\n"
                + "(यह key किसी और को आगे न भेजें)";
        android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(android.content.Intent.EXTRA_TEXT, msg);
        startActivity(android.content.Intent.createChooser(send, "किसानों को भेजें"));
    }

    // ------------------------------------------------------------ shell

    private void buildShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{INDIGO_TOP, INDIGO_DEEP}));
        header.setPadding(px(18), px(14), px(10), px(12));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("खेतनीति", 24, Color.WHITE, true);
        title.setOnLongClickListener(v -> {
            showDiagnostics();
            return true;
        });
        titles.addView(title);
        subtitle = text("हरियाणा मंडी भाव और फसल योजना", 13, 0xDDFFFFFF, false);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView reload = text("⟳", 26, Color.WHITE, false);
        reload.setPadding(px(14), px(4), px(14), px(4));
        reload.setOnClickListener(v -> refresh());
        header.addView(reload);
        root.addView(header);

        body = new FrameLayout(this);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(Color.WHITE);
        nav.setElevation(px(8));
        String[] labels = {"💰\nआज के भाव", "📈\nभाव का रुझान", "🌱\nफसल योजना"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView t = text(labels[i], 14, DIM, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, px(8), 0, px(10));
            t.setOnClickListener(v -> {
                tab = idx;
                render();
            });
            tabs[i] = t;
            nav.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(nav);
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets in = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                v.setPadding(in.left, in.top, in.right, in.bottom);
                return insets;
            });
        }
    }

    private void refresh() {
        if (loading) return;
        loading = true;
        subtitle.setText("नए भाव ला रहे हैं…");
        new Thread(() -> {
            try {
                data.refresh(msg -> ui.post(() -> subtitle.setText(msg)));
            } catch (Throwable e) {
                data.log.add("refresh crashed: " + shortTrace(e));
            }
            ui.post(() -> {
                loading = false;
                if (data.latest.isEmpty()) toast("भाव नहीं आ सके। इंटरनेट देखकर ⟳ दबाएँ।");
                render();
            });
        }).start();
    }

    /** One-time setup: the data.gov.in key is kept only on this phone. */
    private View keySetup() {
        LinearLayout c = cardBox();
        c.addView(text("पहली बार सेटअप", 20, TEXT, true));
        c.addView(text("सरकारी मंडी भाव (data.gov.in) के लिए एक मुफ़्त API key चाहिए। "
                + "इसे एक बार डालें — यह सिर्फ़ इसी फ़ोन में रहती है।", 15, DIM, false));
        EditText k = new EditText(this);
        k.setHint("API key यहाँ चिपकाएँ");
        k.setSingleLine(true);
        k.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        c.addView(k);
        TextView save = pill("सेव करें और भाव लाएँ", true);
        save.setGravity(Gravity.CENTER);
        save.setOnClickListener(v -> {
            String key = k.getText().toString().trim();
            if (key.length() < 20) {
                toast("पूरी key डालें");
                return;
            }
            prefs.edit().putString("api_key", key).apply();
            refresh();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(10);
        c.addView(save, lp);
        TextView paste = pill("WhatsApp से कॉपी किया मैसेज लगाएँ", false);
        paste.setGravity(Gravity.CENTER);
        paste.setOnClickListener(v -> {
            String ck = clipboardKey();
            if (ck == null) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                try {
                    if (cm != null && cm.hasPrimaryClip()) ck = findKey(cm.getPrimaryClip().getItemAt(0).coerceToText(this));
                } catch (Exception ignored) {
                }
            }
            if (ck == null) toast("कॉपी किए मैसेज में key नहीं मिली");
            else saveKey(ck);
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = px(8);
        c.addView(paste, plp);
        c.addView(text("Key कहाँ मिलेगी: जिसने ऐप भेजा उनसे सेटअप मैसेज लें, या data.gov.in → My Account → API key.", 13, DIM, false));
        return wrapCard(c);
    }

    private void showDiagnostics() {
        StringBuilder sb = new StringBuilder();
        String key = data.key();
        sb.append("API key: ").append(key.isEmpty() ? "नहीं है" : "है (" + key.length() + " अक्षर)").append('\n');
        sb.append("आज के भाव: ").append(data.latest.size()).append(" पंक्तियाँ, तारीख ").append(data.lastDate).append('\n');
        sb.append("इतिहास: ").append(data.historyDayCount()).append(" दिन\n");
        sb.append("फसलें: ").append(data.crops.size()).append("\n\nनमूना:\n").append(data.sampleRecord).append("\n\nलॉग:\n");
        synchronized (data.log) {
            for (String l : data.log) sb.append("• ").append(l).append('\n');
        }
        TextView t = text(sb.toString(), 12, TEXT, false);
        t.setTextIsSelectable(true);
        t.setPadding(px(18), px(12), px(18), px(12));
        ScrollView sv = new ScrollView(this);
        sv.addView(t);
        new AlertDialog.Builder(this)
                .setTitle("डेटा जाँच")
                .setView(sv)
                .setPositiveButton("ठीक", null)
                .setNeutralButton("Key बदलें", (d, w) -> {
                    prefs.edit().remove("api_key").apply();
                    render();
                })
                .setNegativeButton("किसानों को key भेजें", (d, w) -> shareSetup())
                .show();
    }

    private void render() {
        try {
            renderUnsafe();
        } catch (Throwable e) {
            body.removeAllViews();
            ScrollView sc = new ScrollView(this);
            TextView tv = text("कुछ गड़बड़ हुई। इसका स्क्रीनशॉट भेजें:\n\n" + shortTrace(e), 11, TEXT, false);
            tv.setTextIsSelectable(true);
            tv.setPadding(px(12), px(12), px(12), px(12));
            sc.addView(tv);
            body.addView(sc);
        }
    }

    private void renderUnsafe() {
        for (int i = 0; i < 3; i++) {
            tabs[i].setTextColor(i == tab ? ORANGE : DIM);
            tabs[i].setTypeface(i == tab ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (!loading) {
            subtitle.setText(data.lastDate.isEmpty()
                    ? "हरियाणा मंडी भाव और फसल योजना"
                    : "हरियाणा · भाव " + Data.dateHi(data.lastDate) + " तक");
        }
        body.removeAllViews();
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(px(12), px(12), px(12), px(24));
        scroll.addView(page);
        body.addView(scroll);

        if (!data.hasKey() && Data.SERVER.isEmpty() && tab != 2) {
            page.addView(keySetup());
            if (tab == 0) return;
        }
        if (data.latest.isEmpty() && tab == 0) {
            page.addView(card(loading ? "भाव लाए जा रहे हैं…" : "अभी भाव नहीं आए",
                    loading ? "एक पल रुकें।" : "इंटरनेट चालू करके ऊपर ⟳ दबाएँ।"));
            return;
        }
        if (data.latest.isEmpty() && data.crops.isEmpty()) {
            page.addView(card(loading ? "भाव लाए जा रहे हैं…" : "अभी कोई भाव नहीं",
                    loading ? "पहली बार इंटरनेट चाहिए। एक पल रुकें।" : "इंटरनेट चालू करके ऊपर ⟳ दबाएँ।"));
            return;
        }
        if (tab == 0) renderPrices(page);
        else if (tab == 1) renderTrends(page);
        else renderPlanner(page);
    }

    // ------------------------------------------------------------ prices

    private void renderPrices(LinearLayout page) {
        List<String> districts = data.districts();
        if (district == null || !districts.contains(district)) {
            district = null;
            for (String d : districts) if (data.countFor(d) > 0) { district = d; break; }
            if (district == null && !districts.isEmpty()) district = districts.get(0);
        }

        LinearLayout pick = new LinearLayout(this);
        pick.setOrientation(LinearLayout.HORIZONTAL);
        TextView choose = pill("📍 जिला: " + (district == null ? "चुनें" : Places.hindi(district)) + "  ▾", true);
        choose.setOnClickListener(v -> chooseDistrict(districts));
        pick.addView(choose, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView gps = pill("मेरा जिला", false);
        gps.setOnClickListener(v -> detectDistrict(districts));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.setMarginStart(px(8));
        pick.addView(gps, glp);
        page.addView(pick);

        CheckBox near = new CheckBox(this);
        near.setText("पास के जिलों (" + (int) NEARBY_KM + " किमी तक) की मंडियाँ भी");
        near.setTextSize(15);
        near.setTextColor(TEXT);
        near.setChecked(nearby);
        near.setOnCheckedChangeListener((b, c) -> {
            nearby = c;
            prefs.edit().putBoolean("nearby", c).apply();
            render();
        });
        page.addView(near);
        page.addView(text("भाव ₹ प्रति क्विंटल (100 किलो) · मॉडल भाव = सबसे ज़्यादा बिका भाव", 13, DIM, false));
        space(page, 8);
        if (district == null) return;

        // Rows in scope, grouped by commodity.
        Map<String, List<Data.Price>> byCommodity = new LinkedHashMap<>();
        for (Data.Price p : data.latest) {
            boolean inScope = Places.same(p.district, district)
                    || (nearby && Places.kmBetween(district, p.district) <= NEARBY_KM);
            if (!inScope) continue;
            List<Data.Price> l = byCommodity.get(p.commodity);
            if (l == null) {
                l = new ArrayList<>();
                byCommodity.put(p.commodity, l);
            }
            l.add(p);
        }

        // Our crops first, in the table's order.
        int shown = 0;
        for (Data.Crop c : data.crops.values()) {
            List<Data.Price> rows = new ArrayList<>();
            for (String n : c.agm) {
                for (Map.Entry<String, List<Data.Price>> e : byCommodity.entrySet()) {
                    if (e.getKey().equalsIgnoreCase(n)) rows.addAll(e.getValue());
                }
            }
            if (rows.isEmpty()) continue;
            page.addView(priceCard(c.hi, c, rows));
            shown++;
        }
        if (shown == 0) {
            page.addView(card("इस हफ़्ते यहाँ बागवानी फसलों के भाव नहीं मिले",
                    "पास के जिले चालू करें या दूसरा जिला चुनें। कुछ मंडियाँ रोज़ भाव नहीं भेजतीं।"));
        }

        CheckBox all = new CheckBox(this);
        all.setText("बाकी सब फसलों के भाव भी दिखाएँ");
        all.setTextSize(15);
        all.setTextColor(TEXT);
        all.setChecked(showAll);
        all.setOnCheckedChangeListener((b, c) -> {
            showAll = c;
            render();
        });
        page.addView(all);
        if (showAll) {
            List<String> names = new ArrayList<>(byCommodity.keySet());
            Collections.sort(names);
            for (String n : names) {
                if (data.cropFor(n) != null) continue;
                page.addView(priceCard(n, null, byCommodity.get(n)));
            }
        }
        page.addView(text("स्रोत: भारत सरकार का ओपन डेटा — Agmarknet (विपणन एवं निरीक्षण निदेशालय), data.gov.in", 12, DIM, false));
    }

    private View priceCard(String name, Data.Crop crop, List<Data.Price> rows) {
        Collections.sort(rows, (a, b) -> Double.compare(b.modal, a.modal));
        LinearLayout card = cardBox();
        Data.Price best = rows.get(0);
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(text(name, 20, INDIGO, true), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(text(Data.rs(best.modal), 22, GREEN, true));
        card.addView(top);
        card.addView(text("सबसे अच्छा: " + best.market + " (" + Places.hindi(best.district) + ") · "
                + Data.perKg(best.modal), 14, DIM, false));
        if (crop != null && district != null) {
            Data.Rate r = data.districtRate(crop, district);
            if (r != null) {
                String when = r.date.equals(data.lastDate) ? "" : " · " + Data.dateHi(r.date);
                card.addView(text(Places.hindi(district) + " जिले का भाव (BBY तरीका): " + Data.rs(r.price)
                        + " · आवक " + tons(r.tonnes) + when, 14, INDIGO, true));
            }
        }
        int n = 0;
        for (Data.Price p : rows) {
            if (n++ >= 6) break;
            String km = Places.same(p.district, district) ? "" : " · ~" + Math.round(Places.kmBetween(district, p.district)) + " किमी";
            String old = p.date.equals(data.lastDate) ? "" : " · " + Data.dateHi(p.date);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, px(6), 0, 0);
            String t = Double.isNaN(p.tonnes) ? "" : " · " + tons(p.tonnes);
            row.addView(text(p.market + " (" + Places.hindi(p.district) + km + old + t + ")", 15, TEXT, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(text(Data.rs(p.modal), 15, TEXT, true));
            card.addView(row);
            card.addView(text("कम–ज़्यादा: " + Data.rs(p.min) + " – " + Data.rs(p.max)
                    + (p.variety.isEmpty() || p.variety.equalsIgnoreCase("other") ? "" : " · " + p.variety), 12, DIM, false));
        }
        if (crop != null) {
            TextView more = text("भाव का रुझान देखें →", 14, ORANGE, true);
            more.setPadding(0, px(8), 0, 0);
            card.addView(more);
            card.setOnClickListener(v -> {
                trendCrop = crop.id;
                tab = 1;
                render();
            });
        }
        return wrapCard(card);
    }

    private void chooseDistrict(List<String> districts) {
        String[] names = new String[districts.size()];
        for (int i = 0; i < names.length; i++) {
            int n = data.countFor(districts.get(i));
            names[i] = Places.hindi(districts.get(i)) + (n == 0 ? "  (इस हफ़्ते भाव नहीं)" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("जिला चुनें")
                .setItems(names, (d, w) -> setDistrict(districts.get(w)))
                .show();
    }

    private void setDistrict(String d) {
        district = d;
        prefs.edit().putString("district", d).apply();
        render();
    }

    private void detectDistrict(List<String> districts) {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION}, 9);
            return;
        }
        Location best = null;
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        try {
            for (String p : lm.getProviders(true)) {
                @SuppressWarnings("MissingPermission")
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (SecurityException ignored) {
        }
        if (best == null) {
            toast("स्थान नहीं मिला। सूची से जिला चुनें।");
            chooseDistrict(districts);
            return;
        }
        String d = Places.nearest(best.getLatitude(), best.getLongitude(), districts);
        if (d == null) {
            chooseDistrict(districts);
        } else {
            toast("आपका जिला: " + Places.hindi(d));
            setDistrict(d);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 9 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            detectDistrict(data.districts());
        }
    }

    // ------------------------------------------------------------ trends

    private void renderTrends(LinearLayout page) {
        List<Data.Crop> withData = new ArrayList<>();
        for (Data.Crop c : data.crops.values()) if (data.seriesFor(c).size() > 0) withData.add(c);
        if (withData.isEmpty()) {
            page.addView(card("रुझान के लिए अभी आँकड़े नहीं", "भाव रोज़ जुड़ रहे हैं; कुछ दिनों में रुझान दिखेगा।"));
            return;
        }
        if (trendCrop == null || data.crops.get(trendCrop) == null) trendCrop = withData.get(0).id;

        page.addView(text("फसल चुनें", 15, DIM, true));
        LinearLayout flow = new LinearLayout(this);
        flow.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = null;
        int i = 0;
        for (Data.Crop c : withData) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                flow.addView(row);
            }
            TextView chip = pill(c.hi, c.id.equals(trendCrop));
            chip.setGravity(Gravity.CENTER);
            chip.setOnClickListener(v -> {
                trendCrop = c.id;
                render();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(px(3), px(3), px(3), px(3));
            row.addView(chip, lp);
            i++;
        }
        while (i % 3 != 0) {
            row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            i++;
        }
        page.addView(flow);
        space(page, 8);

        Data.Crop c = data.crops.get(trendCrop);
        List<double[]> s = data.seriesFor(c);
        double lastDay = s.get(s.size() - 1)[0];
        List<double[]> all = new ArrayList<>();
        for (double[] p : s) if (p[0] > lastDay - trendDays) all.add(p);
        List<double[]> window = Data.reliable(all);
        int thinDays = all.size() - window.size();
        if (window.size() < 2) window = all; // too little good data: show what there is

        LinearLayout card = cardBox();
        card.addView(text(c.hi + (data.weightedSeries ? " — हरियाणा भारित औसत भाव" : " — हरियाणा औसत भाव"), 19, TEXT, true));
        LinearLayout range = new LinearLayout(this);
        range.setOrientation(LinearLayout.HORIZONTAL);
        int[] spans = {30, 90, 365};
        String[] spanNames = {"1 महीना", "3 महीने", "1 साल"};
        for (int k = 0; k < spans.length; k++) {
            final int span = spans[k];
            TextView t = pill(spanNames[k], trendDays == span);
            t.setOnClickListener(v -> {
                trendDays = span;
                render();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, px(8), px(6), px(4));
            range.addView(t, lp);
        }
        card.addView(range);
        Chart line = new Chart(this);
        line.showLine(window);
        card.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(200)));

        double[] lastP = s.get(s.size() - 1);
        double last = lastP[1];
        boolean lastThin = lastP.length > 2 && lastP[2] < Data.MIN_REPORTS;
        card.addView(text("ताज़ा भाव: " + Data.rs(last) + " (" + Data.perKg(last) + ")", 16, TEXT, true));
        double lastT = data.tonnesOn(c, lastP[0]);
        if (!Double.isNaN(lastT) && !lastThin) {
            card.addView(text("आवक (हरियाणा): " + tons(lastT), 14, DIM, false));
        }
        if (lastThin) {
            String how = Double.isNaN(lastT) ? "सिर्फ़ " + (int) lastP[2] + " मंडी रिपोर्ट" : "सिर्फ़ " + tons(lastT) + " आवक";
            card.addView(text("⚠ " + how + " — बहुत कम आवक, भरोसा कम। "
                    + "यह अक्सर बाहर से आया बेमौसमी माल होता है।", 14, AMBER, false));
        }
        double[] monthAgo = null;
        for (double[] p : Data.reliable(s)) if (p[0] <= lastDay - 28) monthAgo = p;
        if (!lastThin && monthAgo != null && monthAgo[1] > 0) {
            double ch = (last - monthAgo[1]) / monthAgo[1] * 100;
            String dir = ch >= 3 ? "▲ बढ़ा" : ch <= -3 ? "▼ घटा" : "लगभग स्थिर";
            card.addView(text("पिछले महीने से " + dir + " (" + String.format(Locale.US, "%+.0f%%", ch) + ")", 15,
                    ch >= 3 ? GREEN : ch <= -3 ? RED : DIM, false));
        }
        if (window.size() > 1) {
            double hi = 0, lo = Double.MAX_VALUE;
            for (double[] p : window) {
                hi = Math.max(hi, p[1]);
                lo = Math.min(lo, p[1]);
            }
            card.addView(text("इस अवधि में: न्यूनतम " + Data.rs(lo) + " · अधिकतम " + Data.rs(hi), 14, DIM, false));
        }
        if (data.weightedSeries) {
            card.addView(text("भाव BBY तरीके से: सबसे ऊँचे और सबसे नीचे के 10% भाव (मात्रा के हिसाब से) छोड़कर, आवक के अनुपात में औसत।"
                    + (thinDays > 0 ? " बहुत कम आवक वाले " + thinDays + " दिन ग्राफ़ में नहीं हैं।" : ""), 12, DIM, false));
        } else if (thinDays > 0) {
            card.addView(text("ग्राफ़ में सिर्फ़ वे दिन हैं जब कम से कम " + Data.MIN_REPORTS
                    + " मंडियों ने भाव भेजे। " + thinDays + " कम-आवक वाले दिन छोड़े गए।", 12, DIM, false));
        }
        page.addView(wrapCard(card));

        double[] months = data.monthlyFor(c);
        int known = 0, bestM = -1;
        for (int m = 0; m < 12; m++) {
            if (!Double.isNaN(months[m])) {
                known++;
                if (bestM < 0 || months[m] > months[bestM]) bestM = m;
            }
        }
        LinearLayout mc = cardBox();
        mc.addView(text("महीनेवार औसत भाव", 18, TEXT, true));
        Chart bars = new Chart(this);
        bars.showBars(months, known >= 6 ? bestM : -1);
        mc.addView(bars, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(150)));
        if (known >= 6) {
            mc.addView(text("आम तौर पर सबसे ऊँचा भाव: " + Data.MONTH_SHORT[bestM] + " में", 15, GREEN, true));
        } else {
            mc.addView(text("अभी " + data.historyDayCount() + " दिनों के भाव जमा हैं। ऐप खोलने पर पिछले साल के भाव धीरे-धीरे जुड़ते हैं।", 13, DIM, false));
        }
        boolean[] thin = data.thinMonths(c);
        StringBuilder tm = new StringBuilder();
        for (int m = 0; m < 12; m++) if (thin[m]) tm.append(tm.length() == 0 ? "" : ", ").append(Data.MONTH_SHORT[m]);
        if (tm.length() > 0) {
            mc.addView(text("बहुत कम आवक — भरोसा कम: " + tm + "। इन महीनों में मंडियों में बहुत कम माल आया "
                    + "(अक्सर बाहर से आया बेमौसमी माल), इसलिए ये न ग्राफ़ में हैं, न फसल योजना में।",
                    13, AMBER, false));
        }
        if (!c.notes.isEmpty()) mc.addView(text("नोट: " + c.notes, 13, DIM, false));
        page.addView(wrapCard(mc));
    }

    // ------------------------------------------------------------ planner

    private void renderPlanner(LinearLayout page) {
        LinearLayout form = cardBox();
        form.addView(text("अपने खेत के बारे में बताएँ", 19, TEXT, true));

        form.addView(label("ज़मीन (एकड़ में)"));
        EditText acres = new EditText(this);
        acres.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        acres.setText(trimNum(input.acres));
        acres.setTextSize(20);
        form.addView(acres, new LinearLayout.LayoutParams(px(140), ViewGroup.LayoutParams.WRAP_CONTENT));

        form.addView(label("मिट्टी"));
        form.addView(choice(new String[]{"रेतीली", "रेतीली दोमट", "दोमट", "चिकनी दोमट"},
                new String[]{"sandy", "sandy loam", "loam", "clay loam"}, input.soil, v -> input.soil = v));

        form.addView(label("सिंचाई"));
        form.addView(choice(new String[]{"नहर / ट्यूबवेल", "ड्रिप", "कम पानी"},
                new String[]{"good", "drip", "limited"}, input.water, v -> input.water = v));

        form.addView(label("किस मौसम की योजना?"));
        form.addView(choice(new String[]{"रबी (सर्दी)", "जायद (गर्मी)", "खरीफ़ (बरसात)"},
                new String[]{Planner.RABI, Planner.ZAID, Planner.KHARIF}, input.season, v -> input.season = v));

        CheckBox orchard = new CheckBox(this);
        orchard.setText("नया बाग़ लगाने पर भी विचार करें");
        orchard.setTextSize(15);
        orchard.setTextColor(TEXT);
        orchard.setChecked(input.orchard);
        orchard.setOnCheckedChangeListener((b, c) -> input.orchard = c);
        form.addView(orchard);

        TextView go = pill("योजना बनाएँ", true);
        go.setGravity(Gravity.CENTER);
        go.setTextSize(19);
        go.setPadding(px(16), px(14), px(16), px(14));
        go.setOnClickListener(v -> {
            double a;
            try {
                a = Double.parseDouble(acres.getText().toString().trim());
            } catch (Exception e) {
                a = 0;
            }
            if (a <= 0 || a > 500) {
                toast("ज़मीन एकड़ में लिखें, जैसे 2 या 1.5");
                return;
            }
            input.acres = a;
            prefs.edit().putFloat("acres", (float) a).putString("soil", input.soil)
                    .putString("water", input.water).apply();
            lastPlans = new Planner(data).plans(input);
            render();
        });
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.topMargin = px(14);
        form.addView(go, glp);
        page.addView(wrapCard(form));

        if (lastPlans == null) {
            page.addView(text("योजना आपकी ज़मीन, मिट्टी, पानी, फसल की लागत-उपज और मंडी भाव के रुझान से बनती है।", 13, DIM, false));
            return;
        }
        int[] colors = {INDIGO, ORANGE, 0xFFB71C1C};
        for (int k = 0; k < lastPlans.size(); k++) page.addView(planCard(lastPlans.get(k), colors[k % 3]));

        LinearLayout note = cardBox();
        note.addView(text("ध्यान दें", 16, TEXT, true));
        note.addView(text("• ये अनुमान हैं। मौसम, कीट-रोग और मंडी भाव बदल सकते हैं।\n"
                + "• ये सभी फसलें हरियाणा की भावांतर भरपाई योजना में शामिल हैं — भाव गिरने पर सुरक्षा के लिए "
                + "‘मेरी फसल मेरा ब्योरा’ पर पंजीकरण करें।\n"
                + "• बीज की किस्म और बुवाई का सही समय अपने नज़दीकी KVK / बागवानी अधिकारी से पक्का करें।", 14, DIM, false));
        note.addView(text("• लागत CACP के Cost C2 तरीके से: नकद खर्च + परिवार की मज़दूरी (A2+FL) + अपनी ज़मीन का किराया। "
                + "आलू, प्याज, टमाटर, फूलगोभी, भिंडी, लौकी, लहसुन, हल्दी के आँकड़े HAU हिसार के अध्ययन से।", 13, DIM, false));
        if (data.costBaseYear > 0) {
            note.addView(text("• लागत " + data.costBaseYear + " के आधार पर, हर साल "
                    + Math.round(data.costInflation * 100) + "% बढ़ोतरी जोड़कर।", 13, DIM, false));
        }
        if (data.cropsDraft) note.addView(text("• फसल तालिका (उपज, लागत) अभी विशेषज्ञ जाँच में है।", 13, AMBER, false));
        page.addView(wrapCard(note));
    }

    private View planCard(Planner.Plan p, int color) {
        LinearLayout card = cardBox();
        card.addView(text(p.title, 21, color, true));
        card.addView(text(p.subtitle, 14, DIM, false));
        if (p.lines.isEmpty()) {
            card.addView(text("इस मौसम, मिट्टी और पानी के लिए उपयुक्त फसल नहीं मिली। दूसरा मौसम या सिंचाई चुनकर देखें।", 15, TEXT, false));
            return wrapCard(card);
        }
        for (Planner.Line l : p.lines) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, px(10), 0, 0);
            row.addView(text(trimNum(l.acres) + " एकड़ — " + l.option.title, 18, TEXT, true));
            StringBuilder sb = new StringBuilder();
            sb.append("मुनाफ़ा ~").append(Data.rs(l.option.profit)).append("/एकड़");
            if (l.option.harvestMonths.length > 0) {
                sb.append(" · कटाई: ").append(Data.MONTH_SHORT[l.option.harvestMonths[0] - 1]);
                if (l.option.harvestMonths.length > 1) {
                    sb.append("–").append(Data.MONTH_SHORT[l.option.harvestMonths[l.option.harvestMonths.length - 1] - 1]);
                }
            }
            sb.append(" · जोखिम: ").append(riskWord(l.option.risk));
            row.addView(text(sb.toString(), 13, DIM, false));
            if (!l.option.note.isEmpty()) row.addView(text(l.option.note, 13, DIM, false));
            card.addView(row);
        }
        View div = new View(this);
        div.setBackgroundColor(LINE);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1));
        dl.setMargins(0, px(12), 0, px(8));
        card.addView(div, dl);
        card.addView(statLine("कुल लागत (C2)", Data.rs(p.cost)));
        card.addView(text("इसमें अपनी ज़मीन का किराया " + Data.rs(p.rent) + " जोड़ा गया है", 12, DIM, false));
        card.addView(statLine("अनुमानित आमदनी", Data.rs(p.revenue)));
        card.addView(statLine("शुद्ध मुनाफ़ा (C2 पर)", Data.rs(p.profit)));
        card.addView(statLine("अपनी ज़मीन पर हाथ में बचत", Data.rs(p.profit + p.rent)));
        card.addView(text("भाव ऊपर-नीचे होने पर मुनाफ़ा: " + Data.rs(p.low) + " से " + Data.rs(p.high), 13, DIM, false));
        return wrapCard(card);
    }

    private static String riskWord(double r) {
        if (r < 0.35) return "कम";
        if (r < 0.5) return "मध्यम";
        return "ज़्यादा";
    }

    // ------------------------------------------------------------ view helpers

    private interface OnPick {
        void pick(String value);
    }

    private View choice(String[] labels, String[] values, String current, OnPick onPick) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        List<TextView> pills = new ArrayList<>();
        LinearLayout row = null;
        for (int i = 0; i < labels.length; i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                wrap.addView(row);
            }
            final String val = values[i];
            TextView t = pill(labels[i], val.equals(current));
            t.setGravity(Gravity.CENTER);
            pills.add(t);
            t.setOnClickListener(v -> {
                onPick.pick(val);
                for (int k = 0; k < pills.size(); k++) stylePill(pills.get(k), values[k].equals(val));
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(px(3), px(3), px(3), px(3));
            row.addView(t, lp);
        }
        if (labels.length % 2 == 1) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        return wrap;
    }

    /** "12.5 टन" / "800 किलो" for arrivals. */
    private static String tons(double t) {
        if (t < 1) return Math.round(t * 1000) + " किलो";
        if (t < 10) return String.format(Locale.US, "%.1f टन", t);
        return Math.round(t) + " टन";
    }

    private TextView pill(String s, boolean selected) {
        TextView t = text(s, 16, TEXT, false);
        t.setPadding(px(14), px(10), px(14), px(10));
        stylePill(t, selected);
        return t;
    }

    private void stylePill(TextView t, boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(px(22));
        g.setColor(selected ? ORANGE : Color.WHITE);
        g.setStroke(px(1), selected ? ORANGE : LINE);
        t.setBackground(g);
        t.setTextColor(selected ? Color.WHITE : TEXT);
    }

    private TextView label(String s) {
        TextView t = text(s, 15, DIM, true);
        t.setPadding(0, px(12), 0, px(4));
        return t;
    }

    private View statLine(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, px(3), 0, px(3));
        row.addView(text(label, 15, DIM, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(text(value, 17, TEXT, true));
        return row;
    }

    private LinearLayout cardBox() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(px(16), px(14), px(16), px(14));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadius(px(14));
        g.setStroke(Math.max(1, px(1) / 2), LINE);
        c.setBackground(g);
        c.setElevation(px(1));
        return c;
    }

    private View wrapCard(LinearLayout card) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = px(12);
        card.setLayoutParams(lp);
        return card;
    }

    private View card(String title, String body) {
        LinearLayout c = cardBox();
        c.addView(text(title, 18, TEXT, true));
        c.addView(text(body, 15, DIM, false));
        return wrapCard(c);
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void space(LinearLayout page, int h) {
        page.addView(new View(this), new LinearLayout.LayoutParams(1, px(h)));
    }

    private static String trimNum(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format(Locale.US, "%.2f", v).replaceAll("0+$", "");
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private int px(int v) {
        return Math.round(v * dp);
    }
}
