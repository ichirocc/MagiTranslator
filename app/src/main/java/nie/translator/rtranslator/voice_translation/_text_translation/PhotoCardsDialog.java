package nie.translator.rtranslator.voice_translation._text_translation;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.Alternatives;
import nie.translator.rtranslator.jane.ReviewReason;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.gui.AlternativesSheet;
import nie.translator.rtranslator.tools.gui.AppFontScale;
import nie.translator.rtranslator.tools.gui.GuiTools;
import nie.translator.rtranslator.tools.gui.ReviewBox;
import nie.translator.rtranslator.tools.gui.Sheets;
import nie.translator.rtranslator.tools.gui.ZoomImageView;
import nie.translator.rtranslator.voice_translation.FullScreenTextActivity;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;

/**
 * Setting recordCards: the record table of a photo as cards ({@link PhotoCards}), one for each entry, and beside them the
 * photo with the translation on it. Without cards that are certain only the photo, and the reason. Nothing is kept: it goes
 * with the photo. What it shows and what changes comes from the text screen ({@link Host}).
 */
final class PhotoCardsDialog extends Dialog {
    enum Act { PHOTO, MISREAD }

    interface Host {
        /** null: the photo has no table that is certain */
        @Nullable
        List<PhotoCards.Card> cards();
        /** the photo with the translation on it, now or when it is drawn; null when it cannot be */
        void overlay(Consumer<Bitmap> then);
        /** another translation for one part of the text; false when the text is no longer this one */
        boolean replace(int part, String shown, String translation);
        /** how many likely misreadings are offered */
        int misread();
        /** something the text screen does, after this one has closed */
        void act(Act act);
    }

    private final Activity activity;
    private final Global global;
    private final byte[] jpeg;
    private final CustomLocale from, to;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean closed = new AtomicBoolean(false);
    /** how trying again stands, by the part of the text */
    private final Map<Integer, ReviewBox.Try> tries = new HashMap<>();
    private final List<View> cardViews = new ArrayList<>(), toCheck = new ArrayList<>();
    private int checked = -1;
    private boolean photoShown = false, translated = true, drawing = false;
    @Nullable
    private Bitmap original = null, overlay = null;

    private ScrollView scroll;
    private LinearLayout list;
    private TextView reviewBar, tabCards, tabPhoto;
    private FrameLayout photoPane;
    private ZoomImageView image;
    private TextView switchButton;

    PhotoCardsDialog(@NonNull Activity activity, @NonNull Global global, @NonNull byte[] jpeg, @NonNull CustomLocale from, @NonNull CustomLocale to, @NonNull Host host) {
        super(activity, R.style.MagiFullScreenDialog);
        this.activity = activity;
        this.global = global;
        this.jpeg = jpeg;
        this.from = from;
        this.to = to;
        this.host = host;
    }

