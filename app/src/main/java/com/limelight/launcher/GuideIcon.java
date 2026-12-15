package com.limelight.launcher;

import static com.limelight.ui.MoonColors.*;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** Line drawings in a 64-unit square, shared by both libraries. */
final class GuideIcon extends Drawable {
    private final WhatsNew.Topic topic;

    GuideIcon(WhatsNew.Topic topic) {
        this.topic = topic;
    }

    @Override public void draw(Canvas c) {
        c.save();
        c.translate(getBounds().left, getBounds().top);
        c.scale(getBounds().width() / 64f, getBounds().height() / 64f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3.5f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(LAVENDER);
        switch (topic) {
            case LIBRARY:
                c.drawRoundRect(17, 10, 47, 54, 5, 5, p);
                line(c, p, 10, 16, 6, 16, 6, 48, 10, 48);
                line(c, p, 54, 16, 58, 16, 58, 48, 54, 48);
                p.setColor(GOLD);
                line(c, p, 28, 24, 39, 32, 28, 40, 28, 24);
                break;
            case PROFILE:
                for (int i = 0; i < 3; i++) {
                    int x = i == 1 ? 44 : 20, y = 15 + 17 * i;
                    p.setColor(LAVENDER);
                    c.drawLine(9, y, x - 6, y, p);
                    c.drawLine(x + 6, y, 55, y, p);
                    p.setColor(GOLD);
                    c.drawCircle(x, y, 5, p);
                }
                break;
            case DESKTOP:
                c.drawRoundRect(20, 16, 44, 48, 3, 3, p);
                p.setColor(GOLD);
                line(c, p, 13, 16, 4, 11, 4, 53, 13, 48, 13, 16);
                line(c, p, 51, 16, 60, 11, 60, 53, 51, 48, 51, 16);
                break;
            case CALIBRATION:
                c.drawArc(7, 11, 57, 61, 155, 230, false, p);
                c.rotate(90, 32, 36);
                for (int i = 0; i < 5; i++) {
                    c.drawLine(32, 14, 32, 18, p);
                    c.rotate(-45, 32, 36);
                }
                c.rotate(135, 32, 36);
                p.setColor(GOLD);
                c.drawCircle(32, 36, 4, p);
                c.drawLine(35, 33, 48, 20, p);
                break;
            case AIM:
                c.drawCircle(32, 32, 19, p);
                for (int i = 0; i < 4; i++) {
                    c.drawLine(32, 5, 32, 20, p);
                    c.rotate(90, 32, 32);
                }
                p.setColor(GOLD);
                c.drawCircle(32, 32, 3, p);
                break;
            case PAD:
                Path pad = new Path();
                pad.moveTo(20, 15);
                pad.lineTo(44, 15);
                pad.cubicTo(55, 15, 64, 51, 54, 51);
                pad.quadTo(49, 51, 41, 42);
                pad.lineTo(23, 42);
                pad.quadTo(15, 51, 10, 51);
                pad.cubicTo(0, 51, 9, 15, 20, 15);
                c.drawPath(pad, p);
                c.drawLine(15, 29, 27, 29, p);
                c.drawLine(21, 23, 21, 35, p);
                p.setColor(GOLD);
                c.drawCircle(40, 32, 1.6f, p);
                c.drawCircle(47, 25, 1.6f, p);
                break;
            case DECK:
                for (int i = 0; i < 9; i++) {
                    int x = 9 + i % 3 * 17, y = 9 + i / 3 * 17;
                    p.setColor(i == 4 ? GOLD : LAVENDER);
                    c.drawRoundRect(x, y, x + 11, y + 11, 3, 3, p);
                }
                break;
            case DIAGNOSTICS:
                c.drawRoundRect(6, 11, 58, 53, 7, 7, p);
                p.setColor(GOLD);
                line(c, p, 13, 34, 21, 34, 27, 22, 34, 43, 42, 29, 46, 34, 51, 34);
                break;
            case RECOVERY:
                c.drawArc(10, 10, 54, 54, 34, 286, false, p);
                line(c, p, 37, 14, 51, 14, 51, 3);
                p.setColor(GOLD);
                line(c, p, 22, 32, 30, 40, 43, 25);
                break;
            case USB:
                c.drawRoundRect(19, 21, 45, 43, 5, 5, p);
                line(c, p, 23, 20, 23, 7, 41, 7, 41, 20);
                line(c, p, 32, 43, 32, 50, 39, 57, 51, 57);
                p.setColor(GOLD);
                c.drawLine(27, 31, 37, 31, p);
                break;
            case COMFORT:
                line(c, p, 20, 14, 23, 5, 41, 5, 44, 14);
                line(c, p, 20, 50, 23, 59, 41, 59, 44, 50);
                c.drawRoundRect(14, 14, 50, 50, 10, 10, p);
                p.setColor(GOLD);
                line(c, p, 32, 22, 32, 32, 40, 36);
                break;
            case DEPTH:
                line(c, p, 6, 32, 32, 45, 58, 32);
                line(c, p, 6, 43, 32, 56, 58, 43);
                p.setColor(GOLD);
                line(c, p, 6, 21, 32, 8, 58, 21, 32, 34, 6, 21);
                break;
        }
        c.restore();
    }

    private static void line(Canvas c, Paint p, int... points) {
        Path path = new Path();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        c.drawPath(path, p);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
