package nie.translator.rtranslator.voice_translation._text_translation;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** Over the camera's picture (PhotoGuideActivity): its frame, a bar where text is cut, and the slant of the lines beside a level one. */
public class PhotoGuideView extends View {
    private static final int GOOD = 0xFF4CD964, NOT_YET = 0xFFFFB020;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private PhotoGuide.Look look;
    private PhotoGuide.Advice advice;
    private int held;

    public PhotoGuideView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);   //the words say it
    }

    void show(PhotoGuide.Look look, PhotoGuide.Advice advice, int held) {
        this.look = look;
        this.advice = advice;
        this.held = held;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (look == null) return;
        float dp = getResources().getDisplayMetrics().density, w = getWidth(), h = getHeight();
        paint.setColor(advice == PhotoGuide.Advice.GOOD ? GOOD : NOT_YET);
        paint.setStrokeWidth(3 * dp);
        canvas.drawRect(1.5f * dp, 1.5f * dp, w - 1.5f * dp, h - 1.5f * dp, paint);
        if (advice == PhotoGuide.Advice.CUT) {
            float bar = 12 * dp, half = bar / 2;
            paint.setStrokeWidth(bar);
            for (int side = 0; side < 4; side++) {
                if (!look.cut[side]) continue;
                switch (PhotoGuide.onScreen(side, held)) {
                    case PhotoGuide.TOP: canvas.drawLine(0, half, w, half, paint); break;
                    case PhotoGuide.RIGHT: canvas.drawLine(w - half, 0, w - half, h, paint); break;
                    case PhotoGuide.BOTTOM: canvas.drawLine(0, h - half, w, h - half, paint); break;
                    default: canvas.drawLine(half, 0, half, h, paint);
                }
            }
        }
        if (advice == PhotoGuide.Advice.TILTED) {
            float long2 = Math.min(w, h) * 0.35f;
            canvas.save();
            canvas.rotate(-held, w / 2, h / 2);
            paint.setColor(0xFFFFFFFF);
            paint.setStrokeWidth(2 * dp);
            canvas.drawLine(w / 2 - long2, h / 2, w / 2 + long2, h / 2, paint);
            canvas.rotate((float) look.tilt, w / 2, h / 2);
            paint.setColor(NOT_YET);
            paint.setStrokeWidth(5 * dp);
            canvas.drawLine(w / 2 - long2, h / 2, w / 2 + long2, h / 2, paint);
            canvas.restore();
        }
    }
}
