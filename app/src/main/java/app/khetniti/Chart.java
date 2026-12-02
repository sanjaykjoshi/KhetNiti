package app.khetniti;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Two simple charts: a price line over time, and 12 monthly bars. */
final class Chart extends View {

    private static final int GREEN = 0xFF2F2A85; // indigo (name kept)
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    private List<double[]> points = new ArrayList<>();
    private double[] bars;
    private int highlightMonth = -1;

    Chart(Context c) {
        super(c);
        dp = getResources().getDisplayMetrics().density;
        line.setColor(GREEN);
        line.setStrokeWidth(2.5f * dp);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        text.setColor(0xFF55546B);
        text.setTextSize(11 * getResources().getDisplayMetrics().scaledDensity);
        grid.setColor(0xFFD9D8E4);
        grid.setStrokeWidth(dp);
    }

    void showLine(List<double[]> pts) {
        points = pts;
        bars = null;
        invalidate();
    }

    void showBars(double[] monthly, int highlight) {
        bars = monthly;
        highlightMonth = highlight;
        points = new ArrayList<>();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (bars != null) drawBars(c);
        else drawLine(c);
    }

    private void drawLine(Canvas c) {
        float w = getWidth(), h = getHeight();
        float left = 52 * dp, right = w - 8 * dp, top = 10 * dp, bottom = h - 22 * dp;
        if (points.size() < 2) {
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText("अभी काफ़ी आँकड़े नहीं", w / 2, h / 2, text);
            return;
        }
        double minX = points.get(0)[0], maxX = points.get(points.size() - 1)[0];
        double minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (double[] p : points) {
            minY = Math.min(minY, p[1]);
            maxY = Math.max(maxY, p[1]);
        }
        double pad = Math.max(50, (maxY - minY) * 0.12);
        minY = Math.max(0, minY - pad);
        maxY += pad;
        if (maxX == minX) maxX = minX + 1;

        text.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i <= 3; i++) {
            double v = minY + (maxY - minY) * i / 3.0;
            float y = (float) (bottom - (bottom - top) * i / 3.0);
            c.drawLine(left, y, right, y, grid);
            c.drawText(String.format(Locale.US, "%,.0f", v), left - 6 * dp, y + 4 * dp, text);
        }

        Path path = new Path();
        Path area = new Path();
        for (int i = 0; i < points.size(); i++) {
            double[] p = points.get(i);
            float x = (float) (left + (right - left) * (p[0] - minX) / (maxX - minX));
            float y = (float) (bottom - (bottom - top) * (p[1] - minY) / (maxY - minY));
            if (i == 0) {
                path.moveTo(x, y);
                area.moveTo(x, bottom);
            }
            path.lineTo(x, y);
            area.lineTo(x, y);
            if (i == points.size() - 1) area.lineTo(x, bottom);
        }
        area.close();
        fill.setColor(0x222F2A85);
        c.drawPath(area, fill);
        c.drawPath(path, line);

        text.setTextAlign(Paint.Align.LEFT);
        c.drawText(label(minX), left, h - 6 * dp, text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(label(maxX), right, h - 6 * dp, text);
    }

    private static String label(double day) {
        java.util.Calendar cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        cal.setTimeInMillis((long) (day * 86400000L));
        return cal.get(java.util.Calendar.DAY_OF_MONTH) + " " + Data.MONTH_SHORT[cal.get(java.util.Calendar.MONTH)];
    }

    private void drawBars(Canvas c) {
        float w = getWidth(), h = getHeight();
        float left = 6 * dp, right = w - 6 * dp, top = 18 * dp, bottom = h - 22 * dp;
        double max = 0;
        for (double v : bars) if (!Double.isNaN(v)) max = Math.max(max, v);
        float slot = (right - left) / 12f;
        text.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 12; i++) {
            float cx = left + slot * (i + 0.5f);
            c.drawText(Data.MONTH_SHORT[i], cx, h - 6 * dp, text);
            double v = bars[i];
            if (Double.isNaN(v) || max <= 0) {
                fill.setColor(0xFFE9E8F5);
                c.drawRect(cx - slot * 0.32f, bottom - 3 * dp, cx + slot * 0.32f, bottom, fill);
                continue;
            }
            float bh = (float) ((bottom - top) * v / max);
            fill.setColor(i == highlightMonth ? 0xFFEC8A2C : GREEN);
            c.drawRect(cx - slot * 0.32f, bottom - bh, cx + slot * 0.32f, bottom, fill);
        }
        if (max <= 0) {
            c.drawText("महीनेवार आँकड़े इकट्ठा हो रहे हैं", w / 2, h / 2, text);
        }
        line.setColor(Color.TRANSPARENT);
        line.setColor(GREEN);
    }
}
