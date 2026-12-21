package com.ireum.renamer;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.ireum.renamer.AlbumLibrary.Album;
import com.ireum.renamer.AlbumLibrary.Photo;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

final class AlbumGrid extends ListView {
    enum Mode {
        LIST("목록"), THUMBNAIL("썸네일"), DETAILS("자세히");

        final String label;
        Mode(String label) { this.label = label; }
    }

    private final Palette.Colors colors;
    private final int INK, MUTED, BLUE;
    private final AlbumThumbnails thumbnails;
    private final Set<Photo> selected;
    private final Runnable selectionChanged;
    private final List<Row> rows = new ArrayList<>();
    private final SimpleDateFormat dates = new SimpleDateFormat("yyyy년 M월 d일 EEEE", Locale.KOREAN);
    private final SimpleDateFormat times = new SimpleDateFormat("a h:mm", Locale.KOREAN);
    private final SimpleDateFormat details = new SimpleDateFormat("yyyy. M. d.  a h:mm", Locale.KOREAN);

    private Album album;
    private Mode mode;
    private int columns;
    private int selectedInAlbum;
    private boolean range;
    private int anchor = -1;
    private int dragIndex = -1;
    private boolean dragValue;
    private int touchX;
    private int touchY;

    AlbumGrid(Context context, Set<Photo> selected, Runnable selectionChanged) {
        super(context);
        colors = Palette.of(context);
        INK = colors.ink;
        MUTED = colors.muted;
        BLUE = colors.accent;
        this.selected = selected;
        this.selectionChanged = selectionChanged;
        thumbnails = new AlbumThumbnails(context.getContentResolver(), dp(130));
        setDivider(null);
        setItemsCanFocus(true);
        setSelector(android.R.color.transparent);
        setClipToPadding(false);
        setPadding(dp(12), 0, dp(12), dp(12));
        setRecyclerListener(view -> {
            if (view instanceof PhotoRow) {
                ((PhotoRow) view).release();
            }
        });
    }

    void display(Album album, Mode mode, int firstPhoto) {
        finishDrag();
        this.album = album;
        this.mode = mode;
        range = false;
        anchor = -1;
        columns = mode == Mode.THUMBNAIL
                ? Math.max(3, Math.min(7, getResources().getConfiguration().screenWidthDp / 115)) : 1;
        rows.clear();
        selectedInAlbum = 0;
        int position = 0;
        int today = AlbumLibrary.localDay(System.currentTimeMillis(), TimeZone.getDefault());
        for (int first = 0; first < album.photos.size();) {
            Photo photo = album.photos.get(first);
            int end = first;
            while (end < album.photos.size() && album.photos.get(end).day == photo.day) {
                if (selected.contains(album.photos.get(end))) {
                    selectedInAlbum++;
                }
                end++;
            }
            String label = photo.time <= 0 ? "날짜 정보 없음" : photo.day == today ? "오늘"
                    : photo.day == today - 1 ? "어제" : dates.format(new Date(photo.time));
            rows.add(new Row(first, end, label));
            for (int start = first; start < end; start += columns) {
                if (firstPhoto > 0 && start <= firstPhoto) {
                    position = rows.size();
                }
                rows.add(new Row(start, Math.min(start + columns, end), null));
            }
            first = end;
        }
        setAdapter(new GridAdapter());
        setSelection(position);
        selectionChanged.run();
    }

    int firstPhoto() {
        int first = getFirstVisiblePosition();
        return first >= 0 && first < rows.size() ? rows.get(first).first : 0;
    }

    boolean allSelected() {
        return album != null && !album.photos.isEmpty() && selectedInAlbum == album.photos.size();
    }

    void toggleAll() {
        range = false;
        anchor = -1;
        mark(0, album.photos.size(), !allSelected());
    }

    boolean inRangeMode() { return range; }

    String selectionHint() {
        if (!range) {
            return "길게 눌러 여러 장 선택";
        }
        return anchor < 0 ? "첫 사진을 선택하세요" : "끝 사진을 선택하세요";
    }

    void toggleRange() {
        range = !range;
        anchor = -1;
        refreshMarks();
    }

    private void tap(int index) {
        if (!range) {
            mark(index, index + 1, !selected.contains(album.photos.get(index)));
        } else if (anchor < 0) {
            anchor = index;
            refreshMarks();
        } else {
            int start = anchor;
            anchor = -1;
            range = false;
            mark(Math.min(start, index), Math.max(start, index) + 1, true);
        }
    }

    private void mark(int first, int end, boolean value) {
        for (int index = first; index < end; index++) {
            Photo photo = album.photos.get(index);
            if (value && selected.add(photo)) {
                selectedInAlbum++;
            } else if (!value && selected.remove(photo)) {
                selectedInAlbum--;
            }
        }
        refreshMarks();
    }

