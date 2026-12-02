package app.khetniti;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;

/**
 * Mandi prices fetched straight from data.gov.in (Agmarknet) on the phone, because
 * that server only answers requests from India. History is kept on the phone:
 * the last 14 days, plus two days a month for the past year.
 */
final class Data {

    static final String STATE = "Haryana";
    private static final String API = "https://api.data.gov.in/resource/";
    private static final String DAILY = "9ef84268-d588-465a-a308-a864a43d0070";
    private static final String HISTORY = "35985678-0d79-46b4-9ed6-6f13308a1d24";
    /** Your own server (Oracle bucket). Prices come from here; farmers need no key. */
    static final String SERVER = "https://objectstorage.ap-hyderabad-1.oraclecloud.com/p/N_Birn0wwmbpQRoY9nJFEmkpWiaae3dGSoNiggYr-7MuMTpI6v3xXzVLDk2t9Q3m/n/axoigsz7n0mr/b/khetniti/o/";

    private static final String[] CROP_URLS = {
            SERVER.isEmpty() ? "" : SERVER + "crops.json",
            "https://raw.githubusercontent.com/sanjaykjoshi/khetniti/main/data/crops.json",
            "https://cdn.jsdelivr.net/gh/sanjaykjoshi/khetniti@main/data/crops.json",
    };

    // ------------------------------------------------------------ models

    static final class Crop {
        String id, hi, en, type, water, notes;
        List<String> agm = new ArrayList<>();
        List<String> soils = new ArrayList<>();
        List<int[]> sow = new ArrayList<>();
        List<int[]> harvest = new ArrayList<>();
        int days;
        double yield, cost, refPrice, risk;
        /** Rental value of owned land for this crop's season (CACP Cost C2 adds it to A2+FL). */
        double landRent;
        String costSource = "";

        boolean perennial() {
            return "perennial".equals(type) || "fruit".equals(type);
        }
    }

    static final class Intercrop {
        String main, inter, season, notes;
        double mf, inf;
    }

    static final class Price {
        String district, market, commodity, variety, date;
        double min, max, modal;
        /** Arrival that day in tonnes (Agmarknet 2.0), NaN if unknown. */
        double tonnes = Double.NaN;
    }

    /** BBY-style district rate: top/bottom 10% by quantity left out, quantity-weighted average. */
    static final class Rate {
        String date;
        double price, tonnes;
        int mandis;
    }

    interface Progress {
        void update(String message);
    }

    // ------------------------------------------------------------ state (replaced whole, never edited in place)

    volatile Map<String, Crop> crops = new LinkedHashMap<>();
    volatile List<Intercrop> intercrops = new ArrayList<>();
    volatile List<Price> latest = new ArrayList<>();
    volatile String lastDate = "";
    volatile boolean cropsDraft;
    volatile int costBaseYear;
    volatile double costInflation, priceInflation;
    /** date (YYYY-MM-DD) -> commodity (lower case) -> median modal price */
    private volatile TreeMap<String, Map<String, Double>> history = new TreeMap<>();
    /** date -> commodity -> number of mandi reports behind that day's price (server data only). */
    private volatile Map<String, Map<String, Integer>> reports = new HashMap<>();
    /** date -> commodity -> tonnes that arrived in Haryana (weighted series only). */
    private volatile Map<String, Map<String, Double>> dayTonnes = new HashMap<>();
    /** commodity (lower case) -> district -> BBY-style rate. */
    volatile Map<String, Map<String, Rate>> districtRates = new HashMap<>();
    /** Trend prices are quantity-weighted (Agmarknet arrivals) rather than plain medians. */
    volatile boolean weightedSeries;
    /** Fewer mandi reports than this in a day = thin (often off-season) trade; not trusted for trends. */
    static final int MIN_REPORTS = 3;

    /** What went wrong last, for the diagnostics screen. */
    final List<String> log = Collections.synchronizedList(new ArrayList<>());
    volatile String sampleRecord = "";
    /** History came from our server (complete), so the phone's own partial cache must not replace it. */
    private volatile boolean serverHistory;

    private final Context ctx;
    private final File histDir;

    Data(Context c) {
        ctx = c.getApplicationContext();
        histDir = new File(ctx.getFilesDir(), "hist");
        //noinspection ResultOfMethodCallIgnored
        histDir.mkdirs();
    }

