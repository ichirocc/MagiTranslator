package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import android.app.Activity;
import android.app.Dialog;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.bigtr.keeper.RetranslateActivity;
import nie.translator.rtranslator.bigtr.keeper.Retranslate;
import nie.translator.rtranslator.jane.ReviewMarks;
import nie.translator.rtranslator.jane.ReviewReason;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.ScreenOffStore;
import nie.translator.rtranslator.tools.TalkHistory;
import nie.translator.rtranslator.tools.TalkHistoryStore;
import nie.translator.rtranslator.tools.gui.AlternativesSheet;
import nie.translator.rtranslator.tools.gui.AppFontScale;
import nie.translator.rtranslator.tools.gui.ReviewBox;
import nie.translator.rtranslator.tools.gui.Sheets;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;

/**
 * Setting talkStage: what was said, also on other days, and the photos translated (TalkHistory), over the conversation,
 * which goes on listening: its newest line stands at the bottom and new sentences come into the list. A filter is shown
 * only when it would leave some rows out and some in.
 */
final class TalkHistoryDialog extends Dialog {
    private static final int FIRST = 300, MORE = 1000;
    private static final int ALL = 0, IMPORTANT = 1, PHOTOS = 2;

    private final Activity activity;
    private final Global global;
    private final TalkHost host;
    private final LinearLayoutManager layout;
    private final Rows adapter = new Rows();
    private final RecyclerView list;
    private final View filtersScroll, clear, empty;
    private final TextView[] filters = new TextView[3];
    private final TextView liveStatus, liveText, better;
    private int filter = ALL, wanted = FIRST, finished = -1;
    private boolean more = false, reading = false, again = false, opened = false;
    private List<TalkHistoryStore.Entry> all = new ArrayList<>();
    private final List<TalkHistoryStore.Entry> shown = new ArrayList<>();
    private final Map<TalkHistoryStore.Entry, Integer> checks = new IdentityHashMap<>();   //what to check, worked out when a row is first shown

    TalkHistoryDialog(@NonNull Activity activity, @NonNull Global global, @NonNull TalkHost host) {
        super(activity, R.style.MagiFullScreenDialog);
        this.activity = activity;
        this.global = global;
        this.host = host;
        View root = getLayoutInflater().inflate(R.layout.dialog_talk_history, null);
        setContentView(root);
        if (getWindow() != null) getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        list = root.findViewById(R.id.history_list);
        layout = new LinearLayoutManager(activity);
        layout.setStackFromEnd(true);
        list.setLayoutManager(layout);
        list.setItemAnimator(null);
        list.setAdapter(adapter);
        empty = root.findViewById(R.id.history_empty);
        clear = root.findViewById(R.id.history_clear);
        clear.setOnClickListener(v -> askClear());
        better = root.findViewById(R.id.history_better);
        better.setOnClickListener(v -> RetranslateActivity.open(activity));
        filtersScroll = root.findViewById(R.id.history_filters_scroll);
        LinearLayout bar = root.findViewById(R.id.history_filters);
        int[] names = {R.string.talk_filter_all, R.string.talk_filter_important, R.string.talk_filter_photos};
        float density = activity.getResources().getDisplayMetrics().density;
        for (int i = 0; i < names.length; i++) {
            final int which = i;
            TextView t = new TextView(activity);
            t.setText(names[i]);
            t.setGravity(android.view.Gravity.CENTER);
            t.setTextSize(14);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            t.setTextColor(activity.getColorStateList(R.color.place_text));
            t.setBackgroundResource(R.drawable.place_segment);
            t.setPadding(Math.round(18 * density), 0, Math.round(18 * density), 0);
            t.setMinWidth(Math.round(64 * density));
            t.setOnClickListener(v -> { filter = which; arrange(true); });
            bar.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
            filters[i] = t;
        }
        liveStatus = root.findViewById(R.id.history_live_status);
        liveText = root.findViewById(R.id.history_live_text);
        View live = root.findViewById(R.id.history_live);
        TalkLook.tapOrDrag(live, false, this::dismiss);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        refresh();
    }

