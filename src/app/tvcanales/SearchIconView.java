package app.tvcanales;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/** Lupa chica, dibujada a mano para no depender de recursos. */
public class SearchIconView extends View {

    private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

    public SearchIconView(Context context) {
        super(context);
        background.setColor(Color.argb(110, 0, 0, 0));
        stroke.setColor(Color.WHITE);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        setAlpha(0.85f);
        setClickable(true);
        setContentDescription("Buscar canal");
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        canvas.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, background);

        stroke.setStrokeWidth(w * 0.075f);
        float cx = w * 0.46f;
        float cy = h * 0.46f;
        float r = w * 0.17f;
        canvas.drawCircle(cx, cy, r, stroke);
        float d = r * 0.7071f;
        canvas.drawLine(cx + d, cy + d, w * 0.73f, h * 0.73f, stroke);
    }
}
