package app.khetniti;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Builds three crop plans (conservative, balanced, aggressive) for one season,
 * from the crop table and the mandi price history.
 */
final class Planner {

    static final String RABI = "rabi", ZAID = "zaid", KHARIF = "kharif";

    static final class Input {
        double acres = 2;
        String soil = "loam";       // sandy | sandy loam | loam | clay loam
        String water = "good";      // good | drip | limited
        String season = nextSeason();
        boolean orchard = false;
    }

    static final class Option {
        String title;
        final List<Data.Crop> crops = new ArrayList<>();
        double revenue, cost, profit, risk;  // per acre; cost is CACP Cost C2
        double rent;                          // rental value of owned land inside cost
        String note = "";
        boolean intercrop;
        int[] harvestMonths = new int[0];
    }

    static final class Line {
        double acres;
        Option option;
    }

    static final class Plan {
        String key, title, subtitle;
        final List<Line> lines = new ArrayList<>();
        double cost, revenue, profit, low, high;
        double rent; // rental value of owned land included in cost
    }

    private final Data data;

    Planner(Data data) {
        this.data = data;
    }

    // ------------------------------------------------------------ seasons

    static String seasonOf(int sowMonth) {
        if (sowMonth == 2 || sowMonth == 3) return ZAID;
        if (sowMonth >= 4 && sowMonth <= 7) return KHARIF;
        return RABI;
    }

    /** The season whose sowing comes next (or is happening now). */
    static String nextSeason() {
        int m = Calendar.getInstance().get(Calendar.MONTH) + 1;
        if (m >= 8 && m <= 11) return RABI;
        if (m == 12 || m == 1 || m == 2 || m == 3) return ZAID;
        return KHARIF;
    }

    // ------------------------------------------------------------ economics

    /** Index of the crop's sowing window that falls in this season, or -1. */
    private static int window(Data.Crop c, String season) {
        for (int i = 0; i < c.sow.size(); i++) {
            int[] s = c.sow.get(i);
            if (s.length > 0 && seasonOf(s[0]).equals(season)) return i;
        }
        return -1;
    }

    private static int[] harvestFor(Data.Crop c, int w) {
        if (c.harvest.isEmpty()) return new int[0];
        return c.harvest.get(Math.min(w < 0 ? 0 : w, c.harvest.size() - 1));
    }

    /** Expected price at harvest: price history where we have it, blended with the table's typical price. */
    double expectedPrice(Data.Crop c, int[] harvestMonths) {
        double[] m = data.monthlyFor(c);
        double sum = 0;
        int n = 0;
        for (int hm : harvestMonths) {
            if (hm >= 1 && hm <= 12 && !Double.isNaN(m[hm - 1])) {
                sum += m[hm - 1];
                n++;
            }
        }
        if (n == 0) return c.refPrice;
        double hist = sum / n;
        double w = Math.min(1.0, data.historyDays(c) / 365.0) * ((double) n / Math.max(1, harvestMonths.length));
        return w * hist + (1 - w) * c.refPrice;
    }

    double risk(Data.Crop c) {
        double v = data.volatility(c);
        if (Double.isNaN(v)) return c.risk;
        return 0.5 * c.risk + 0.5 * Math.min(0.9, v);
    }

    private boolean suits(Data.Crop c, Input in) {
        if (!c.soils.isEmpty() && !c.soils.contains(in.soil)) return false;
        return !("limited".equals(in.water) && "high".equals(c.water));
    }

    private double yieldOf(Data.Crop c, Input in) {
        double y = c.yield;
        if ("drip".equals(in.water)) y *= 1.10;      // drip: steadier moisture, a bit more yield
        if ("limited".equals(in.water)) y *= 0.85;
        return y;
    }

    // ------------------------------------------------------------ options

