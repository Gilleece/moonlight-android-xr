package com.limelight.binding.video;

import static com.limelight.ui.MoonColors.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;

import com.limelight.R;
import com.limelight.calibration.StreamHealth;
import com.limelight.calibration.StreamHealth.Finding;
import com.limelight.calibration.StreamHealth.Metric;
import com.limelight.calibration.StreamHealth.Stats;
import com.limelight.calibration.StreamHealth.Summary;
import com.limelight.preferences.StreamProfile;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Locale;

import static com.limelight.binding.video.XrShared.*;
import static com.limelight.calibration.StreamHealth.Metric.*;

/** Worker-owned settings sheet. Graph samples are immutable once in the ring. */
final class DiagnosticPanel {
    private static final int CYAN = 0xff56dff5;
    private static final Metric[] VIDEO = {RECEIVED, DECODED, RELEASED, RENDERED, DECODE_MS};
    private static final Metric[] LINK = {RTT, VARIATION, RTP, FRAMES, MBPS};
    private final Context context;
    private final Bitmap bitmap = Bitmap.createBitmap(COG_TEX_W, COG_TEX_H, Bitmap.Config.ARGB_8888);
    private final Canvas canvas = new Canvas(bitmap);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    final ByteBuffer pixels = ByteBuffer.allocateDirect(COG_TEX_W * COG_TEX_H * 4);
    int mask, serial;
    private Stats[] frozen;
    private int cursor;

    DiagnosticPanel(Context context) {
        this.context = context;
        canvas.translate(0, COG_TEX_H);
        canvas.scale(1, -1);
    }

    void live() { frozen = null; }

    void inspect(int action, StreamHealth health) {
        if (action == DIAG_CLEAR) live();
        else if (action == DIAG_PREV || action == DIAG_NEXT) {
            if (frozen == null) {
                frozen = health.series();
                cursor = frozen.length - 1;
            }
            cursor = Math.max(0, Math.min(frozen.length - 1, cursor + (action == DIAG_PREV ? -1 : 1)));
        }
    }

    private String word(int id) { return context.getString(id); }

    private void box(int x, int y, int w, int h, int color) {
        p.setColor(color);
        canvas.drawRoundRect(x, y, x + w, y + h, 13, 13, p);
    }

    private void text(String s, float x, float y, float width, float size, int color, boolean center) {
        p.setTextSize(size);
        p.setColor(color);
        p.setFakeBoldText(size >= 23);
        float length = p.measureText(s);
        if (length > width) p.setTextSize(size * width / length);
        p.setTextAlign(center ? Paint.Align.CENTER : Paint.Align.LEFT);
        canvas.drawText(s, x, y - (p.ascent() + p.descent()) * .5f, p);
    }

    private void button(int id, String label, boolean selected, boolean enabled) {
        boolean tab = id < DIAG_PREV;
        int w = tab ? DIAG_TAB_W : DIAG_BUTTON_W;
        int x = DIAG_X + w * (id - (tab ? DIAG_VIDEO : DIAG_PREV));
        int y = tab ? DIAG_TOP : DIAG_BOTTOM;
        if (id == DIAG_CLOSE) w = COG_TEX_W - DIAG_X - x;
        if (enabled) mask |= 1 << id;
        box(x + 4, y + 3, w - 8, DIAG_H - 6, selected ? ACTIVE : TILE);
        text(label, x + w / 2f, y + DIAG_H / 2f, w - 22, id == DIAG_CLOSE ? 36 : 23,
                enabled ? WHITE : 0xff798299, true);
    }

    private String label(Metric metric) {
        switch (metric) {
            case RECEIVED: return word(R.string.cal_received);
            case DECODED: return word(R.string.cal_decoded);
            case RELEASED: return "Surface";
            case RENDERED: return "~ " + word(R.string.diag_rendered);
            case DECODE_MS: return "MediaCodec · ms";
            case RTT: return "~ RTT · ms";
            case VARIATION: return "~ " + word(R.string.cal_variation) + " · ms";
            case FRAMES: return word(R.string.diag_gap) + " · %";
            case RTP: return "~ RTP ∆ · %";
            case MBPS: return "Video · Mbps";
            default: throw new AssertionError();
        }
    }

