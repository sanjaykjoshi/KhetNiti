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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Prices (data/app.json) and the crop table (data/crops.json), downloaded and cached. */
final class Data {

    static final String BASE = "https://raw.githubusercontent.com/sanjaykjoshi/khetniti/main/data/";

    // ------------------------------------------------------------ models

    static final class Crop {
        String id, hi, en, type, water, notes;
        List<String> agm = new ArrayList<>();
        List<String> soils = new ArrayList<>();
        List<int[]> sow = new ArrayList<>();
        List<int[]> harvest = new ArrayList<>();
        int days;
        double yield, cost, refPrice, risk;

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
    }

    // ------------------------------------------------------------ state

    final Map<String, Crop> crops = new LinkedHashMap<>();
    final List<Intercrop> intercrops = new ArrayList<>();
    final List<Price> latest = new ArrayList<>();
    final Map<String, List<double[]>> series = new HashMap<>();   // commodity -> [dayIndex, price]
    final Map<String, double[]> monthly = new HashMap<>();        // commodity -> 12 values (NaN if none)
    final Map<String, String> commodityToCrop = new HashMap<>();  // agmarknet name (lower) -> crop id
    String lastDate = "";
    String updated = "";
    int daysOfHistory;
    boolean cropsDraft;

    private final Context ctx;

    Data(Context c) {
        ctx = c.getApplicationContext();
    }

    // ------------------------------------------------------------ loading

    /** Reads whatever is cached. Returns true if prices are available. */
    boolean loadCached() {
        try {
            String crops = read("crops.json");
            if (crops != null) parseCrops(crops);
            String app = read("app.json");
            if (app != null) parseApp(app);
        } catch (Exception ignored) {
        }
        return !latest.isEmpty();
    }

    /** Blocking download of both files. Throws if neither could be fetched. */
    void refresh() throws Exception {
        Exception last = null;
        try {
            String c = download(BASE + "crops.json");
            parseCrops(c);
            write("crops.json", c);
        } catch (Exception e) {
            last = e;
        }
        try {
            String a = download(BASE + "app.json");
            parseApp(a);
            write("app.json", a);
            last = null;
        } catch (Exception e) {
            if (latest.isEmpty()) last = e;
        }
        if (last != null) throw last;
    }