    /** The data.gov.in key is entered once on the phone and kept only there. */
    String key() {
        return ctx.getSharedPreferences("khetniti", Context.MODE_PRIVATE).getString("api_key", "").trim();
    }

    boolean hasKey() {
        return !key().isEmpty();
    }

    // ------------------------------------------------------------ loading

    /** Crop table from the bundled copy or a newer download; prices and history from the phone's cache. */
    void loadCached() {
        try {
            String c = readFile(new File(ctx.getFilesDir(), "crops.json"));
            if (c == null) c = readAsset("crops.json");
            if (c != null) parseCrops(c);
        } catch (Exception e) {
            note("crops: " + e);
        }
        boolean fromServer = false;
        try {
            String sv = readFile(new File(ctx.getFilesDir(), "server.json"));
            if (sv != null) fromServer = parseServer(sv);
        } catch (Exception e) {
            note("server cache: " + e);
        }
        if (!fromServer) {
            try {
                setLatest(loadRecent());
            } catch (Exception e) {
                note("recent cache: " + e);
            }
        }
        if (!serverHistory) loadHistory();
    }

    /** Today's prices, then fills in missing history days. Blocking; run off the main thread. */
    void refresh(Progress p) {
        if (!SERVER.isEmpty()) {
            p.update("नए भाव ला रहे हैं…");
            try {
                String sv = get(SERVER + "haryana.json", 30000);
                if (parseServer(sv)) {
                    writeFile(new File(ctx.getFilesDir(), "server.json"), sv);
                    refreshCrops();
                    return;
                }
            } catch (Exception e) {
                note("server: " + e.getMessage());
            }
        }
        if (!hasKey()) {
            note("server not reachable and no admin key");
            return;
        }
        refreshDirect(p);
    }

    private void refreshCrops() {
        for (String u : CROP_URLS) {
            if (u.isEmpty()) continue;
            try {
                String c = get(u, 15000);
                parseCrops(c);
                writeFile(new File(ctx.getFilesDir(), "crops.json"), c);
                return;
            } catch (Exception e) {
                note("crops download: " + e.getMessage());
            }
        }
    }

    /** Reads the file our server publishes (collector/collect.py's app.json). */
    private boolean parseServer(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        JSONArray l = o.optJSONArray("latest");
        if (l == null || l.length() == 0) return false;
        List<Price> rows = new ArrayList<>();
        for (int i = 0; i < l.length(); i++) {
            JSONArray r = l.getJSONArray(i);
            Price p = new Price();
            p.district = r.optString(0);
            p.market = r.optString(1);
            p.commodity = r.optString(2);
            p.variety = r.optString(3);
            p.date = r.optString(4);
            p.min = r.optDouble(5, 0);
            p.max = r.optDouble(6, 0);
            p.modal = r.optDouble(7, 0);
            if (r.length() > 8) p.tonnes = r.optDouble(8, Double.NaN);
            if (p.modal > 0) rows.add(p);
        }
        TreeMap<String, Map<String, Double>> h = new TreeMap<>();
        Map<String, Map<String, Integer>> cnt = new HashMap<>();
        Map<String, Map<String, Double>> tons = new HashMap<>();
        boolean weighted = false;
        JSONObject s = o.optJSONObject("series");
        if (s != null && s.names() != null) {
            JSONArray names = s.names();
            for (int i = 0; i < names.length(); i++) {
                String c = names.getString(i);
                JSONArray pts = s.getJSONArray(c);
                for (int k = 0; k < pts.length(); k++) {
                    JSONArray pt = pts.getJSONArray(k);
                    String d = pt.getString(0);
                    Map<String, Double> m = h.get(d);
                    if (m == null) {
                        m = new HashMap<>();
                        h.put(d, m);
                    }
                    m.put(c.toLowerCase(Locale.US), pt.getDouble(1));
                    if (pt.length() > 2) {
                        Map<String, Integer> rc = cnt.get(d);
                        if (rc == null) {
                            rc = new HashMap<>();
                            cnt.put(d, rc);
                        }
                        int n = pt.optInt(2, 99);
                        if (pt.length() > 4) {
                            // Weighted (arrivals) series: the server says whether the day had enough trade.
                            weighted = true;
                            n = pt.optInt(4, 1) == 1 ? Math.max(n, MIN_REPORTS) : Math.min(n, MIN_REPORTS - 1);
                            Map<String, Double> tm = tons.get(d);
                            if (tm == null) {
                                tm = new HashMap<>();
                                tons.put(d, tm);
                            }
                            tm.put(c.toLowerCase(Locale.US), pt.optDouble(3, 0));
                        }
                        rc.put(c.toLowerCase(Locale.US), n);
                    }
                }
            }
        }
        latest = rows;
        lastDate = o.optString("last_date", maxDate(rows));
        if (!h.isEmpty()) {
            history = h;
            reports = cnt;
            dayTonnes = tons;
            serverHistory = true;
        }
        Map<String, Map<String, Rate>> dr = new HashMap<>();
        JSONObject r0 = o.optJSONObject("district_rate");
        if (r0 != null && r0.names() != null) {
            JSONArray cn = r0.names();
            for (int i = 0; i < cn.length(); i++) {
                JSONObject byD = r0.optJSONObject(cn.getString(i));
                if (byD == null || byD.names() == null) continue;
                Map<String, Rate> m = new HashMap<>();
                JSONArray dn = byD.names();
                for (int k = 0; k < dn.length(); k++) {
                    JSONArray pt = byD.optJSONArray(dn.getString(k));
                    if (pt == null || pt.length() < 3) continue;
                    Rate rt = new Rate();
                    rt.date = pt.optString(0);
                    rt.price = pt.optDouble(1, 0);
                    rt.tonnes = pt.optDouble(2, 0);
                    rt.mandis = pt.optInt(3, 0);
                    if (rt.price > 0) m.put(dn.getString(k), rt);
                }
                dr.put(cn.getString(i).toLowerCase(Locale.US), m);
            }
        }
        districtRates = dr;
        weightedSeries = weighted;
        sampleRecord = "server: " + o.optString("updated") + ", " + rows.size() + " rows, " + h.size() + " days";
        return true;
    }

