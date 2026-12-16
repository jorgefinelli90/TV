package app.tvcanales;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/** Botón de menú (tres rayitas), dibujado a mano igual que la lupa. */
public class MenuIconView extends View {

    private final Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

    public MenuIconView(Context context) {
        super(context);
        background.setColor(Color.argb(110, 0, 0, 0));
        stroke.setColor(Color.WHITE);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        setAlpha(0.85f);
        setClickable(true);
        setContentDescription("Menú");
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth();
        float h = getHeight();
        canvas.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, background);
        stroke.setStrokeWidth(w * 0.075f);
        float x1 = w * 0.30f;
        float x2 = w * 0.70f;
        canvas.drawLine(x1, h * 0.36f, x2, h * 0.36f, stroke);
        canvas.drawLine(x1, h * 0.50f, x2, h * 0.50f, stroke);
        canvas.drawLine(x1, h * 0.64f, x2, h * 0.64f, stroke);
    }
}