    void open(boolean photoFirst) {
        View content = getLayoutInflater().inflate(R.layout.dialog_photo_cards, null);
        setContentView(content);
        if (getWindow() != null) getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        scroll = content.findViewById(R.id.cards_scroll);
        list = content.findViewById(R.id.cards_list);
        reviewBar = content.findViewById(R.id.cards_review);
        tabCards = content.findViewById(R.id.cards_tab_cards);
        tabPhoto = content.findViewById(R.id.cards_tab_photo);
        photoPane = content.findViewById(R.id.cards_photo);
        switchButton = content.findViewById(R.id.cards_switch);
        image = new ZoomImageView(activity);
        image.setContentDescription(activity.getString(R.string.photo_cards_tab_photo));
        photoPane.addView(image, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        image.setOnClickListener(v -> photoTapped());
        switchButton.setOnClickListener(v -> switchPicture());
        tabCards.setOnClickListener(v -> show(false));
        tabPhoto.setOnClickListener(v -> show(true));
        reviewBar.setOnClickListener(v -> nextToCheck());
        content.findViewById(R.id.cards_close).setOnClickListener(v -> dismiss());
        content.findViewById(R.id.cards_text).setOnClickListener(v -> dismiss());
        content.findViewById(R.id.cards_take).setOnClickListener(v -> leaveFor(Act.PHOTO));
        content.findViewById(R.id.cards_misread).setOnClickListener(v -> leaveFor(Act.MISREAD));
        boolean cards = host.cards() != null;
        content.findViewById(R.id.cards_tabs).setVisibility(cards ? View.VISIBLE : View.INVISIBLE);
        content.findViewById(R.id.cards_none).setVisibility(cards ? View.GONE : View.VISIBLE);
        misreadChanged();
        fill();
        show(photoFirst || !cards);
        show();
    }

    @Override
    public void dismiss() {
        closed.set(true);   //ends a translation being made again
        if (image != null) image.setImageDrawable(null);
        super.dismiss();
    }

    private void leaveFor(Act act) {
        dismiss();
        host.act(act);
    }

    /** the search for misreadings ended while this is open */
    void misreadChanged() {
        View button = findViewById(R.id.cards_misread);
        if (button != null) button.setVisibility(host.misread() > 0 ? View.VISIBLE : View.GONE);
    }

    // ===== the cards =====

    private void fill() {
        list.removeAllViews();
        cardViews.clear();
        toCheck.clear();
        List<PhotoCards.Card> cards = host.cards();
        LayoutInflater inflater = getLayoutInflater();
        if (cards != null) for (PhotoCards.Card card : cards) {
            View view = inflater.inflate(R.layout.component_photo_card, list, false);
            TextView head = view.findViewById(R.id.card_head), kind = view.findViewById(R.id.card_kind);
            head.setText(card.outside ? activity.getString(R.string.photo_cards_outside)
                    : (card.time.isEmpty() ? activity.getString(R.string.photo_cards_no_time) : card.time) + (card.who.isEmpty() ? "" : "　" + card.who));
            if (!card.kind.isEmpty()) {
                kind.setText(card.kindTranslation.isEmpty() ? card.kind : card.kind + " / " + card.kindTranslation);
                kind.setVisibility(View.VISIBLE);
            }
            LinearLayout items = view.findViewById(R.id.card_items);
            for (PhotoCards.Item item : card.items) items.addView(item(inflater, items, item));
            cardViews.add(view);
            list.addView(view);
        }
        reviewBar.setText(activity.getString(R.string.photo_cards_review, toCheck.size()));
        showBar();
    }

    private void showBar() {
        reviewBar.setVisibility(!photoShown && !toCheck.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private View item(LayoutInflater inflater, ViewGroup parent, PhotoCards.Item item) {
        View view = inflater.inflate(R.layout.component_photo_item, parent, false);
        TextView heading = view.findViewById(R.id.item_heading), source = view.findViewById(R.id.item_source), translation = view.findViewById(R.id.item_translation);
        View actions = view.findViewById(R.id.item_actions);
        float scale = AppFontScale.of(activity);
        source.setTextSize(TypedValue.COMPLEX_UNIT_PX, source.getTextSize() * scale);
        translation.setTextSize(TypedValue.COMPLEX_UNIT_PX, translation.getTextSize() * scale);
        source.setTextLocale(from.getLocale());
        translation.setTextLocale(to.getLocale());
        if (!item.heading.isEmpty()) {
            heading.setText(item.heading);
            heading.setVisibility(View.VISIBLE);
        }
        SpannableStringBuilder said = new SpannableStringBuilder(item.source), shown = new SpannableStringBuilder(item.translation);
        if (item.review) {
            ReviewReason reason = ReviewReason.marked(from.getLanguage(), to.getLanguage(), item.source, item.translation);
            int red = GuiTools.getColor(activity, R.attr.colorError), room = Math.round(12 * activity.getResources().getDisplayMetrics().density);
            ReviewBox.mark(said, reason.source, red);
            ReviewBox.mark(shown, reason.target, red);
            TextView head = view.findViewById(R.id.review_head);
            head.setText(ReviewBox.title(reason));
            head.setVisibility(View.VISIBLE);
            view.setBackgroundResource(R.drawable.review_frame);
            view.findViewById(R.id.item_body).setPaddingRelative(room, 0, room, 0);
            toCheck.add(view);
        }
        source.setText(said);
        translation.setText(shown);
        translation.setVisibility(item.translation.isEmpty() ? View.GONE : View.VISIBLE);
        view.findViewById(R.id.item_missing).setVisibility(item.missing ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.item_cut).setVisibility(item.cut ? View.VISIBLE : View.GONE);
        if (item.review || item.missing) {
            actions.setVisibility(View.VISIBLE);
            ReviewBox.actions(actions, tries.getOrDefault(item.part, ReviewBox.Try.NONE), offered(item), () -> again(item), () -> large(item.source, from));
        }
        view.setOnClickListener(v -> choices(item));
        return view;
    }

    /** one line of its own that can be translated again */
    private boolean offered(PhotoCards.Item item) {
        return item.part >= 0 && Alternatives.offered(from.getLanguage(), to.getLanguage(), item.source);
    }

    /** The next one to be checked at the top, round and round. */
    private void nextToCheck() {
        if (toCheck.isEmpty()) return;
        checked = (checked + 1) % toCheck.size();
        scrollTo(toCheck.get(checked));
    }

    private void scrollTo(View view) {
        scroll.post(() -> {
            if (!view.isAttachedToWindow()) return;   //filled anew in the meantime
            android.graphics.Rect at = new android.graphics.Rect(0, 0, view.getWidth(), view.getHeight());
            list.offsetDescendantRectToMyCoords(view, at);
            scroll.smoothScrollTo(0, Math.max(0, at.top - Math.round(12 * activity.getResources().getDisplayMetrics().density)));
        });
    }

    private void again(PhotoCards.Item item) {
        final Translator translator = global.getTranslator();
        if (translator == null || tries.get(item.part) == ReviewBox.Try.RUNNING) return;
        tries.put(item.part, ReviewBox.Try.RUNNING);
        fill();
        Thread work = new Thread(() -> {
            final String t = translator.translateAgain(item.source, from.getLanguage(), to.getLanguage(), item.translation, closed::get);
            main.post(() -> {
                if (closed.get()) return;
                tries.put(item.part, t == null ? ReviewBox.Try.BUSY : t.isEmpty() ? ReviewBox.Try.FAILED : ReviewBox.Try.NONE);
                if (t == null || t.isEmpty()) fill();
                else replace(item, t);
            });
        }, "review_again");
        work.setDaemon(true);
        work.start();
    }

    private void replace(PhotoCards.Item item, String translation) {
        if (closed.get()) return;
        if (host.replace(item.part, item.translation, translation)) {   //drawn again when it is looked at
            overlay = null;
            drawing = false;   //one being drawn is of the lines before: it does not come
        }
        fill();
        if (photoShown) draw();
    }

    private void choices(PhotoCards.Item item) {
        final List<Runnable> does = new ArrayList<>();
        List<CharSequence> titles = new ArrayList<>();
        if (!item.translation.isEmpty()) {
            titles.add(activity.getString(R.string.photo_cards_translation_large));
            does.add(() -> large(item.translation, to));
        }
        titles.add(activity.getString(R.string.review_source_large));
        does.add(() -> large(item.source, from));
        titles.add(activity.getString(R.string.photo_cards_place));
        does.add(() -> {
            show(true);
            float[] b = item.piece.box();
            image.lookAt((b[0] + b[2]) / 2, (b[1] + b[3]) / 2);
        });
        if (!item.translation.isEmpty() && offered(item)) {
            titles.add(activity.getString(R.string.alternatives_title));
            does.add(() -> AlternativesSheet.show(activity, global, item.source, from.getLanguage(), to.getLanguage(), item.translation, chosen -> {
                tries.remove(item.part);
                replace(item, chosen);
            }));
        }
        titles.add(activity.getString(R.string.photo_cards_copy));
        does.add(() -> {
            ClipboardManager board = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (board != null) board.setPrimaryClip(ClipData.newPlainText("text", item.translation.isEmpty() ? item.source : item.source + "\n" + item.translation));
        });
        Sheets.choices(activity, item.source, null, titles.toArray(new CharSequence[0]), null, null, -1, true, i -> { if (!closed.get()) does.get(i).run(); });
    }

    private void large(String text, CustomLocale language) {
        Intent intent = new Intent(activity, FullScreenTextActivity.class);
        intent.putExtra(FullScreenTextActivity.EXTRA_TEXT, text);
        intent.putExtra(FullScreenTextActivity.EXTRA_LANGUAGE, language);
        activity.startActivity(intent);
    }

    // ===== the photo =====

    private void show(boolean photo) {
        photoShown = photo;
        tabCards.setSelected(!photo);
        tabPhoto.setSelected(photo);
        scroll.setVisibility(photo ? View.GONE : View.VISIBLE);
        photoPane.setVisibility(photo ? View.VISIBLE : View.GONE);
        showBar();
        if (photo) draw();
    }

    /** The picture as asked for: the photo itself until the translation is drawn on it. */
    private void draw() {
        if (original == null) original = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (original == null) return;
        boolean ask = overlay == null && translated && !drawing;
        if (ask) drawing = true;
        if (ask) host.overlay(drawn -> {
            if (closed.get()) return;
            drawing = false;
            overlay = drawn;
            if (drawn == null) {
                translated = false;
                Toast.makeText(activity, R.string.photo_overlay_failed, Toast.LENGTH_SHORT).show();
            }
            picture();
        });
        picture();
    }

    private void picture() {
        boolean on = translated && overlay != null;
        image.setImageBitmap(on ? overlay : original);
        switchButton.setText(translated ? R.string.photo_cards_original : R.string.photo_cards_translated);
    }

    private void switchPicture() {
        translated = !translated;
        draw();
    }

    /** On a line of the table: its card. */
    private void photoTapped() {
        List<PhotoCards.Card> cards = host.cards();
        int at = cards == null ? -1 : PhotoCards.at(cards, image.tapX(), image.tapY());
        if (at < 0 || at >= cardViews.size()) return;
        show(false);
        scrollTo(cardViews.get(at));
    }
}