    /** Old way: straight from data.gov.in with a key on this phone (admin fallback). */
    private void refreshDirect(Progress p) {
        // Newer crop table, if reachable (optional).
        for (String u : CROP_URLS) {
            if (u.isEmpty()) continue;
            try {
                String c = get(u, 15000);
                parseCrops(c);
                writeFile(new File(ctx.getFilesDir(), "crops.json"), c);
                break;
            } catch (Exception e) {
                note("crops download: " + e.getMessage());
            }
        }

        p.update("आज के भाव ला रहे हैं…");
        try {
            JSONArray recs = fetchAll(DAILY, stateFilters(DAILY), 3000);
            List<Price> prices = parseRecords(recs);
            if (!prices.isEmpty()) {
                mergeRecent(prices);
                addToHistory(prices);
            }
        } catch (Exception e) {
            note("today: " + e.getMessage());
        }

        // Older versions kept no per-mandi rows: fetch the last 10 days again once.
        if (!new File(ctx.getFilesDir(), "recent_ok").exists()) {
            List<String> days = wantedHistoryDays();
            for (int i = 0; i < Math.min(10, days.size()); i++) {
                //noinspection ResultOfMethodCallIgnored
                new File(histDir, days.get(i) + ".json").delete();
            }
            writeFile(new File(ctx.getFilesDir(), "recent_ok"), "1");
        }

        // History: fill missing days, newest first, a limited number per session.
        List<String> wanted = wantedHistoryDays();
        int done = 0, todo = 0;
        for (String d : wanted) if (!new File(histDir, d + ".json").exists()) todo++;
        for (String d : wanted) {
            File f = new File(histDir, d + ".json");
            if (f.exists()) continue;
            if (done >= 30) break;
            done++;
            p.update("पिछले भाव जोड़ रहे हैं (" + done + "/" + Math.min(todo, 30) + ")…");
            try {
                Map<String, String> filters = new LinkedHashMap<>(historyStateFilter());
                filters.put(historyDateField(), ddmmyyyy(d));
                JSONArray recs = fetchAll(HISTORY, filters, 2000);
                List<Price> prices = parseRecords(recs);
                List<Price> sameDay = new ArrayList<>();
                for (Price x : prices) if (d.equals(x.date)) sameDay.add(x);
                if (!prices.isEmpty() && sameDay.isEmpty()) note("history " + d + ": date filter ignored");
                writeFile(f, medians(sameDay).toString()); // an empty {} marks a day with no trading
                addToHistory(prices);
                mergeRecent(prices);
                Thread.sleep(1500); // be gentle: data.gov.in limits how fast one key may ask
            } catch (Exception e) {
                note("history " + d + ": " + e.getMessage());
                String m = String.valueOf(e.getMessage());
                if (m.contains("429")) break;          // asked to slow down: carry on next time
                if (done >= 3 && log.size() > 6) break; // the server is struggling; try again later
            }
        }
    }

