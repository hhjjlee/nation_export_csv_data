"""갤럭시(One UI) 시스템 글꼴로 쓰기 전에 TTF 파일을 검사한다.

사용법:  python3 galaxy_font_check.py 글꼴1.ttf [글꼴2.ttf ...]
필요:    pip install fonttools

검사 항목은 삼성 글꼴 교체 방식(FlipFont, SamFonts·zFont가 만드는 글꼴 패키지)이
요구하는 조건과, 삼성 기본 글꼴(Roboto와 같은 세로 치수)과의 차이를 본다.
"""
import hashlib
import json
import os
import sys

from fontTools.ttLib import TTFont

# 삼성 기본 글꼴(OneUISans·Roboto)의 세로 치수, 1000 단위 기준
REF_ASC, REF_DESC = 928, -244  # hhea ascent / descent
REF_LINE = (REF_ASC - REF_DESC) / 1000  # 1.172 em
REF_HEAD_TOP, REF_HEAD_BOTTOM = 1056, -271  # head yMax / yMin


def check(path):
    results = []  # (항목, 판정, 설명)

    def add(item, ok, detail, warn=False):
        results.append((item, "통과" if ok else ("주의" if warn else "실패"), detail))

    # 표 체크섬이 틀리면 여기서 예외가 난다
    font = TTFont(path, checkChecksums=2)
    for tag in font.keys():
        if tag != "GlyphOrder":
            font[tag]  # 모든 표를 끝까지 해석해 손상 여부 확인

    add("윤곽선 형식", "glyf" in font,
        "TrueType(glyf)" if "glyf" in font else "CFF(OTF) — 삼성 글꼴 교체에서 안 될 수 있음")
    add("파일 손상", True, "모든 표 해석·체크섬 정상")

    fs_type = font["OS/2"].fsType
    add("설치 허용(fsType)", not (fs_type & 0x0002), f"fsType={fs_type} (0 = 제한 없음)")

    subtables = {(t.platformID, t.platEncID, t.format) for t in font["cmap"].tables}
    add("문자표(cmap)", (3, 1, 4) in subtables,
        "Windows 유니코드 BMP(3,1,4) 있음" + (", 확장(3,10,12) 있음" if (3, 10, 12) in subtables else ""))

    cmap = font.getBestCmap()
    hangul = sum(1 for c in range(0xAC00, 0xD7A4) if c in cmap)
    jamo = sum(1 for c in range(0x3131, 0x3164) if c in cmap)
    ascii_ = sum(1 for c in range(0x20, 0x7F) if c in cmap)
    hanja = sum(1 for c in range(0x4E00, 0xA000) if c in cmap)
    add("한글 음절", hangul == 11172, f"{hangul:,}/11,172자")
    add("한글 자모(ㄱ~ㅣ)", jamo == 51, f"{jamo}/51자 (ㅋㅋ, ㅠㅠ 등)")
    add("영문·숫자·기호", ascii_ == 95, f"{ascii_}/95자")

    num_glyphs = font["maxp"].numGlyphs
    add("글리프 수", num_glyphs < 65535, f"{num_glyphs:,}개 (한도 65,535)")

    family = font["name"].getName(1, 3, 1, 0x409)
    add("글꼴 이름", family is not None, family.toUnicode() if family else "Windows 영문 이름 없음")

    weight = None
    if "fvar" in font:
        axes = {a.axisTag: a for a in font["fvar"].axes}
        w = axes.get("wght")
        if w:
            weight = (w.minValue, w.defaultValue, w.maxValue)
            add("가변 기본 굵기", w.defaultValue == 400,
                f"기본 {w.defaultValue:g} (범위 {w.minValue:g}~{w.maxValue:g}) — 폰에는 기본 굵기가 보통 굵기로 보임",
                warn=True)
    else:
        add("굵기", True, f"고정 굵기 {font['OS/2'].usWeightClass}")

    upm = font["head"].unitsPerEm
    hhea = font["hhea"]
    s = 1000 / upm
    asc, desc = round(hhea.ascent * s), round(hhea.descent * s)
    line = (hhea.ascent - hhea.descent) / upm
    diff = (line / REF_LINE - 1) * 100
    add("줄 높이", abs(diff) <= 5,
        f"{line:.3f} em (삼성 기본 {REF_LINE:.3f} em 대비 {diff:+.1f}%)", warn=True)

    head = font["head"]
    top, bottom = round(head.yMax * s), round(head.yMin * s)
    add("글자 상하 경계(head)", top <= 1100 and bottom >= -350,
        f"{top}/{bottom} (삼성 기본 {REF_HEAD_TOP}/{REF_HEAD_BOTTOM}) — 너무 크면 글자 위아래 여백이 커짐",
        warn=True)

    with open(path, "rb") as fh:
        sha = hashlib.sha256(fh.read()).hexdigest()

    summary = {
        "file": os.path.basename(path),
        "size_mb": round(os.path.getsize(path) / 1024 / 1024, 2),
        "family": family.toUnicode() if family else None,
        "glyphs": num_glyphs,
        "hangul": hangul,
        "hanja": hanja,
        "line_height_em": round(line, 3),
        "hhea_per_1000": [asc, desc],
        "head_per_1000": [top, bottom],
        "wght": weight,
        "sha256": sha,
        "checks": results,
    }
    font.close()
    return summary


def main(paths):
    all_ok = True
    out = []
    for p in paths:
        r = check(p)
        out.append(r)
        print("=" * 72)
        print(f"{r['file']}  ({r['size_mb']} MB, 글꼴 이름: {r['family']})")
        for item, verdict, detail in r["checks"]:
            mark = {"통과": "✔", "주의": "△", "실패": "✘"}[verdict]
            print(f"  {mark} {item:<14} {verdict}  {detail}")
            if verdict == "실패":
                all_ok = False
        print(f"  SHA-256 {r['sha256']}")
    if os.environ.get("CHECK_JSON"):
        with open(os.environ["CHECK_JSON"], "w", encoding="utf-8") as fh:
            json.dump(out, fh, ensure_ascii=False, indent=1)
    print("=" * 72)
    print("결과:", "모두 통과" if all_ok else "실패 항목 있음")
    return 0 if all_ok else 1


if __name__ == "__main__":
    if len(sys.argv) < 2:
        print(__doc__)
        sys.exit(2)
    sys.exit(main(sys.argv[1:]))
