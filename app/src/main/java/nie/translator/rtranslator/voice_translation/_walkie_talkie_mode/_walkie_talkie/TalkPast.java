package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.jane.ReviewReason;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.TalkHistory;
import nie.translator.rtranslator.tools.TalkHistoryStore;
import nie.translator.rtranslator.tools.gui.AppFontScale;
import nie.translator.rtranslator.tools.gui.ReviewBox;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;

/**
 * The sentences before the one of now, whole, above it (setting talkStage). It stands at the newest one. Pulled back, it
 * takes the place of the sentence of now, which is then its last row, and goes back through this conversation and the
 * earlier ones (TalkHistory) until the user is at the newest again.
 */
final class TalkPast {
    private static final int FIRST = 300, MORE = 1000, NEAR_TOP = 8;
    /** of the height of the screen part; the smaller one when the sentence of now does not fit beside it */
    private static final float SHARE = 0.4f, SHARE_CROWDED = 0.2f;

    private final TalkPastList list;
    private final TalkHost host;
    private final Runnable moved;
    private final LinearLayoutManager layout;
    private final Rows adapter = new Rows();
    private List<Item> shown = new ArrayList<>();
    private List<Item> earlier = new ArrayList<>();   //of the kept history, all of it that was read
    private boolean back = false, wentDown = false, reading = false, again = false, more = false, crowded = false;
    private int wanted = FIRST;
    private long firstTime = Long.MIN_VALUE;
    private float scale = 1;