    /** the conversation changed: the line at the bottom at once, the list when a sentence is finished */
    void refresh() {
        List<GuiMessage> rows = host.rows();
        liveStatus.setText(host.status());
        showBetter();
        GuiMessage last = rows.isEmpty() ? null : rows.get(rows.size() - 1);
        liveText.setVisibility(last == null ? View.GONE : View.VISIBLE);
        if (last != null) liveText.setText(TalkLook.waiting(last) && last.getMessage().getTextToTranslate() != null
                ? last.getMessage().getTextToTranslate() : last.getMessage().getText());
        int done = 0;
        for (GuiMessage m : rows) if (m.isFinal() && m.getState() == GuiMessage.STATE_NORMAL) done++;
        if (done != finished) {
            finished = done;
            read();
        }
    }

    private void showBetter() {
        better.setText(Retranslate.busy() ? R.string.talk_history_better_busy
                : Retranslate.stage() == Retranslate.Stage.DONE ? R.string.talk_history_better_there : R.string.talk_history_better);
    }

    /** back from the screen that translates again: its translations may have been taken */
    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has && opened) read();
    }

    private void read() {
        if (reading) { again = true; return; }
        reading = true;
        TalkHistory.read(activity, wanted, r -> {
            reading = false;
            if (!opened || isShowing()) {
                all = r.entries;
                more = r.more;
                checks.clear();
                arrange(!opened);
                opened = true;
            }
            if (again) { again = false; read(); }
        });
    }

    private void arrange(boolean toEnd) {
        int important = 0, photos = 0;
        for (TalkHistoryStore.Entry e : all) {
            if (TalkWords.important(e.row.source, e.row.text)) important++;
            if (e.photo) photos++;
        }
        boolean useImportant = important > 0 && important < all.size(), usePhotos = photos > 0 && photos < all.size();
        if (filter == IMPORTANT && !useImportant || filter == PHOTOS && !usePhotos) filter = ALL;
        filters[IMPORTANT].setVisibility(useImportant ? View.VISIBLE : View.GONE);
        filters[PHOTOS].setVisibility(usePhotos ? View.VISIBLE : View.GONE);
        filtersScroll.setVisibility(useImportant || usePhotos ? View.VISIBLE : View.GONE);
        for (int i = 0; i < filters.length; i++) filters[i].setSelected(i == filter);
        boolean atEnd = toEnd || !list.canScrollVertically(1);
        shown.clear();
        for (TalkHistoryStore.Entry e : all)
            if (filter == ALL || (filter == PHOTOS ? e.photo : TalkWords.important(e.row.source, e.row.text))) shown.add(e);
        adapter.notifyDataSetChanged();
        empty.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
        clear.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        better.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        showBetter();
        if (atEnd && adapter.getItemCount() > 0) list.scrollToPosition(adapter.getItemCount() - 1);
    }

    private void askClear() {
        Sheets.choices(activity, activity.getString(R.string.talk_history_clear_title), activity.getString(R.string.talk_history_clear_note),
                new CharSequence[]{activity.getString(R.string.text_history_clear), activity.getString(R.string.cancel)}, null, null, -1, true, index -> {
                    if (index != 0) return;
                    TalkHistory.clear(activity, gone -> {
                        if (!gone) android.widget.Toast.makeText(activity, R.string.talk_history_clear_failed, android.widget.Toast.LENGTH_LONG).show();
                        wanted = FIRST;
                        read();
                    });
                });
    }

    private void alternatives(TalkHistoryStore.Entry e) {
        ScreenOffStore.Row r = e.row;
        CustomLocale from = CustomLocale.getInstance(r.from), to = CustomLocale.getInstance(r.to);
        if (e.photo || from == null || to == null) return;
        for (GuiMessage m : host.rows())   //of the conversation on the screen: changed there, and kept from there
            if (m.getTime() == r.time && m.isMine() == r.mine && r.source.equals(m.getMessage().getTextToTranslate())) {
                host.alternatives(m);
                finished = -1;   //read again with the next change
                return;
            }
        AlternativesSheet.show(activity, global, r.source, from.getLanguage(), to.getLanguage(), r.text, chosen -> {
            TalkHistory.replace(activity, e, chosen);
            read();
        });
    }

    /** the title to check this row by, 0 for none */
    private int check(TalkHistoryStore.Entry e) {
        return checks.computeIfAbsent(e, k -> {
            if (k.photo) return ReviewMarks.isMarked(k.row.text) ? R.string.review_other : 0;
            CustomLocale from = CustomLocale.getInstance(k.row.from), to = CustomLocale.getInstance(k.row.to);
            ReviewReason r = ReviewReason.of(TalkLook.code(from), TalkLook.code(to), k.row.source, k.row.text);
            return r != null ? ReviewBox.title(r) : ReviewMarks.isMarked(k.row.text) ? R.string.review_other : 0;
        });
    }

    private static String when(long time) {
        Calendar a = Calendar.getInstance(), today = Calendar.getInstance();
        a.setTimeInMillis(time);
        String clock = TalkLook.time(time);
        boolean same = a.get(Calendar.YEAR) == today.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR);
        return same ? clock : (a.get(Calendar.MONTH) + 1) + "/" + a.get(Calendar.DAY_OF_MONTH) + " " + clock;
    }

    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private int head() { return more ? 1 : 0; }

        @Override
        public int getItemCount() { return shown.size() + head(); }

        @Override
        public int getItemViewType(int position) { return position < head() ? 1 : 0; }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            if (type == 0) return new RecyclerView.ViewHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.component_talk_history_row, parent, false)) {};
            TextView older = new TextView(parent.getContext());
            float density = parent.getResources().getDisplayMetrics().density;
            older.setText(R.string.talk_history_older);
            older.setTextSize(15);
            older.setGravity(android.view.Gravity.CENTER);
            older.setTextColor(nie.translator.rtranslator.tools.gui.GuiTools.getColor(parent.getContext(), R.attr.colorTextLevel3));
            older.setMinHeight(Math.round(56 * density));
            older.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            older.setOnClickListener(v -> { wanted += MORE; read(); });
            return new RecyclerView.ViewHolder(older) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            if (position < head()) return;
            final TalkHistoryStore.Entry e = shown.get(position - head());
            final ScreenOffStore.Row r = e.row;
            View v = holder.itemView;
            float scale = AppFontScale.of(activity);
            CustomLocale from = CustomLocale.getInstance(r.from), to = CustomLocale.getInstance(r.to);
            TextView badge = v.findViewById(R.id.history_badge), check = v.findViewById(R.id.history_check);
            TextView source = v.findViewById(R.id.history_source), text = v.findViewById(R.id.history_text);
            badge.setVisibility(e.photo ? View.GONE : View.VISIBLE);
            v.findViewById(R.id.history_photo).setVisibility(e.photo ? View.VISIBLE : View.GONE);
            if (!e.photo) TalkLook.badge(badge, from, r.mine, GuiMessage.BY_LANGUAGE);
            ((TextView) v.findViewById(R.id.history_time)).setText(when(r.time));
            int title = check(e);
            check.setVisibility(title == 0 ? View.GONE : View.VISIBLE);
            if (title != 0) check.setText(title);
            source.setText(r.source);
            text.setText(TalkLook.numbers(r.text));
            TalkLook.size(source, 14, scale);
            TalkLook.size(text, 18, scale);
            TalkLook.language(source, from);
            TalkLook.language(text, to);
            v.setOnClickListener(x -> host.fullScreen(r.text, to));
            v.setOnLongClickListener(x -> { alternatives(e); return !e.photo; });
        }
    }
}
