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
    /** where the last tap was, in pixels of the picture */
    private float tapX, tapY;
    /** the place to be shown in the middle once the sizes are known */
    @Nullable
    private float[] lookAt = null;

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
                tapX = (e.getX() - place.left()) / place.scale();
                tapY = (e.getY() - place.top()) / place.scale();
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

    private static final float LOOK = 2.5f;

    /** This place of the picture (in its pixels) enlarged, in the middle. */
    public void lookAt(float x, float y) {
        lookAt = new float[]{x, y};
        fit();
    }

    public float tapX() { return tapX; }

    public float tapY() { return tapY; }

    private void fit() {
        Drawable d = getDrawable();
        if (d == null || getWidth() == 0 || getHeight() == 0) return;
        place.sizes(getWidth(), getHeight(), d.getIntrinsicWidth(), d.getIntrinsicHeight());
        if (lookAt != null) {
            place.zoom(1 / ZoomPlace.LARGEST, 0, 0);   //whole again, then this part of it
            place.zoom(LOOK, 0, 0);
            place.move(getWidth() / 2f - place.left() - lookAt[0] * place.scale(), getHeight() / 2f - place.top() - lookAt[1] * place.scale());
            lookAt = null;
        }
        show();
    }

    private void show() {
        matrix.setScale(place.scale(), place.scale());
        matrix.postTranslate(place.left(), place.top());
        setImageMatrix(matrix);
    }
}