    /** @param moved it was pulled back, or is at the newest again ({@link #isBack}) */
    TalkPast(TalkPastList list, TalkHost host, Runnable moved) {
        this.list = list;
        this.host = host;
        this.moved = moved;
        layout = new LinearLayoutManager(list.getContext());
        layout.setStackFromEnd(true);
        list.setLayoutManager(layout);
        list.setItemAnimator(null);
        list.setShare(SHARE);
        list.setAdapter(adapter);
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView v, int dx, int dy) {
                if (v.getScrollState() == RecyclerView.SCROLL_STATE_IDLE) return;   //not by the user
                if (dy < 0 && !back) v.post(() -> pullBack());   //the rows may not change inside this call
                if (dy != 0) wentDown = dy > 0;
                if (back && more && !reading && layout.findFirstVisibleItemPosition() < NEAR_TOP) {
                    wanted += MORE;
                    read();
                }
            }
            @Override public void onScrollStateChanged(@NonNull RecyclerView v, int state) {
                if (state == RecyclerView.SCROLL_STATE_IDLE && back && wentDown && !v.canScrollVertically(1)) v.post(() -> toNewest());
            }
        });
        //a row higher than the list is laid out from its first line: its end is what was said last
        list.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (!back) list.post(() -> {
                if (!back && list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE && list.canScrollVertically(1)) list.scrollBy(0, 1_000_000);
            });
        });
    }

    boolean isBack() { return back; }

    boolean isEmpty() { return shown.isEmpty(); }

    /** @return whether it gets lower by this */
    boolean crowd(boolean on) {
        boolean lower = on && !crowded && list.getHeight() > ((View) list.getParent()).getHeight() * SHARE_CROWDED + 1;
        crowded = on;
        list.setShare(on ? SHARE_CROWDED : SHARE);
        return lower;
    }

    /** the rows changed, or the text size */
    void refresh() {
        List<GuiMessage> rows = host.rows();
        long first = rows.isEmpty() ? Long.MIN_VALUE : rows.get(0).getTime();
        if (first != firstTime) {   //another conversation: the one before it may be new in the history
            firstTime = first;
            if (first != Long.MIN_VALUE) read();
        }
        if (rows.isEmpty()) leave();
        float s = AppFontScale.of(list.getContext());
        boolean resized = s != scale;
        scale = s;
        show();
        if (resized) adapter.notifyDataSetChanged();
    }

    /** the history was cleared or changed elsewhere */
    void reread() {
        if (firstTime != Long.MIN_VALUE) read();
    }

    void toNewest() {
        if (!back) return;
        leave();
        show();
        toEnd();
        moved.run();
    }

    private void leave() {
        back = false;
        size();
    }

    private void pullBack() {
        if (back || shown.isEmpty()) return;
        int at = layout.findFirstVisibleItemPosition();
        View top = at < 0 ? null : layout.findViewByPosition(at);
        int offset = top == null ? 0 : top.getTop() - list.getPaddingTop();
        back = true;
        wentDown = false;
        size();
        show();
        if (top != null) layout.scrollToPositionWithOffset(at, offset);   //what is under the finger stays there
        moved.run();
    }

    private void size() {
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) list.getLayoutParams();
        p.height = back ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
        p.weight = back ? 1 : 0;
        list.setLayoutParams(p);
    }

    private void toEnd() {
        if (!shown.isEmpty()) list.scrollToPosition(shown.size() - 1);
    }

    private void read() {
        if (reading) { again = true; return; }
        reading = true;
        TalkHistory.read(list.getContext(), wanted, r -> {
            reading = false;
            if (!list.isAttachedToWindow()) return;
            List<Item> now = new ArrayList<>(r.entries.size());
            for (TalkHistoryStore.Entry e : r.entries) now.add(new Item(e));
            earlier = now;
            more = r.more;
            show();
            if (again) { again = false; read(); }
        });
    }

    private void show() {
        List<GuiMessage> rows = host.rows();
        List<Item> next = new ArrayList<>();
        if (!rows.isEmpty()) {
            for (Item i : earlier) if (i.time < firstTime) next.add(i);
            boolean[] instant = new boolean[rows.size()];
            for (int i = 0; i < instant.length; i++) instant[i] = rows.get(i).getState() != GuiMessage.STATE_NORMAL;
            for (int i : TalkWords.past(instant, back)) next.add(new Item(rows.get(i)));
        }
        final List<Item> was = shown;
        if (was.equals(next)) return;
        boolean atEnd = !back || !list.canScrollVertically(1);
        DiffUtil.DiffResult change = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return was.size(); }
            @Override public int getNewListSize() { return next.size(); }
            @Override public boolean areItemsTheSame(int a, int b) { return was.get(a).same(next.get(b)); }
            @Override public boolean areContentsTheSame(int a, int b) { return was.get(a).equals(next.get(b)); }
        }, false);
        boolean grown = next.size() > was.size() && !was.isEmpty() && !was.get(was.size() - 1).same(next.get(next.size() - 1));
        shown = next;
        change.dispatchUpdatesTo(adapter);
        if (!back || atEnd && grown && list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE && wentDown) toEnd();
    }

    /** one row as it is shown; the texts are copies, because a row of the conversation changes in place */
    private static final class Item {
        final long time, id;
        final int person;
        final boolean mine, photo, waiting;
        final CustomLocale from, to;
        final String source, text;
        @Nullable final GuiMessage row;
        @Nullable final TalkHistoryStore.Entry entry;
        private int check = -1;

        Item(GuiMessage m) {
            row = m; entry = null;
            id = m.getMessageID(); time = m.getTime(); person = m.getPerson(); mine = m.isMine(); photo = false;
            waiting = TalkLook.waiting(m);
            from = m.getSourceLanguage(); to = m.getContentLanguage();
            source = m.getMessage().getTextToTranslate(); text = m.getMessage().getText();
        }

        Item(TalkHistoryStore.Entry e) {
            row = null; entry = e;
            id = Long.MIN_VALUE; time = e.row.time; person = GuiMessage.BY_LANGUAGE; mine = e.row.mine; photo = e.photo;
            waiting = false;
            from = CustomLocale.getInstance(e.row.from); to = CustomLocale.getInstance(e.row.to);
            source = e.row.source; text = e.row.text;
        }

        /** the title to check this row by, 0 for none */
        int check() {
            if (check < 0) {
                ReviewReason r = row == null ? null : TalkLook.review(row);
                check = row != null ? r == null ? 0 : ReviewBox.title(r) : TalkLook.check(entry);
            }
            return check;
        }

        boolean same(Item o) {
            return row != null ? o.row != null && id == o.id : o.row == null && time == o.time && photo == o.photo && Objects.equals(source, o.source);
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Item)) return false;
            Item o = (Item) other;
            return this == o || same(o) && time == o.time && person == o.person && mine == o.mine && waiting == o.waiting
                    && Objects.equals(source, o.source) && Objects.equals(text, o.text);
        }

        @Override public int hashCode() { return Objects.hash(time, source); }
    }

    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override
        public int getItemCount() { return shown.size(); }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            return new RecyclerView.ViewHolder(LayoutInflater.from(parent.getContext()).inflate(R.layout.component_talk_history_row, parent, false)) {};
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            final Item i = shown.get(position);
            View v = holder.itemView;
            Context c = v.getContext();
            TextView badge = v.findViewById(R.id.history_badge), check = v.findViewById(R.id.history_check);
            TextView source = v.findViewById(R.id.history_source), text = v.findViewById(R.id.history_text);
            badge.setVisibility(i.photo ? View.GONE : View.VISIBLE);
            v.findViewById(R.id.history_photo).setVisibility(i.photo ? View.VISIBLE : View.GONE);
            if (!i.photo) TalkLook.badge(badge, i.from, i.mine, i.person);
            String when = TalkLook.when(i.time);
            ((TextView) v.findViewById(R.id.history_time)).setText(i.person > 0 ? TalkLook.ownName(i.from) + " " + i.person + "  " + when : when);
            int title = i.check();
            check.setVisibility(title == 0 ? View.GONE : View.VISIBLE);
            if (title != 0) check.setText(title);
            source.setVisibility(i.source == null || i.source.isEmpty() ? View.GONE : View.VISIBLE);
            source.setText(i.source);
            if (i.waiting) text.setText(R.string.row_translating); else text.setText(TalkLook.numbers(i.text));
            source.setMaxLines(i.photo ? 6 : Integer.MAX_VALUE);   //a sentence whole; a page of a photo opens with a tap
            text.setMaxLines(i.photo ? 10 : Integer.MAX_VALUE);
            TalkLook.size(source, 13, scale);
            TalkLook.size(text, 16, scale);
            TalkLook.language(source, i.from);
            TalkLook.language(text, i.to);
            v.setOnClickListener(x -> { if (!i.waiting) host.fullScreen(i.text, i.to); });
            v.setOnLongClickListener(x -> {
                if (i.row == null || !i.row.isFinal() || i.source == null) return false;
                host.alternatives(i.row);
                return true;
            });
        }
    }
}
