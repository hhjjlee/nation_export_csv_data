//! 나란히 맞춰 둔 창 사이의 경계. 경계를 끌면 맞닿은 창이 함께 커지고 작아진다.
use super::geometry::Rect;
use super::layout::Axis;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Joint {
    pub axis: Axis,
    /// 경계의 왼쪽(위쪽) 창 번호
    pub before: Vec<usize>,
    /// 경계의 오른쪽(아래쪽) 창 번호
    pub after: Vec<usize>,
    /// 두 창 사이의 틈
    pub strip: Rect,
}

/// 축 방향의 시작·끝과, 그와 엇갈린 방향의 시작·끝.
fn spans(axis: Axis, r: &Rect) -> (i32, i32, i32, i32) {
    match axis {
        Axis::Columns => (r.left, r.right, r.top, r.bottom),
        Axis::Rows => (r.top, r.bottom, r.left, r.right),
    }
}

/// 맞닿은 창을 찾는다. 창 하나를 여러 창이 나눠 접하면 겹치지 않도록 모두 한 경계로 묶는다.
pub fn find(windows: &[Rect], max_gap: i32) -> Vec<Joint> {
    let mut out = Vec::new();
    for axis in [Axis::Columns, Axis::Rows] {
        let mut pairs: Vec<(usize, usize)> = Vec::new();
        for (i, a) in windows.iter().enumerate() {
            for (j, b) in windows.iter().enumerate() {
                let (_, a_end, a_from, a_to) = spans(axis, a);
                let (b_start, _, b_from, b_to) = spans(axis, b);
                // 모서리만 스치는 것은 맞닿은 것이 아니다.
                if (0..=max_gap).contains(&(b_start - a_end)) && a_from.max(b_from) < a_to.min(b_to) {
                    pairs.push((i, j));
                }
            }
        }
        while let Some(first) = pairs.pop() {
            let mut group = vec![first];
            let mut k = 0;
            while k < group.len() {
                let (a, b) = group[k];
                let (linked, rest) = pairs.into_iter().partition(|&(x, y)| x == a || y == b);
                group.extend::<Vec<_>>(linked);
                pairs = rest;
                k += 1;
            }
            let unique = |f: fn(&(usize, usize)) -> usize| {
                let mut v: Vec<usize> = group.iter().map(f).collect();
                v.sort_unstable();
                v.dedup();
                v
            };
            let (before, after) = (unique(|p| p.0), unique(|p| p.1));
            let start = before.iter().map(|&i| spans(axis, &windows[i]).1).max().unwrap_or(0);
            let end = after.iter().map(|&i| spans(axis, &windows[i]).0).min().unwrap_or(0).max(start);
            let all = before.iter().chain(&after).map(|&i| spans(axis, &windows[i]));
            let (from, to) = all.fold((i32::MAX, i32::MIN), |(f, t), s| (f.min(s.2), t.max(s.3)));
            let strip = match axis {
                Axis::Columns => Rect::new(start, from, end, to),
                Axis::Rows => Rect::new(from, start, to, end),
            };
            out.push(Joint { axis, before, after, strip });
        }
    }
    out
}

/// 경계가 `delta`만큼 움직였을 때 창의 새 위치.
pub fn moved(axis: Axis, is_before: bool, r: Rect, delta: i32) -> Rect {
    match (axis, is_before) {
        (Axis::Columns, true) => Rect { right: r.right + delta, ..r },
        (Axis::Columns, false) => Rect { left: r.left + delta, ..r },
        (Axis::Rows, true) => Rect { bottom: r.bottom + delta, ..r },
        (Axis::Rows, false) => Rect { top: r.top + delta, ..r },
    }
}

/// 경계를 움직일 수 있는 범위. 각 창은 (지금 위치, 최소 너비, 최소 높이). 이미 최소보다 작은 창은 더 줄이지 않는다.
pub fn limits(axis: Axis, before: &[(Rect, i32, i32)], after: &[(Rect, i32, i32)]) -> (i32, i32) {
    let room = |list: &[(Rect, i32, i32)]| {
        list.iter()
            .map(|(r, w, h)| if axis == Axis::Columns { r.width() - w } else { r.height() - h })
            .min()
            .unwrap_or(0)
            .max(0)
    };
    (-room(before), room(after))
}

