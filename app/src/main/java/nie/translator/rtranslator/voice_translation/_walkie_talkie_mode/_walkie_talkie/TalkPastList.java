package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

/** The list of {@link TalkPast}: as high as its rows, but only up to a share of the screen; the sentence of now keeps the rest. */
public final class TalkPastList extends RecyclerView {
    private float share = 1;

    public TalkPastList(@NonNull Context context, @Nullable AttributeSet attrs) { super(context, attrs); }

    void setShare(float share) {
        if (this.share == share) return;
        this.share = share;
        requestLayout();
    }

    @Override
    protected void onMeasure(int width, int height) {
        if (MeasureSpec.getMode(height) == MeasureSpec.AT_MOST)
            height = MeasureSpec.makeMeasureSpec(Math.round(MeasureSpec.getSize(height) * share), MeasureSpec.AT_MOST);
        super.onMeasure(width, height);
    }
}
