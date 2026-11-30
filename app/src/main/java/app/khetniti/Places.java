package app.khetniti;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Haryana districts: Hindi names, aliases used by Agmarknet, and HQ coordinates. */
final class Places {

    private Places() { }

    private static final Map<String, String> HI = new HashMap<>();
    private static final Map<String, double[]> AT = new HashMap<>();
    private static final Map<String, String> ALIAS = new HashMap<>();
    private static final java.util.List<String> ALL = new java.util.ArrayList<>();

    private static void d(String key, String hi, double lat, double lon, String... aliases) {
        HI.put(key, hi);
        ALL.add(key);
        AT.put(key, new double[]{lat, lon});
        ALIAS.put(key, key);
        for (String a : aliases) ALIAS.put(a, key);
    }

    static {
        d("ambala", "अंबाला", 30.378, 76.776);
        d("bhiwani", "भिवानी", 28.793, 76.139);
        d("charkhi dadri", "चरखी दादरी", 28.592, 76.271, "dadri", "charkhidadri");
        d("faridabad", "फरीदाबाद", 28.408, 77.317);
        d("fatehabad", "फतेहाबाद", 29.516, 75.455);
        d("gurugram", "गुरुग्राम", 28.459, 77.026, "gurgaon");
        d("hisar", "हिसार", 29.149, 75.721, "hissar");
        d("jhajjar", "झज्जर", 28.607, 76.657);
        d("jind", "जींद", 29.316, 76.316);
        d("kaithal", "कैथल", 29.801, 76.399);
        d("karnal", "करनाल", 29.686, 76.990);
        d("kurukshetra", "कुरुक्षेत्र", 29.969, 76.878);
        d("mahendragarh", "महेंद्रगढ़", 28.044, 76.105, "narnaul", "mahendragarh-narnaul", "mahendragarh narnaul");
        d("nuh", "नूंह", 28.104, 77.002, "mewat");
        d("palwal", "पलवल", 28.144, 77.326);
        d("panchkula", "पंचकूला", 30.694, 76.860);
        d("panipat", "पानीपत", 29.391, 76.963);
        d("rewari", "रेवाड़ी", 28.198, 76.619);
        d("rohtak", "रोहतक", 28.895, 76.606);
        d("sirsa", "सिरसा", 29.536, 75.028);
        d("sonipat", "सोनीपत", 28.993, 77.016, "sonepat");
        d("yamunanagar", "यमुनानगर", 30.129, 77.268, "yamuna nagar");
    }

    private static String key(String district) {
        if (district == null) return "";
        String k = district.trim().toLowerCase(Locale.US);
        String a = ALIAS.get(k);
        return a != null ? a : k;
    }

    /** All 22 districts, by their canonical key. */
    static java.util.List<String> all() {
        return new java.util.ArrayList<>(ALL);
    }

    /** True if two spellings name the same district (e.g. Hissar and Hisar). */
    static boolean same(String a, String b) {
        return key(a).equals(key(b));
    }

    /** Hindi name, or the original if unknown. */
    static String hindi(String district) {
        String h = HI.get(key(district));
        return h != null ? h : district;
    }

    static double[] at(String district) {
        return AT.get(key(district));
    }

    static double km(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371, dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }

    /** Road distance is longer than straight-line; 1.3x is a fair rule of thumb. */
    static double kmBetween(String d1, String d2) {
        double[] a = at(d1), b = at(d2);
        if (a == null || b == null) return 999;
        return km(a[0], a[1], b[0], b[1]) * 1.3;
    }

    /** Nearest district (from the given list) to a point. */
    static String nearest(double lat, double lon, java.util.List<String> among) {
        String best = null;
        double bestKm = Double.MAX_VALUE;
        for (String d : among) {
            double[] p = at(d);
            if (p == null) continue;
            double k = km(lat, lon, p[0], p[1]);
            if (k < bestKm) {
                bestKm = k;
                best = d;
            }
        }
        return best;
    }
}
