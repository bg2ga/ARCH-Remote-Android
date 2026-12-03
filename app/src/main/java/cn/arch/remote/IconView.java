package cn.arch.remote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Small dependency-free vector icons drawn at runtime. */
public final class IconView extends View {
    public enum Kind { CHAT, DESKTOP, SETTINGS, REFRESH }

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Kind kind;
    private int iconColor = Color.rgb(143, 163, 170);

    public IconView(Context context) {
        this(context, Kind.CHAT);
    }

    public IconView(Context context, Kind kind) {
        super(context);
        this.kind = kind;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1.8f));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(iconColor);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(iconColor);
        setWillNotDraw(false);
    }

    public void setIconColor(int color) {
        iconColor = color;
        stroke.setColor(color);
        fill.setColor(color);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;
        canvas.save();
        canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
        canvas.scale(size / 24f, size / 24f);
        switch (kind) {
            case CHAT: drawChat(canvas); break;
            case DESKTOP: drawDesktop(canvas); break;
            case SETTINGS: drawSettings(canvas); break;
            case REFRESH: drawRefresh(canvas); break;
        }
        canvas.restore();
    }

    private void drawChat(Canvas canvas) {
        canvas.drawRoundRect(new RectF(2.5f, 3.5f, 21.5f, 17.5f), 3.5f, 3.5f, stroke);
        path.reset();
        path.moveTo(7f, 17f);
        path.lineTo(6f, 21f);
        path.lineTo(11f, 17f);
        canvas.drawPath(path, stroke);
        canvas.drawCircle(8f, 10.5f, 1.1f, fill);
        canvas.drawCircle(12f, 10.5f, 1.1f, fill);
        canvas.drawCircle(16f, 10.5f, 1.1f, fill);
    }

    private void drawDesktop(Canvas canvas) {
        canvas.drawRoundRect(new RectF(2.5f, 3f, 21.5f, 16f), 2.5f, 2.5f, stroke);
        canvas.drawLine(12f, 16f, 12f, 20f, stroke);
        canvas.drawLine(8f, 20.5f, 16f, 20.5f, stroke);
        canvas.drawLine(6f, 7f, 6f, 12f, stroke);
        canvas.drawLine(9f, 7f, 9f, 12f, stroke);
        canvas.drawLine(12f, 7f, 12f, 12f, stroke);
    }

    private void drawSettings(Canvas canvas) {
        drawSlider(canvas, 6f, 8f);
        drawSlider(canvas, 12f, 16f);
        drawSlider(canvas, 18f, 11f);
    }

    private void drawSlider(Canvas canvas, float y, float knobX) {
        canvas.drawLine(3.5f, y, 20.5f, y, stroke);
        canvas.drawCircle(knobX, y, 2.2f, fill);
        canvas.drawCircle(knobX, y, 2.2f, stroke);
    }

    private void drawRefresh(Canvas canvas) {
        canvas.drawArc(new RectF(4f, 4f, 20f, 20f), -55f, 285f, false, stroke);
        path.reset();
        path.moveTo(17.5f, 2.5f);
        path.lineTo(21f, 6f);
        path.lineTo(17.5f, 9.5f);
        canvas.drawPath(path, stroke);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}