    private void refreshMarks() {
        for (int index = 0; index < getChildCount(); index++) {
            View row = getChildAt(index);
            if (row instanceof DayHeader) {
                ((DayHeader) row).update();
            } else if (row instanceof PhotoRow) {
                ((PhotoRow) row).update();
            }
        }
        selectionChanged.run();
    }

    private boolean startDrag(int index) {
        range = false;
        anchor = -1;
        dragIndex = index;
        dragValue = !selected.contains(album.photos.get(index));
        mark(index, index + 1, dragValue);
        return true;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            finishDrag();
        }
        if (dragIndex < 0) {
            return super.dispatchTouchEvent(event);
        }
        if (action == MotionEvent.ACTION_MOVE) {
            touchX = (int) event.getX();
            touchY = (int) event.getY();
            dragOverPhoto();
            removeCallbacks(edgeScroll);
            postOnAnimation(edgeScroll);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            finishDrag();
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
        }
        return true;
    }

    private void dragOverPhoto() {
        int y = Math.max(1, Math.min(getHeight() - 1, touchY));
        int position = pointToPosition(touchX, y);
        if (position < 0) {
            return;
        }
        View child = getChildAt(position - getFirstVisiblePosition());
        if (!(child instanceof PhotoRow)) {
            return;
        }
        PhotoRow visible = (PhotoRow) child;
        for (int i = 0; i < visible.getChildCount(); i++) {
            Cell cell = (Cell) visible.getChildAt(i);
            int x = touchX - visible.getLeft();
            if (x >= cell.getLeft() && x < cell.getRight() && cell.index >= 0 && dragIndex != cell.index) {
                mark(Math.min(dragIndex, cell.index), Math.max(dragIndex, cell.index) + 1, dragValue);
                dragIndex = cell.index;
                return;
            }
        }
    }

    private final Runnable edgeScroll = new Runnable() {
        @Override public void run() {
            int direction = touchY < dp(38) ? -1 : touchY > getHeight() - dp(38) ? 1 : 0;
            if (dragIndex >= 0 && direction != 0 && canScrollVertically(direction)) {
                scrollListBy(direction * dp(8));
                dragOverPhoto();
                postOnAnimation(this);
            }
        }
    };

    void finishDrag() {
        dragIndex = -1;
        removeCallbacks(edgeScroll);
    }

    void close() {
        finishDrag();
        thumbnails.close();
    }

    private static final class Row {
        final int first;
        final int end;
        final String day;

        Row(int first, int end, String day) {
            this.first = first;
            this.end = end;
            this.day = day;
        }
    }

    private final class GridAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Row getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return rows.get(position).day == null ? 0 : 1; }
        @Override public View getView(int position, View recycled, ViewGroup parent) {
            Row row = getItem(position);
            if (row.day != null) {
                DayHeader header = recycled == null ? new DayHeader() : (DayHeader) recycled;
                header.bind(row);
                return header;
            }
            PhotoRow cells = recycled == null ? new PhotoRow() : (PhotoRow) recycled;
            cells.bind(row);
            return cells;
        }
    }

    private final class DayHeader extends LinearLayout {
        final TextView title = text(14, INK, true);
        final TextView toggle = text(13, BLUE, true);
        Row day;

        DayHeader() {
            super(AlbumGrid.this.getContext());
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(5), 0, dp(5), 0);
            addView(title, new LayoutParams(0, -2, 1));
            toggle.setGravity(Gravity.CENTER);
            toggle.setMinHeight(dp(48));
            toggle.setMinWidth(dp(68));
            toggle.setOnClickListener(view -> {
                range = false;
                anchor = -1;
                mark(day.first, day.end, !daySelected());
            });
            addView(toggle);
        }

        private boolean daySelected() {
            for (int index = day.first; index < day.end; index++) {
                if (!selected.contains(album.photos.get(index))) {
                    return false;
                }
            }
            return true;
        }

        void bind(Row row) {
            day = row;
            title.setText(day.day + "  ·  " + (day.end - day.first) + "장");
            update();
        }

        void update() {
            boolean checked = daySelected();
            toggle.setText(checked ? "이날 해제" : "이날 선택");
            toggle.setContentDescription(day.day + " 사진 " + (checked ? "선택 해제" : "선택"));
        }
    }

    private final class PhotoRow extends LinearLayout {
        PhotoRow() {
            super(AlbumGrid.this.getContext());
            setBaselineAligned(false);
            for (int i = 0; i < columns; i++) {
                addView(new Cell(), new LayoutParams(0, -2, 1));
            }
        }

        void bind(Row row) {
            for (int i = 0; i < columns; i++) {
                Cell cell = (Cell) getChildAt(i);
                cell.bind(row.first + i < row.end ? row.first + i : -1);
            }
        }

        void update() {
            for (int i = 0; i < getChildCount(); i++) {
                ((Cell) getChildAt(i)).update();
            }
        }

        void release() {
            for (int i = 0; i < getChildCount(); i++) {
                thumbnails.clear(((Cell) getChildAt(i)).image);
            }
        }
    }

    private final class Cell extends LinearLayout {
        final ImageView image = new ImageView(AlbumGrid.this.getContext());
        final TextView check = text(14, Color.WHITE, true);
        final TextView title = text(mode == Mode.THUMBNAIL ? 12 : 14, INK, mode != Mode.THUMBNAIL);
        final TextView metadata = text(12, MUTED, false);
        int index = -1;

        Cell() {
            super(AlbumGrid.this.getContext());
            boolean tile = mode == Mode.THUMBNAIL;
            setOrientation(tile ? VERTICAL : HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(4), dp(4), dp(4), dp(6));
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setBackground(round(colors.thumb, 11));
            image.setClipToOutline(true);
            title.setMaxLines(mode == Mode.DETAILS ? 2 : 1);
            title.setEllipsize(mode == Mode.DETAILS ? TextUtils.TruncateAt.END : TextUtils.TruncateAt.MIDDLE);
            check.setGravity(Gravity.CENTER);
            check.setIncludeFontPadding(false);
            if (tile) {
                FrameLayout frame = new FrameLayout(getContext()) {
                    @Override protected void onMeasure(int widthSpec, int heightSpec) {
                        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthSpec), MeasureSpec.EXACTLY));
                    }
                };
                frame.addView(image, new FrameLayout.LayoutParams(-1, -1));
                FrameLayout.LayoutParams badge = new FrameLayout.LayoutParams(dp(23), dp(23), Gravity.TOP | Gravity.END);
                badge.setMargins(dp(5), dp(5), dp(5), dp(5));
                frame.addView(check, badge);
                addView(frame, new LayoutParams(-1, -2));
                title.setPadding(0, dp(5), 0, dp(3));
                addView(title, new LayoutParams(-1, -2));
            } else {
                int side = dp(mode == Mode.DETAILS ? 88 : 50);
                addView(image, new LayoutParams(side, side));
                LinearLayout labels = new LinearLayout(getContext());
                labels.setOrientation(VERTICAL);
                labels.setPadding(dp(12), dp(4), dp(10), dp(4));
                labels.addView(title, new LayoutParams(-1, -2));
                metadata.setPadding(0, dp(3), 0, 0);
                metadata.setMaxLines(mode == Mode.DETAILS ? 4 : 1);
                metadata.setEllipsize(TextUtils.TruncateAt.END);
                labels.addView(metadata, new LayoutParams(-1, -2));
                addView(labels, new LayoutParams(0, -2, 1));
                addView(check, new LayoutParams(dp(23), dp(23)));
            }
            setFocusable(true);
            setOnClickListener(view -> tap(index));
            setOnLongClickListener(view -> AlbumGrid.this.startDrag(index));
        }

        void bind(int position) {
            index = position;
            setVisibility(position == -1 ? INVISIBLE : VISIBLE);
            if (position == -1) {
                thumbnails.clear(image);
                return;
            }
            Photo photo = album.photos.get(position);
            thumbnails.show(image, photo);
            title.setText(photo.name);
            if (mode == Mode.LIST) {
                String time = photo.time <= 0 ? "" : "  ·  " + times.format(new Date(photo.time));
                metadata.setText(photo.album.title + time);
            } else if (mode == Mode.DETAILS) {
                String time = photo.time <= 0 ? "" : "\n" + details.format(new Date(photo.time));
                String dimensions = photo.width > 0 && photo.height > 0 ? photo.width + " × " + photo.height + "  ·  " : "";
                metadata.setText(photo.album.title + time + "\n" + dimensions + Formatter.formatFileSize(getContext(), photo.size));
            }
            update();
        }

        void update() {
            if (index < 0) {
                return;
            }
            Photo photo = album.photos.get(index);
            boolean marked = selected.contains(photo);
            boolean first = anchor == index;
            setSelected(marked);
            setContentDescription(photo.name + (first ? ", 범위 시작" : marked ? ", 선택됨" : ", 선택 안 됨"));
            setBackground(marked || first ? round(colors.marked, 13) : null);
            check.setText(first ? "1" : marked ? "✓" : "");
            int clear = mode == Mode.THUMBNAIL ? 0x50000000 : colors.card;
            GradientDrawable badge = round(marked || first ? BLUE : clear, 18);
            badge.setStroke(dp(2), mode == Mode.THUMBNAIL || marked || first ? Color.WHITE : colors.badgeLine);
            check.setBackground(badge);
        }
    }

    private TextView text(int size, int color, boolean bold) {
        TextView view = new TextView(getContext());
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return view;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