    private static String value(Metric m, double v) {
        if (Double.isNaN(v)) return "–";
        if ((m == RTP || m == FRAMES) && v > 0 && v < .01) return "<0.01";
        return String.format(Locale.US, m == RTP || m == FRAMES ? "%.2f" : "%.1f", v);
    }

    private void graph(Stats[] points, int selected, Metric m, int row, int target) {
        int y = 168 + row * 61;
        int color = row % 2 == 0 ? CYAN : LAVENDER;
        box(20, y - 28, 728, 56, TILE);
        text(label(m), 36, y, 188, 21, WHITE, false);
        double v = selected >= 0 ? points[selected].value(m) : Double.NaN;
        text(value(m, v), 286, y, 102, 26, color, true);
        double max = Math.max(1, target);
        for (Stats point : points) {
            double n = point.value(m);
            if (!Double.isNaN(n)) max = Math.max(max, Math.ceil(n));
        }
        text(String.valueOf((int)max), 706, y - 12, 66, 16, MUTED, true);
        text("0", 706, y + 12, 66, 16, MUTED, true);
        float last = Float.NaN;
        for (int i = 0; i < StreamHealth.CAPACITY; i++) {
            float x = 360 + i * 5;
            if (i % 10 == 9) {
                p.setColor(0xff45506a);
                p.setStrokeWidth(1);
                canvas.drawLine(x, y - 18, x, y + 18, p);
            }
            int n = i - (StreamHealth.CAPACITY - points.length);
            if (n < 0) continue;
            float next = y + 18 - (float)(36 * points[n].value(m) / max);
            if (n == selected && frozen != null) {
                p.setColor(GOLD);
                p.setStrokeWidth(2);
                canvas.drawLine(x, y - 24, x, y + 24, p);
            }
            if (!Float.isNaN(next)) {
                p.setColor(color);
                p.setStrokeWidth(3);
                if (!Float.isNaN(last)) canvas.drawLine(x - 5, last, x, next, p);
                if (n == selected || Float.isNaN(last)) canvas.drawCircle(x, next, n == selected ? 5 : 2, p);
            }
            last = next;
        }
    }

    private int advice(Finding f) {
        switch (f) {
            case IDLE: return R.string.diag_idle;
            case NETWORK: return R.string.diag_link;
            case DECODE: return R.string.diag_decode;
            case PACING: return R.string.diag_pace;
            case RENDER: return R.string.diag_render;
            case SOURCE: return R.string.diag_source;
            case INCOMPLETE: return R.string.diag_incomplete;
            case STABLE: return R.string.cal_good;
            default: return R.string.conn_starting;
        }
    }

    private void details(Summary s, Stats recent, int count, boolean usb) {
        boolean history = recent == null;
        Finding f = history ? s.finding : recent.finding(s.fps);
        for (int column = 0; column < 2; column++) {
            int x = 20 + column * 368;
            box(x, 140, 360, 188, TILE);
            for (int i = 0; i < 5; i++) {
                Metric m = (column == 0 ? VIDEO : LINK)[i];
                text(label(m), x + 16, 162 + i * 36, 223, 20, MUTED, false);
                text(value(m, history ? s.value(m) : recent.value(m)), x + 299, 162 + i * 36, 106,
                        23, column == 0 ? CYAN : LAVENDER, true);
            }
        }
        String origin = word(s.base == StreamProfile.Base.PC ? R.string.profile_pc : R.string.xrl_global);
        if (s.game) origin += " + " + word(R.string.profile_title);
        text(origin + "   ·   " + s.requestWidth + "×" + s.requestHeight + "   " + s.requestFps
                + " FPS   " + s.launchKbps / 1000f + " Mbps", 384, 353, 710, 21, WHITE, true);
        box(20, 378, 728, 94, 0xff2e2948);
        p.setTextSize(23);
        p.setFakeBoldText(true);
        String tip = usb && !history && f == Finding.NETWORK
                ? word(R.string.cal_network) + " · " + word(R.string.slow_connection_msg).replace('\n', ' ')
                : word(advice(f));
        List<String> lines = XrPanels.wrap(tip, p, 684);
        for (int i = 0; i < lines.size(); i++) {
            text(lines.get(i), 384, 425 + 27 * (i - (lines.size() - 1) * .5f), 694, 23,
                    f == Finding.STABLE ? CYAN : GOLD, true);
        }
        text((history ? s.ms / 1000 : Math.min(count, 5)) + " s   ·   FPS   ·   "
                + word(R.string.diag_displayed) + "  –     " + word(R.string.diag_legend),
                384, 495, 710, 19, MUTED, true);
    }

