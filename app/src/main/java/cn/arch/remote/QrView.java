package cn.arch.remote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

final class QrView extends View {
    private boolean[][] matrix = new boolean[0][0];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);

    QrView(Context context) {
        super(context);
        setBackgroundColor(Color.WHITE);
        background.setColor(Color.WHITE);
        paint.setColor(Color.rgb(11, 17, 21));
        setContentDescription("设备配对二维码");
    }

    void setMatrix(boolean[][] value) {
        matrix = value == null ? new boolean[0][0] : value;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawRect(0, 0, getWidth(), getHeight(), background);
        int size = matrix.length;
        if (size == 0) return;
        float quiet = Math.min(getWidth(), getHeight()) * 0.08f;
        float available = Math.min(getWidth(), getHeight()) - quiet * 2f;
        float cell = available / size;
        float startX = (getWidth() - available) / 2f;
        float startY = (getHeight() - available) / 2f;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < matrix[y].length; x++) {
                if (!matrix[y][x]) continue;
                float left = startX + x * cell;
                float top = startY + y * cell;
                canvas.drawRect(left, top, left + cell + 0.5f, top + cell + 0.5f, paint);
            }
        }
    }
}