    // ------------------------------------------------------------ data.gov.in

    private Map<String, String> dailyFilter;
    private Map<String, String> histFilter;
    private String histDateField;

    private Map<String, String> stateFilters(String resource) throws Exception {
        if (dailyFilter != null) return dailyFilter;
        String[] fields = {"state.keyword", "state", "State.keyword", "State"};
        Exception last = null;
        for (String f : fields) {
            try {
                Map<String, String> m = new LinkedHashMap<>();
                m.put("filters[" + f + "]", STATE);
                JSONObject o = call(resource, m, 1, 0);
                JSONArray r = o.optJSONArray("records");
                if (r != null && r.length() > 0) {
                    sampleRecord = r.getJSONObject(0).toString();
                    dailyFilter = m;
                    return m;
                }
                note("filter " + f + ": 0 records, " + o.optString("message"));
            } catch (Exception e) {
                last = e;
                note("filter " + f + ": " + e.getMessage());
            }
        }
        throw last != null ? last : new Exception("no filter worked");
    }

    private Map<String, String> historyStateFilter() throws Exception {
        if (histFilter != null) return histFilter;
        String[] fields = {"State.keyword", "State", "state.keyword", "state"};
        for (String f : fields) {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("filters[" + f + "]", STATE);
            JSONObject o = call(HISTORY, m, 1, 0);
            JSONArray r = o.optJSONArray("records");
            if (r != null && r.length() > 0) {
                JSONObject rec = r.getJSONObject(0);
                histDateField = rec.has("Arrival_Date") ? "Arrival_Date" : rec.has("arrival_date") ? "arrival_date" : "Arrival_Date";
                if (sampleRecord.isEmpty()) sampleRecord = rec.toString();
                histFilter = m;
                return m;
            }
        }
        throw new Exception("history: no state filter worked");
    }

    private String historyDateField() {
        return "filters[" + (histDateField == null ? "Arrival_Date" : histDateField) + "]";
    }

    private JSONArray fetchAll(String resource, Map<String, String> filters, int cap) throws Exception {
        JSONArray out = new JSONArray();
        int offset = 0, page = 500;
        while (offset < cap) {
            JSONObject o = call(resource, filters, page, offset);
            JSONArray r = o.optJSONArray("records");
            if (r == null || r.length() == 0) break;
            for (int i = 0; i < r.length(); i++) out.put(r.get(i));
            offset += page;
            if (offset >= o.optInt("total", 0)) break;
        }
        return out;
    }