    void draw(int page, StreamHealth health, List<Summary> history, int index,
              boolean confirm, int message, boolean canSave, String route) {
        mask = 0;
        bitmap.eraseColor(0);
        box(0, 0, COG_TEX_W, COG_TEX_H, 0xff101225);
        button(DIAG_VIDEO, "FPS", page == DIAG_VIDEO, true);
        button(DIAG_LINK, word(R.string.diag_network), page == DIAG_LINK, true);
        button(DIAG_ADVICE, word(R.string.diag_advice), page == DIAG_ADVICE, true);
        button(DIAG_HISTORY, word(R.string.diag_history), page == DIAG_HISTORY, true);
        button(DIAG_DECK, word(R.string.deck_title), false, true);
        button(DIAG_CLOSE, "×", false, true);

        boolean past = page == DIAG_HISTORY;
        boolean graph = page == DIAG_VIDEO || page == DIAG_LINK;
        Summary s = past ? (history.isEmpty() ? null : history.get(index)) : health.summary();
        if (s == null) {
            text(word(canSave ? R.string.diag_empty : R.string.diag_error), 384, 300, 700, 26, MUTED, true);
        } else {
            text(page == DIAG_LINK && route != null ? route : s.mode(), 32, 110, 505, 23, WHITE, false);
            String status = past ? (index + 1) + " / " + history.size()
                    : frozen == null ? "●  " + word(R.string.diag_live) : "Ⅱ   −" + (frozen.length - 1 - cursor) + " s";
            text(status, 645, 110, 180, 22, past || frozen == null ? CYAN : GOLD, true);
            Stats[] points = frozen == null ? health.series() : frozen;
            int selected = frozen == null ? points.length - 1 : cursor;
            if (graph) {
                for (int i = 0; i < 5; i++) {
                    graph(points, selected, (page == DIAG_VIDEO ? VIDEO : LINK)[i], i,
                            page == DIAG_VIDEO && i < 4 ? s.fps : 0);
                }
                text("60 s     ·     " + word(R.string.diag_legend) + "     ·     "
                        + word(R.string.diag_displayed) + "  –", 384, 475, 710, 20, MUTED, true);
            } else details(s, past ? null : health.recent(), points.length, route != null && route.startsWith("USB"));
            if (past || graph) {
                button(DIAG_PREV, "◀", false, past ? index > 0 : selected > 0);
                button(DIAG_NEXT, "▶", false, past ? index + 1 < history.size() : selected + 1 < points.length);
                button(DIAG_CLEAR, word(past ? (confirm ? R.string.diag_confirm : R.string.diag_clear)
                        : R.string.diag_live), confirm, past || frozen != null);
            }
            button(DIAG_COPY, word(R.string.diag_copy), true, s.ms > 0);
        }
        if (message == 0 && page == DIAG_LINK && route != null && frozen == null) {
            Finding link = health.recent().linkFinding();
            int label = link == Finding.NETWORK ? R.string.cal_network : advice(link);
            text(word(label), 384, 531, 710, 21, link == Finding.STABLE ? CYAN : GOLD, true);
        } else {
            text(word(message == 0 ? R.string.diag_private : message), 384, 531, 710, 20,
                    message == 0 ? MUTED : GOLD, true);
        }
        pixels.clear();
        bitmap.copyPixelsToBuffer(pixels);
        pixels.flip();
    }
}
