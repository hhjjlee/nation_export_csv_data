package com.ireum.renamer;

/** 작업 목록의 모양. 저장 번호(ordinal)는 예전 설정과 맞도록 앞의 세 개 순서를 바꾸지 않는다. */
enum ListStyle {
    CARD("카드형", 1, false),
    COMPACT("간단 목록형", 1, false),
    COMPARE("변경 전후 비교형", 1, false),
    GRID("그리드형 (2열)", 2, true),
    SMALL_GRID("작은 그리드형 (3열)", 3, true),
    PHOTO("사진 크게 보기형", 1, true),
    NAMES("이름만 한 줄형", 1, false);

    final String label;
    /** 한 줄에 놓는 파일 수. */
    final int columns;
    /** 사진 미리보기를 보여 주는지. */
    final boolean pictures;

    ListStyle(String label, int columns, boolean pictures) {
        this.label = label;
        this.columns = columns;
        this.pictures = pictures;
    }

    static ListStyle from(int stored) {
        ListStyle[] all = values();
        return stored >= 0 && stored < all.length ? all[stored] : CARD;
    }

    static String[] labels() {
        ListStyle[] all = values();
        String[] labels = new String[all.length];
        for (int i = 0; i < all.length; i++) labels[i] = all[i].label;
        return labels;
    }

    int lineCount(int files) {
        return (files + columns - 1) / columns;
    }

    int firstIndex(int line) {
        return line * columns;
    }

    int itemsOnLine(int line, int files) {
        return Math.max(0, Math.min(columns, files - firstIndex(line)));
    }
}