    private JSONObject call(String resource, Map<String, String> filters, int limit, int offset) throws Exception {
        StringBuilder u = new StringBuilder(API).append(resource)
                .append("?api-key=").append(key())
                .append("&format=json&limit=").append(limit).append("&offset=").append(offset);
        for (Map.Entry<String, String> e : filters.entrySet()) {
            u.append('&').append(URLEncoder.encode(e.getKey(), "UTF-8"))
                    .append('=').append(URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        JSONObject o = new JSONObject(get(u.toString(), 30000));
        if (o.has("error") && !o.has("records")) throw new Exception("API: " + o.optString("error"));
        return o;
    }

    private static String get(String url, int timeout) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(timeout);
        con.setReadTimeout(timeout);
        con.setRequestProperty("User-Agent", "KhetNiti/1.0 (Android)");
        con.setRequestProperty("Accept", "application/json");
        int code = con.getResponseCode();
        if (code != 200) throw new Exception("HTTP " + code);
        try (InputStream in = con.getInputStream()) {
            return readAll(in);
        }
    }

    // ------------------------------------------------------------ parsing records

    private static String pick(JSONObject o, String... names) {
        for (String n : names) {
            String v = o.optString(n, "");
            if (!v.isEmpty() && !"null".equals(v)) return v.trim();
        }
        return "";
    }

    static List<Price> parseRecords(JSONArray recs) {
        List<Price> out = new ArrayList<>();
        for (int i = 0; i < recs.length(); i++) {
            JSONObject o = recs.optJSONObject(i);
            if (o == null) continue;
            Price p = new Price();
            p.district = pick(o, "district", "District");
            p.market = pick(o, "market", "Market");
            p.commodity = pick(o, "commodity", "Commodity");
            p.variety = pick(o, "variety", "Variety");
            p.date = isoDate(pick(o, "arrival_date", "Arrival_Date"));
            p.min = num(pick(o, "min_price", "Min_Price", "Min_x0020_Price"));
            p.max = num(pick(o, "max_price", "Max_Price", "Max_x0020_Price"));
            p.modal = num(pick(o, "modal_price", "Modal_Price", "Modal_x0020_Price"));
            if (p.market.isEmpty() || p.commodity.isEmpty() || p.modal <= 0 || p.date.isEmpty()) continue;
            out.add(p);
        }
        // Keep the newest row per market and commodity.
        Map<String, Price> best = new LinkedHashMap<>();
        for (Price p : out) {
            String k = p.market + "|" + p.commodity + "|" + p.date;
            Price b = best.get(k);
            if (b == null || p.modal > b.modal) best.put(k, p);
        }
        return new ArrayList<>(best.values());
    }

    private static double num(String s) {
        try {
            return Double.parseDouble(s.replace(",", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    static String isoDate(String s) {
        s = s.trim();
        try {
            if (s.matches("\\d{1,2}/\\d{1,2}/\\d{4}.*")) {
                String[] p = s.split("[/ ]");
                return String.format(Locale.US, "%04d-%02d-%02d", Integer.parseInt(p[2]), Integer.parseInt(p[1]), Integer.parseInt(p[0]));
            }
            if (s.matches("\\d{4}-\\d{2}-\\d{2}.*")) return s.substring(0, 10);
            if (s.matches("\\d{1,2}-\\d{1,2}-\\d{4}.*")) {
                String[] p = s.split("[- ]");
                return String.format(Locale.US, "%04d-%02d-%02d", Integer.parseInt(p[2]), Integer.parseInt(p[1]), Integer.parseInt(p[0]));
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String ddmmyyyy(String iso) {
        return iso.substring(8, 10) + "/" + iso.substring(5, 7) + "/" + iso.substring(0, 4);
    }

    private static String maxDate(List<Price> l) {
        String m = "";
        for (Price p : l) if (p.date.compareTo(m) > 0) m = p.date;
        return m;
    }

    // ------------------------------------------------------------ recent mandi rows (last ~10 days)

    private List<Price> loadRecent() {
        List<Price> out = new ArrayList<>();
        String t = readFile(new File(ctx.getFilesDir(), "recent.json"));
        if (t == null) return out;
        try {
            JSONArray a = new JSONArray(t);
            for (int i = 0; i < a.length(); i++) {
                JSONArray r = a.getJSONArray(i);
                Price p = new Price();
                p.district = r.getString(0);
                p.market = r.getString(1);
                p.commodity = r.getString(2);
                p.variety = r.getString(3);
                p.date = r.getString(4);
                p.min = r.getDouble(5);
                p.max = r.getDouble(6);
                p.modal = r.getDouble(7);
                out.add(p);
            }
        } catch (Exception e) {
            note("recent: " + e);
        }
        return out;
    }

    /** Adds rows, keeps the last 10 days, saves, and refreshes the "latest" view. */
    private synchronized void mergeRecent(List<Price> rows) {
        Map<String, Price> all = new LinkedHashMap<>();
        for (Price p : loadRecent()) all.put(p.market + "|" + p.commodity + "|" + p.date, p);
        for (Price p : rows) all.put(p.market + "|" + p.commodity + "|" + p.date, p);
        String newest = "";
        for (Price p : all.values()) if (p.date.compareTo(newest) > 0) newest = p.date;
        double cut = dayIndex(newest) - 10;
        JSONArray a = new JSONArray();
        List<Price> kept = new ArrayList<>();
        for (Price p : all.values()) {
            if (dayIndex(p.date) < cut) continue;
            kept.add(p);
            try {
                JSONArray r = new JSONArray();
                r.put(p.district).put(p.market).put(p.commodity).put(p.variety).put(p.date)
                        .put(p.min).put(p.max).put(p.modal);
                a.put(r);
            } catch (Exception ignored) {
            }
        }
        writeFile(new File(ctx.getFilesDir(), "recent.json"), a.toString());
        setLatest(kept);
    }

    /** Newest price per mandi and crop within the last 7 days. */
    private void setLatest(List<Price> rows) {
        String newest = maxDate(rows);
        double cut = newest.isEmpty() ? 0 : dayIndex(newest) - 7;
        Map<String, Price> best = new LinkedHashMap<>();
        for (Price p : rows) {
            if (dayIndex(p.date) < cut) continue;
            String k = p.market + "|" + p.commodity;
            Price b = best.get(k);
            if (b == null || p.date.compareTo(b.date) > 0) best.put(k, p);
        }
        latest = new ArrayList<>(best.values());
        lastDate = newest;
    }

    // ------------------------------------------------------------ history on the phone

    private static JSONObject medians(List<Price> prices) throws Exception {
        Map<String, List<Double>> by = new HashMap<>();
        for (Price p : prices) {
            String k = p.commodity.toLowerCase(Locale.US);
            List<Double> l = by.get(k);
            if (l == null) {
                l = new ArrayList<>();
                by.put(k, l);
            }
            l.add(p.modal);
        }
        JSONObject o = new JSONObject();
        for (Map.Entry<String, List<Double>> e : by.entrySet()) {
            List<Double> v = e.getValue();
            Collections.sort(v);
            o.put(e.getKey(), v.get(v.size() / 2));
        }
        return o;
    }

    private void addToHistory(List<Price> prices) {
        Map<String, List<Price>> byDate = new HashMap<>();
        for (Price p : prices) {
            List<Price> l = byDate.get(p.date);
            if (l == null) {
                l = new ArrayList<>();
                byDate.put(p.date, l);
            }
            l.add(p);
        }
        for (Map.Entry<String, List<Price>> e : byDate.entrySet()) {
            try {
                writeFile(new File(histDir, e.getKey() + ".json"), medians(e.getValue()).toString());
            } catch (Exception ignored) {
            }
        }
        loadHistory();
    }

    private void loadHistory() {
        TreeMap<String, Map<String, Double>> h = new TreeMap<>();
        File[] files = histDir.listFiles();
        if (files != null) for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".json") || name.length() != 15) continue;
            try {
                JSONObject o = new JSONObject(readFile(f));
                if (o.length() == 0) continue;
                Map<String, Double> m = new HashMap<>();
                JSONArray names = o.names();
                for (int i = 0; names != null && i < names.length(); i++) {
                    m.put(names.getString(i), o.getDouble(names.getString(i)));
                }
                h.put(name.substring(0, 10), m);
            } catch (Exception ignored) {
            }
        }
        history = h;
    }

    /** Last 14 days, then the 1st and 15th of each month back one year. */
    private static List<String> wantedHistoryDays() {
        List<String> out = new ArrayList<>();
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"));
        for (int i = 1; i <= 14; i++) {
            Calendar d = (Calendar) c.clone();
            d.add(Calendar.DAY_OF_YEAR, -i);
            out.add(iso(d));
        }
        Calendar m = (Calendar) c.clone();
        m.add(Calendar.DAY_OF_YEAR, -15);
        for (int i = 0; i < 24; i++) {
            Calendar d = (Calendar) m.clone();
            d.set(Calendar.DAY_OF_MONTH, d.get(Calendar.DAY_OF_MONTH) >= 15 ? 15 : 1);
            String s = iso(d);
            if (!out.contains(s)) out.add(s);
            m.add(Calendar.DAY_OF_YEAR, -15);
        }
        return out;
    }

    private static String iso(Calendar c) {
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    // ------------------------------------------------------------ files

    private String readAsset(String name) {
        try (InputStream in = ctx.getAssets().open(name)) {
            return readAll(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static String readFile(File f) {
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            return readAll(in);
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeFile(File f, String content) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toString("UTF-8");
    }

    private void note(String s) {
        log.add(s);
        while (log.size() > 40) log.remove(0);
    }

    // ------------------------------------------------------------ crop table

    private void parseCrops(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        Map<String, Crop> cs = new LinkedHashMap<>();
        List<Intercrop> ics = new ArrayList<>();
        // Costs were entered for one year; raise them each year after that.
        int baseYear = o.optInt("cost_base_year", 0);
        double costRate = o.optDouble("cost_inflation", 0);
        double priceRate = o.optDouble("price_inflation", 0);
        int years = baseYear > 0 ? Math.max(0, Calendar.getInstance().get(Calendar.YEAR) - baseYear) : 0;
        double costFactor = Math.pow(1 + costRate, years);
        double priceFactor = Math.pow(1 + priceRate, years);
        JSONArray a = o.getJSONArray("crops");
        for (int i = 0; i < a.length(); i++) {
            JSONObject j = a.getJSONObject(i);
            Crop c = new Crop();
            c.id = j.getString("id");
            c.hi = j.getString("hi");
            c.en = j.getString("en");
            c.type = j.optString("type");
            c.water = j.optString("water", "medium");
            c.notes = j.optString("notes", "");
            c.days = j.optInt("days", 100);
            c.yield = j.optDouble("yield", 0);
            c.cost = j.optDouble("cost", 0) * costFactor;
            c.landRent = j.optDouble("land_rent", 0) * costFactor;
            c.costSource = j.optString("cost_source", "");
            c.refPrice = j.optDouble("ref_price", 0) * priceFactor;
            c.risk = j.optDouble("risk", 0.4);
            JSONArray agm = j.optJSONArray("agm");
            if (agm != null) for (int k = 0; k < agm.length(); k++) c.agm.add(agm.getString(k));
            JSONArray soils = j.optJSONArray("soils");
            if (soils != null) for (int k = 0; k < soils.length(); k++) c.soils.add(soils.getString(k));
            c.sow.addAll(months(j.optJSONArray("sow")));
            c.harvest.addAll(months(j.optJSONArray("harvest")));
            cs.put(c.id, c);
        }
        JSONArray ic = o.optJSONArray("intercrops");
        if (ic != null) for (int i = 0; i < ic.length(); i++) {
            JSONObject j = ic.getJSONObject(i);
            Intercrop x = new Intercrop();
            x.main = j.getString("main");
            x.inter = j.getString("inter");
            x.season = j.optString("season");
            x.notes = j.optString("notes", "");
            x.mf = j.optDouble("mf", 0.9);
            x.inf = j.optDouble("if", 0.4);
            ics.add(x);
        }
        cropsDraft = o.optString("status", "").toUpperCase(Locale.US).contains("DRAFT");
        costBaseYear = baseYear;
        costInflation = costRate;
        priceInflation = priceRate;
        crops = cs;
        intercrops = ics;
    }

    private static List<int[]> months(JSONArray a) throws Exception {
        List<int[]> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONArray m = a.getJSONArray(i);
            int[] v = new int[m.length()];
            for (int k = 0; k < m.length(); k++) v[k] = m.getInt(k);
            out.add(v);
        }
        return out;
    }

    // ------------------------------------------------------------ queries

    /** All Haryana districts (canonical keys), whether or not they reported today. */
    List<String> districts() {
        List<String> out = Places.all();
        Collections.sort(out, (a, b) -> Places.hindi(a).compareTo(Places.hindi(b)));
        return out;
    }

    /** Number of mandi-crop prices for a district in the recent data. */
    int countFor(String district) {
        int n = 0;
        for (Price p : latest) if (Places.same(p.district, district)) n++;
        return n;
    }

    Crop cropFor(String commodity) {
        for (Crop c : crops.values()) for (String n : c.agm) if (n.equalsIgnoreCase(commodity)) return c;
        return null;
    }

    /** Statewide median price per day for a crop: [dayIndex, price, mandi reports (99 = unknown)]. */
    List<double[]> seriesFor(Crop c) {
        List<double[]> out = new ArrayList<>();
        Map<String, Map<String, Integer>> rc = reports;
        for (Map.Entry<String, Map<String, Double>> e : history.entrySet()) {
            double sum = 0;
            int n = 0, r = 0;
            boolean known = false;
            Map<String, Integer> day = rc.get(e.getKey());
            for (String name : c.agm) {
                String k = name.toLowerCase(Locale.US);
                Double v = e.getValue().get(k);
                if (v != null) {
                    sum += v;
                    n++;
                    Integer cnt = day == null ? null : day.get(k);
                    if (cnt != null) {
                        r += cnt;
                        known = true;
                    }
                }
            }
            if (n > 0) out.add(new double[]{dayIndex(e.getKey()), sum / n, known ? r : 99});
        }
        return out;
    }

    /** District rate for a crop (BBY method), or null. */
    Rate districtRate(Crop c, String district) {
        Rate best = null;
        for (String n : c.agm) {
            Map<String, Rate> m = districtRates.get(n.toLowerCase(Locale.US));
            if (m == null) continue;
            for (Map.Entry<String, Rate> e : m.entrySet()) {
                if (!Places.same(e.getKey(), district)) continue;
                if (best == null || e.getValue().date.compareTo(best.date) > 0) best = e.getValue();
            }
        }
        return best;
    }

    /** Tonnes that arrived in Haryana for this crop on a day (weighted series), or NaN. */
    double tonnesOn(Crop c, double dayIdx) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        cal.setTimeInMillis((long) dayIdx * 86400000L);
        String d = iso(cal);
        Map<String, Double> m = dayTonnes.get(d);
        if (m == null) return Double.NaN;
        double t = 0;
        boolean any = false;
        for (String n : c.agm) {
            Double v = m.get(n.toLowerCase(Locale.US));
            if (v != null) {
                t += v;
                any = true;
            }
        }
        return any ? t : Double.NaN;
    }

    /** Only days backed by enough mandi reports. */
    static List<double[]> reliable(List<double[]> s) {
        List<double[]> out = new ArrayList<>();
        for (double[] p : s) if (p.length < 3 || p[2] >= MIN_REPORTS) out.add(p);
        return out;
    }

    /** Months (0-11) that had trade only on thin days: shown to farmers as "low arrivals". */
    boolean[] thinMonths(Crop c) {
        boolean[] any = new boolean[12], good = new boolean[12], out = new boolean[12];
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        for (double[] p : seriesFor(c)) {
            cal.setTimeInMillis((long) p[0] * 86400000L);
            int m = cal.get(Calendar.MONTH);
            any[m] = true;
            if (p[2] >= MIN_REPORTS) good[m] = true;
        }
        for (int i = 0; i < 12; i++) out[i] = any[i] && !good[i];
        return out;
    }

    /** 12 monthly medians (NaN where unknown). */
    double[] monthlyFor(Crop c) {
        List<List<Double>> byMonth = new ArrayList<>();
        for (int i = 0; i < 12; i++) byMonth.add(new ArrayList<>());
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        for (double[] p : reliable(seriesFor(c))) {
            cal.setTimeInMillis((long) p[0] * 86400000L);
            byMonth.get(cal.get(Calendar.MONTH)).add(p[1]);
        }
        double[] out = new double[12];
        for (int i = 0; i < 12; i++) {
            List<Double> l = byMonth.get(i);
            if (l.isEmpty()) {
                out[i] = Double.NaN;
            } else {
                Collections.sort(l);
                out[i] = l.get(l.size() / 2);
            }
        }
        return out;
    }

    /** Days covered by the stored history for this crop. */
    int historyDays(Crop c) {
        List<double[]> s = seriesFor(c);
        if (s.size() < 2) return 0;
        return (int) (s.get(s.size() - 1)[0] - s.get(0)[0]);
    }

    int historyDayCount() {
        return history.size();
    }

    /** Coefficient of variation of the stored prices, or NaN if too few. */
    double volatility(Crop c) {
        List<double[]> s = reliable(seriesFor(c));
        if (s.size() < 12) return Double.NaN;
        double sum = 0, sq = 0;
        for (double[] p : s) sum += p[1];
        double mean = sum / s.size();
        for (double[] p : s) sq += (p[1] - mean) * (p[1] - mean);
        return mean > 0 ? Math.sqrt(sq / s.size()) / mean : Double.NaN;
    }

    static double dayIndex(String iso) {
        try {
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            c.clear();
            c.set(Integer.parseInt(iso.substring(0, 4)), Integer.parseInt(iso.substring(5, 7)) - 1,
                    Integer.parseInt(iso.substring(8, 10)));
            return Math.floor(c.getTimeInMillis() / 86400000.0);
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------ formatting

    static String rs(double v) {
        return "₹" + String.format(Locale.US, "%,.0f", v);
    }

    static String perKg(double perQuintal) {
        return "₹" + String.format(Locale.US, "%.1f", perQuintal / 100.0) + "/किलो";
    }

    static final String[] MONTH_SHORT = {"जन", "फर", "मार्च", "अप्रै", "मई", "जून", "जुला", "अग", "सितं", "अक्टू", "नवं", "दिसं"};
    private static final String[] MONTH_FULL = {"जनवरी", "फरवरी", "मार्च", "अप्रैल", "मई", "जून", "जुलाई", "अगस्त", "सितंबर", "अक्टूबर", "नवंबर", "दिसंबर"};

    static String dateHi(String iso) {
        if (iso == null || iso.length() < 10) return "";
        try {
            return Integer.parseInt(iso.substring(8, 10)) + " " + MONTH_FULL[Integer.parseInt(iso.substring(5, 7)) - 1];
        } catch (Exception e) {
            return iso;
        }
    }
}