/// 작업 영역 크기가 바뀌었을 때 같은 비율의 자리. 반올림해서 여러 번 오가도 밀리지 않는다.
pub fn rescale(r: Rect, from: Rect, to: Rect) -> Rect {
    let scale = |v: i32, now: i32, then: i32| {
        let now = now.max(1) as i64;
        (2 * v as i64 * then as i64 + now).div_euclid(2 * now) as i32
    };
    let x = |v: i32| to.left + scale(v - from.left, from.width(), to.width());
    let y = |v: i32| to.top + scale(v - from.top, from.height(), to.height());
    Rect::new(x(r.left), y(r.top), x(r.right), y(r.bottom))
}

#[cfg(test)]
mod tests {
    use super::super::layout::presets;
    use super::*;

    const SCREEN: Rect = Rect::new(0, 0, 1920, 1040);

    fn windows(name: &str) -> Vec<Rect> {
        presets().into_iter().find(|p| p.0 == name).unwrap().1.zones(SCREEN, 8)
    }

    #[test]
    fn 나란한_두_창_사이에_경계가_하나_있다() {
        let w = windows("반반");
        let j = find(&w, 32);
        assert_eq!(j.len(), 1);
        assert_eq!((&j[0].before, &j[0].after), (&vec![0], &vec![1]));
        assert_eq!(j[0].strip, Rect::new(956, 8, 964, 1032));
        assert_eq!(find(&w[..1], 32), vec![]);
    }

    #[test]
    fn 큰_창_옆의_작은_창들은_함께_움직인다() {
        let j = find(&windows("크게 + 2칸"), 32);
        let columns = j.iter().find(|j| j.axis == Axis::Columns).unwrap();
        assert_eq!((&columns.before, &columns.after), (&vec![0], &vec![1, 2]));
        let rows = j.iter().find(|j| j.axis == Axis::Rows).unwrap();
        assert_eq!((&rows.before, &rows.after), (&vec![1], &vec![2]));
        assert_eq!(j.len(), 2);
    }

    #[test]
    fn 네_칸은_맞닿은_창끼리만_움직이고_어긋난_뒤에는_묶인다() {
        let mut w = windows("4칸");
        assert_eq!(find(&w, 32).len(), 4);
        // 위쪽 두 창의 경계만 옮기면, 가로 경계는 네 창이 서로 얽혀 하나가 된다.
        w[0] = moved(Axis::Columns, true, w[0], 200);
        w[2] = moved(Axis::Columns, false, w[2], 200);
        let rows: Vec<_> = find(&w, 32).into_iter().filter(|j| j.axis == Axis::Rows).collect();
        assert_eq!(rows.len(), 1);
        assert_eq!((rows[0].before.len(), rows[0].after.len()), (2, 2));
    }

    #[test]
    fn 떨어져_있거나_겹친_창은_묶지_않는다() {
        let a = Rect::new(0, 0, 500, 500);
        assert!(find(&[a, Rect::new(540, 0, 900, 500)], 32).is_empty());
        assert!(find(&[a, Rect::new(480, 0, 900, 500)], 32).is_empty());
        // 대각선으로 놓인 창
        assert!(find(&[a, Rect::new(508, 508, 900, 900)], 32).is_empty());
        // 간격이 없어도 맞닿은 것이다.
        assert_eq!(find(&[a, Rect::new(500, 0, 900, 500)], 32).len(), 1);
    }

    #[test]
    fn 같은_자리에_겹쳐_둔_창도_함께_움직인다() {
        let w = windows("반반");
        let j = find(&[w[0], w[1], w[0]], 32);
        assert_eq!(j.len(), 1);
        assert_eq!(j[0].before, vec![0, 2]);
    }

    #[test]
    fn 최소_크기까지만_줄어든다() {
        let w = windows("반반");
        assert_eq!(limits(Axis::Columns, &[(w[0], 300, 100)], &[(w[1], 500, 100)]), (300 - 948, 948 - 500));
        assert_eq!(limits(Axis::Columns, &[(w[0], 2000, 0)], &[(w[1], 2000, 0)]), (0, 0));
    }

    #[test]
    fn 화면이_바뀌었다_돌아오면_그대로다() {
        let r = Rect::new(8, 8, 1203, 1032);
        let small = Rect::new(-1280, 0, 0, 680);
        let there = rescale(r, SCREEN, small);
        assert_eq!((there.left, there.right), (-1275, -1280 + 1203 * 1280 / 1920));
        assert_eq!(rescale(r, SCREEN, SCREEN), r);
    }
}
