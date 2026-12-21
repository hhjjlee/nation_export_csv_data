package com.ireum.renamer;

import java.util.ArrayList;
import java.util.List;

/** 공유 창의 "바로 이름 짓기"와 폴더 자동 정리에서, 받은 파일 중 무엇을 AI로 보내고 무엇을 번역할지 정한다. */
final class AutoNaming {
    static final String SHARE_ALIAS = "ShareAutoName";

    private AutoNaming() { }

    static boolean isAutoShare(String componentClass) {
        return componentClass != null && componentClass.endsWith("." + SHARE_ALIAS);
    }

    /** AI가 준비됐으면(키와 동의가 있으면) 사진 중 아직 사람이 이름을 넣지 않은 것. */
    static List<RenameSession.Row> aiTargets(List<RenameSession.Row> rows, boolean aiReady) {
        List<RenameSession.Row> targets = new ArrayList<>();
        if (!aiReady) return targets;
        for (RenameSession.Row row : rows) if (row.wantsContentName()) targets.add(row);
        return targets;
    }

    /** 아직 새 이름이 없는 파일. AI가 이름을 지은 것과 사람이 넣은 것은 빠진다. */
    static List<RenameSession.Row> translateTargets(List<RenameSession.Row> rows) {
        List<RenameSession.Row> targets = new ArrayList<>();
        for (RenameSession.Row row : rows) if (row.canEdit() && row.proposedStem == null) targets.add(row);
        return targets;
    }
}