    List<Option> options(Input in) {
        List<Option> out = new ArrayList<>();
        for (Data.Crop c : data.crops.values()) {
            if (c.perennial()) continue;
            int w = window(c, in.season);
            if (w < 0 || !suits(c, in)) continue;
            Option o = new Option();
            o.crops.add(c);
            o.title = c.hi;
            o.harvestMonths = harvestFor(c, w);
            double price = expectedPrice(c, o.harvestMonths);
            o.revenue = yieldOf(c, in) * price;
            o.rent = c.landRent;
            o.cost = c.cost + c.landRent;
            o.profit = o.revenue - o.cost;
            o.risk = risk(c);
            out.add(o);
        }
        // Intercrops: main + companion in the same field.
        for (Data.Intercrop ic : data.intercrops) {
            Data.Crop main = data.crops.get(ic.main), inter = data.crops.get(ic.inter);
            if (main == null || inter == null) continue;
            if (!ic.season.isEmpty() && !ic.season.equals(in.season)) continue;
            if (!suits(inter, in)) continue;
            Option o = new Option();
            o.intercrop = true;
            int wi = window(inter, in.season);
            int[] hi = harvestFor(inter, wi);
            double revI = ic.inf * yieldOf(inter, in) * expectedPrice(inter, hi);
            double costI = 0.6 * ic.inf * inter.cost;
            if (main.perennial()) {
                if (!in.orchard || !suits(main, in)) continue;
                // Young orchard: no fruit yet, so this season earns from the intercrop only.
                o.title = main.hi + " का बाग़ + " + inter.hi;
                o.crops.add(main);
                o.crops.add(inter);
                o.harvestMonths = hi;
                o.revenue = revI;
                o.rent = inter.landRent;
                o.cost = costI + 0.3 * main.cost + inter.landRent;
                o.risk = risk(inter) * 0.9;
                o.note = "फल 3–5 साल बाद; तब तक बीच की फसल से आमदनी";
            } else {
                int wm = window(main, in.season);
                if (wm < 0 || !suits(main, in)) continue;
                int[] hm = harvestFor(main, wm);
                double revM = ic.mf * yieldOf(main, in) * expectedPrice(main, hm);
                o.title = main.hi + " + " + inter.hi;
                o.crops.add(main);
                o.crops.add(inter);
                o.harvestMonths = hm;
                o.revenue = revM + revI;
                o.rent = main.landRent; // one field, one rent
                o.cost = main.cost + costI + main.landRent;
                double rm = risk(main), ri = risk(inter);
                o.risk = (o.revenue > 0 ? (rm * revM + ri * revI) / o.revenue : rm) * 0.85; // spread lowers risk
                o.note = "अंतरफसल: " + ic.notes;
            }
            o.profit = o.revenue - o.cost;
            out.add(o);
        }
        return out;
    }

    // ------------------------------------------------------------ plans

    List<Plan> plans(Input in) {
        List<Option> opts = options(in);
        List<Plan> out = new ArrayList<>();
        out.add(build(in, opts, "conservative",
                "सुरक्षित योजना",
                "कम जोखिम, कई फसलें, स्थिर आमदनी",
                1.8, in.acres < 1 ? new double[]{0.5, 0.5} : new double[]{0.35, 0.35, 0.30}, true));
        out.add(build(in, opts, "balanced",
                "संतुलित योजना",
                "अच्छा मुनाफ़ा, सीमित जोखिम",
                1.0, in.acres < 1 ? new double[]{0.6, 0.4} : new double[]{0.5, 0.3, 0.2}, false));
        out.add(build(in, opts, "aggressive",
                "आक्रामक योजना",
                "सबसे ज़्यादा अनुमानित मुनाफ़ा, ज़्यादा जोखिम",
                0.0, in.acres < 1 ? new double[]{1.0} : new double[]{0.7, 0.3}, false));
        return out;
    }

    private Plan build(Input in, List<Option> opts, String key, String title, String subtitle,
                       double riskWeight, double[] shares, boolean preferSafe) {
        List<Option> ranked = new ArrayList<>();
        for (Option o : opts) {
            if (o.profit <= 0 && riskWeight > 0) continue;
            // The safe plan leaves out crops whose own prices swing a lot (e.g. garlic, tomato).
            if (preferSafe && !o.crops.isEmpty() && risk(o.crops.get(o.crops.size() > 1 && o.crops.get(0).perennial() ? 1 : 0)) >= 0.5) continue;
            ranked.add(o);
        }
        Collections.sort(ranked, (a, b) -> Double.compare(score(b, riskWeight, preferSafe), score(a, riskWeight, preferSafe)));

        List<Option> picked = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Option o : ranked) {
            if (picked.size() >= shares.length) break;
            boolean clash = false;
            for (Data.Crop c : o.crops) if (used.contains(c.id)) clash = true;
            if (clash) continue;
            picked.add(o);
            for (Data.Crop c : o.crops) used.add(c.id);
        }

        Plan p = new Plan();
        p.key = key;
        p.title = title;
        p.subtitle = subtitle;
        if (picked.isEmpty()) return p;

        double shareSum = 0;
        for (int i = 0; i < picked.size(); i++) shareSum += shares[i];
        double left = in.acres;
        for (int i = 0; i < picked.size(); i++) {
            Line l = new Line();
            l.option = picked.get(i);
            if (i == picked.size() - 1) {
                l.acres = Math.max(0, left);
            } else {
                l.acres = Math.max(0.25, Math.round(in.acres * shares[i] / shareSum * 4) / 4.0);
                left -= l.acres;
            }
            if (l.acres <= 0) continue;
            p.lines.add(l);
            Option o = l.option;
            p.cost += o.cost * l.acres;
            p.rent += o.rent * l.acres;
            p.revenue += o.revenue * l.acres;
            p.low += (o.revenue * (1 - o.risk) - o.cost) * l.acres;
            p.high += (o.revenue * (1 + 0.6 * o.risk) - o.cost) * l.acres;
        }
        p.profit = p.revenue - p.cost;
        return p;
    }

    private static double score(Option o, double riskWeight, boolean preferSafe) {
        double s = o.profit * (1 - riskWeight * o.risk);
        if (preferSafe && o.intercrop) s *= 1.10;
        return s;
    }
}
