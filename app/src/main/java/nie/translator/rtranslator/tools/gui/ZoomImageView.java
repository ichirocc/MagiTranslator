package nie.translator.rtranslator.tools.gui;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageView;

/** A picture that two fingers enlarge and one moves ({@link ZoomPlace}); a tap is a click. */
public class ZoomImageView extends AppCompatImageView {
    private final ZoomPlace place = new ZoomPlace();
    private final Matrix matrix = new Matrix();
    private final ScaleGestureDetector fingers;
    private final GestureDetector finger;

    public ZoomImageView(@NonNull Context context) {
        super(context);
        setScaleType(ScaleType.MATRIX);
        setClickable(true);
        fingers = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(@NonNull ScaleGestureDetector d) {
                place.zoom(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                show();
                return true;
            }
        });
        fingers.setQuickScaleEnabled(false);   //a double tap is two taps
        finger = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(@NonNull MotionEvent e) {
                return true;
            }

            @Override
            public boolean onScroll(@Nullable MotionEvent from, @NonNull MotionEvent to, float dx, float dy) {
                place.move(-dx, -dy);
                show();
                return true;
            }

            @Override
            public boolean onSingleTapUp(@NonNull MotionEvent e) {
                performClick();
                return true;
            }
        });
        finger.setIsLongpressEnabled(false);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        fingers.onTouchEvent(event);
        finger.onTouchEvent(event);
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    @Override
    public void setImageDrawable(@Nullable Drawable drawable) {
        super.setImageDrawable(drawable);
        if (place != null) fit();   //null: called by the constructor of the class above
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        fit();
    }

    private void fit() {
        Drawable d = getDrawable();
        if (d == null || getWidth() == 0 || getHeight() == 0) return;
        place.sizes(getWidth(), getHeight(), d.getIntrinsicWidth(), d.getIntrinsicHeight());
        show();
    }

    private void show() {
        matrix.setScale(place.scale(), place.scale());
        matrix.postTranslate(place.left(), place.top());
        setImageMatrix(matrix);
    }
}