    private static String download(String url) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url + "?t=" + System.currentTimeMillis() / 600000).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(30000);
        con.setRequestProperty("User-Agent", "KhetNiti/1.0");
        if (con.getResponseCode() != 200) throw new Exception("HTTP " + con.getResponseCode());
        try (InputStream in = con.getInputStream()) {
            return readAll(in);
        }
    }

    private String read(String name) {
        File f = new File(ctx.getFilesDir(), name);
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            return readAll(in);
        } catch (Exception e) {
            return null;
        }
    }

    private void write(String name, String content) {
        try (FileOutputStream out = new FileOutputStream(new File(ctx.getFilesDir(), name))) {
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

    // ------------------------------------------------------------ parsing

    private synchronized void parseCrops(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        cropsDraft = o.optString("status", "").toUpperCase(Locale.US).contains("DRAFT");
        crops.clear();
        intercrops.clear();
        commodityToCrop.clear();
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
            c.cost = j.optDouble("cost", 0);
            c.refPrice = j.optDouble("ref_price", 0);
            c.risk = j.optDouble("risk", 0.4);
            JSONArray agm = j.optJSONArray("agm");
            if (agm != null) for (int k = 0; k < agm.length(); k++) {
                c.agm.add(agm.getString(k));
                commodityToCrop.put(agm.getString(k).toLowerCase(Locale.US), c.id);
            }
            JSONArray soils = j.optJSONArray("soils");
            if (soils != null) for (int k = 0; k < soils.length(); k++) c.soils.add(soils.getString(k));
            c.sow.addAll(months(j.optJSONArray("sow")));
            c.harvest.addAll(months(j.optJSONArray("harvest")));
            crops.put(c.id, c);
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
            intercrops.add(x);
        }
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

    private synchronized void parseApp(String json) throws Exception {
        JSONObject o = new JSONObject(json);
        lastDate = o.optString("last_date", "");
        updated = o.optString("updated", "");
        daysOfHistory = o.optInt("days_of_history", 0);
        latest.clear();
        JSONArray l = o.optJSONArray("latest");
        if (l != null) for (int i = 0; i < l.length(); i++) {
            JSONArray r = l.getJSONArray(i);
            Price p = new Price();
            p.district = r.getString(0);
            p.market = r.getString(1);
            p.commodity = r.getString(2);
            p.variety = r.optString(3, "");
            p.date = r.getString(4);
            p.min = r.optDouble(5, 0);
            p.max = r.optDouble(6, 0);
            p.modal = r.optDouble(7, 0);
            latest.add(p);
        }
        series.clear();
        JSONObject s = o.optJSONObject("series");
        if (s != null) {
            JSONArray names = s.names();
            if (names != null) for (int i = 0; i < names.length(); i++) {
                String c = names.getString(i);
                JSONArray pts = s.getJSONArray(c);
                List<double[]> list = new ArrayList<>();
                for (int k = 0; k < pts.length(); k++) {
                    JSONArray p = pts.getJSONArray(k);
                    list.add(new double[]{dayIndex(p.getString(0)), p.getDouble(1)});
                }
                series.put(c.toLowerCase(Locale.US), list);
            }
        }
        monthly.clear();
        JSONObject m = o.optJSONObject("monthly");
        if (m != null) {
            JSONArray names = m.names();
            if (names != null) for (int i = 0; i < names.length(); i++) {
                String c = names.getString(i);
                JSONArray v = m.getJSONArray(c);
                double[] arr = new double[12];
                for (int k = 0; k < 12; k++) arr[k] = v.isNull(k) ? Double.NaN : v.getDouble(k);
                monthly.put(c.toLowerCase(Locale.US), arr);
            }
        }
    }

    /** Days since 1970-01-01 for "YYYY-MM-DD". */
    static double dayIndex(String iso) {
        try {
            int y = Integer.parseInt(iso.substring(0, 4));
            int mo = Integer.parseInt(iso.substring(5, 7));
            int d = Integer.parseInt(iso.substring(8, 10));
            java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
            c.clear();
            c.set(y, mo - 1, d);
            return Math.floor(c.getTimeInMillis() / 86400000.0);
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------ queries

    synchronized List<String> districts() {
        List<String> out = new ArrayList<>();
        for (Price p : latest) if (!out.contains(p.district)) out.add(p.district);
        Collections.sort(out, (a, b) -> Places.hindi(a).compareTo(Places.hindi(b)));
        return out;
    }

    Crop cropFor(String commodity) {
        String id = commodityToCrop.get(commodity.toLowerCase(Locale.US));
        return id == null ? null : crops.get(id);
    }

    /** Statewide daily median series for a crop, merged across its Agmarknet names. */
    synchronized List<double[]> seriesFor(Crop c) {
        Map<Double, List<Double>> byDay = new HashMap<>();
        for (String n : c.agm) {
            List<double[]> s = series.get(n.toLowerCase(Locale.US));
            if (s == null) continue;
            for (double[] p : s) {
                List<Double> l = byDay.get(p[0]);
                if (l == null) {
                    l = new ArrayList<>();
                    byDay.put(p[0], l);
                }
                l.add(p[1]);
            }
        }
        List<double[]> out = new ArrayList<>();
        for (Map.Entry<Double, List<Double>> e : byDay.entrySet()) {
            double sum = 0;
            for (double v : e.getValue()) sum += v;
            out.add(new double[]{e.getKey(), sum / e.getValue().size()});
        }
        Collections.sort(out, (a, b) -> Double.compare(a[0], b[0]));
        return out;
    }

    /** 12 monthly medians (NaN where unknown). */
    synchronized double[] monthlyFor(Crop c) {
        double[] out = new double[12];
        java.util.Arrays.fill(out, Double.NaN);
        for (String n : c.agm) {
            double[] m = monthly.get(n.toLowerCase(Locale.US));
            if (m == null) continue;
            for (int i = 0; i < 12; i++) if (Double.isNaN(out[i]) && !Double.isNaN(m[i])) out[i] = m[i];
        }
        return out;
    }

    /** Coefficient of variation of the daily series, or NaN if too short. */
    double volatility(Crop c) {
        List<double[]> s = seriesFor(c);
        if (s.size() < 45) return Double.NaN;
        double sum = 0, sq = 0;
        for (double[] p : s) sum += p[1];
        double mean = sum / s.size();
        for (double[] p : s) sq += (p[1] - mean) * (p[1] - mean);
        return mean > 0 ? Math.sqrt(sq / s.size()) / mean : Double.NaN;
    }

    // ------------------------------------------------------------ formatting

    static String rs(double v) {
        return "₹" + String.format(Locale.US, "%,.0f", v);
    }

    static String perKg(double perQuintal) {
        return "₹" + String.format(Locale.US, "%.1f", perQuintal / 100.0) + "/किलो";
    }

    static String dateHi(String iso) {
        if (iso == null || iso.length() < 10) return "";
        String[] m = {"जनवरी", "फरवरी", "मार्च",
                "अप्रैल", "मई", "जून", "जुलाई",
                "अगस्त", "सितंबर", "अक्टूबर",
                "नवंबर", "दिसंबर"};
        try {
            int mo = Integer.parseInt(iso.substring(5, 7));
            int d = Integer.parseInt(iso.substring(8, 10));
            return d + " " + m[mo - 1];
        } catch (Exception e) {
            return iso;
        }
    }

    static final String[] MONTH_SHORT = {"जन", "फर", "मार्च", "अप्रै",
            "मई", "जून", "जुला", "अग", "सितं",
            "अक्टू", "नवं", "दिसं"};
}
