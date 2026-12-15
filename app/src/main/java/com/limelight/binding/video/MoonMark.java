package com.limelight.binding.video;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.View;

/** The completed splash disc, also used at library scale. */
public final class MoonMark extends View {
    public MoonMark(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onDraw(Canvas canvas) {
        drawDisc(canvas, getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) * .44f);
    }

    public static void drawDisc(Canvas canvas, float x, float y, float radius) {
        XrPanels.Logo.draw(canvas, x, y, radius, XrPanels.Logo.WEDGES, 0xffcbd5e1);
    }
}
