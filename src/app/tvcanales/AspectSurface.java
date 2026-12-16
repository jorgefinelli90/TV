package app.tvcanales;

import android.content.Context;
import android.view.SurfaceView;

/** SurfaceView que mantiene la proporción del video (con barras negras si hace falta), en vertical y en horizontal. */
public class AspectSurface extends SurfaceView {

    private int videoWidth;
    private int videoHeight;

    public AspectSurface(Context context) {
        super(context);
    }

    public void setVideoSize(int width, int height) {
        if (width > 0 && height > 0 && (width != videoWidth || height != videoHeight)) {
            videoWidth = width;
            videoHeight = height;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int maxW = MeasureSpec.getSize(widthSpec);
        int maxH = MeasureSpec.getSize(heightSpec);
        if (videoWidth == 0 || videoHeight == 0) {
            setMeasuredDimension(maxW, maxH);
            return;
        }
        float videoRatio = (float) videoWidth / videoHeight;
        int w = maxW;
        int h = Math.round(maxW / videoRatio);
        if (h > maxH) {
            h = maxH;
            w = Math.round(maxH * videoRatio);
        }
        setMeasuredDimension(w, h);
    }
}
