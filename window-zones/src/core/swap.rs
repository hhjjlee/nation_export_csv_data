//! 창 자리 맞바꾸기 계산.
use super::geometry::Rect;
use super::joint::rescale;
use super::layout::rect_of;

/// 모니터 하나의 크기와 영역
pub struct Area {
    pub bounds: Rect,
    /// 작업 표시줄을 뺀 부분
    pub work: Rect,
    pub zones: Vec<Rect>,
}

/// 영역에 맞춰 둔 창의 자리
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Slot {
    pub rect: Rect,
    /// 채우고 있는 영역 번호
    pub zones: Vec<usize>,
    /// 조절 막대로 크기를 바꿔 저장된 영역과 다른지
    pub custom: bool,
}

/// 창이 가장 많이 걸쳐 있는 모니터. 똑같이 걸쳤으면 최대화를 풀었을 때의 자리(`normal`)를 본다. 화면 밖에 있으면 None.
pub fn home(window: Rect, normal: Rect, screens: &[Rect]) -> Option<usize> {
    let shared = |r: Rect, s: Rect| {
        let w = r.right.min(s.right) - r.left.max(s.left);
        let h = r.bottom.min(s.bottom) - r.top.max(s.top);
        w.max(0) as i64 * h.max(0) as i64
    };
    let score = |&i: &usize| (shared(window, screens[i]), shared(normal, screens[i]));
    (0..screens.len()).filter(|i| score(i).0 > 0).max_by_key(score)
}

/// 다른 모니터로 옮긴 자리. 영역에 있던 창은 같은 번호의 영역으로 가고,
/// 그 번호가 없거나 크기를 조절한 창은 화면에서 차지하던 비율을 지킨다.
pub fn cross(slot: &Slot, from: &Area, to: &Area) -> Slot {
    if !slot.custom {
        if let Some(rect) = rect_of(&to.zones, &slot.zones) {
            return Slot { rect, ..slot.clone() };
        }
    }
    Slot { rect: rescale(slot.rect, from.work, to.work), zones: slot.zones.clone(), custom: true }
}

/// 영역에 넣지 않은 창을 다른 모니터로 옮긴 자리
pub fn cross_free(window: Rect, from: &Area, to: &Area) -> Rect {
    if window == from.bounds {
        return to.bounds; // 화면 전체를 덮은 창
    }
    rescale(window, from.work, to.work)
}

/// 한 모니터 안에서 각 창이 갈 자리. 영역이 둘이면 서로 바뀌고, 셋 이상이면 다음 영역으로 한 칸씩 돈다.
/// 비어 있는 영역도 자리로 치므로 창이 하나뿐이어도 옆으로 간다. 갈 곳이 없으면 None.
pub fn turn(windows: &[Slot], zones: &[Rect]) -> Option<Vec<Slot>> {
    let mut slots: Vec<Slot> = Vec::new();
    for w in windows {
        if !slots.iter().any(|s| s.rect == w.rect) {
            slots.push(w.clone());
        }
    }
    for (i, &rect) in zones.iter().enumerate() {
        if !windows.iter().any(|w| w.zones.contains(&i)) {
            slots.push(Slot { rect, zones: vec![i], custom: false });
        }
    }
    slots.sort_by_key(|s| (s.zones.iter().min().copied(), s.zones.len(), s.rect.top, s.rect.left));
    if windows.is_empty() || slots.len() < 2 {
        return None;
    }
    let next = |w: &Slot| {
        let i = slots.iter().position(|s| s.rect == w.rect).unwrap_or(0);
        slots[(i + 1) % slots.len()].clone()
    };
    Some(windows.iter().map(next).collect())
}

#[cfg(test)]
mod tests {
    use super::super::layout::{presets, Node};
    use super::*;

    fn area(bounds: Rect, preset: &str) -> Area {
        let work = Rect { bottom: bounds.bottom - 48, ..bounds };
        let layout: Node = presets().into_iter().find(|p| p.0 == preset).unwrap().1;
        Area { bounds, work, zones: layout.zones(work, 0) }
    }

    fn slot(a: &Area, i: usize) -> Slot {
        Slot { rect: a.zones[i], zones: vec![i], custom: false }
    }

    const LEFT: Rect = Rect::new(-1920, 0, 0, 1080);
    const MAIN: Rect = Rect::new(0, 0, 1920, 1080);
    const BIG: Rect = Rect::new(0, 0, 2560, 1440);

    #[test]
    fn 같은_번호의_영역으로_간다() {
        let (a, b) = (area(LEFT, "반반"), area(MAIN, "왼쪽 넓게"));
        for i in 0..2 {
            let there = cross(&slot(&a, i), &a, &b);
            assert_eq!(there, slot(&b, i));
            assert_eq!(cross(&there, &b, &a), slot(&a, i));
        }
    }

    #[test]
    fn 없는_번호면_비율을_지키고_다시_바꾸면_돌아온다() {
        let (a, b) = (area(MAIN, "3등분"), area(LEFT, "반반"));
        let there = cross(&slot(&a, 2), &a, &b);
        assert_eq!(there.rect, Rect::new(-640, 0, 0, 1032));
        assert_eq!(cross(&there, &b, &a).rect, a.zones[2]);
    }

    #[test]
    fn 크기가_다른_모니터를_여러_번_오가도_밀리지_않는다() {
        let (a, b) = (area(LEFT, "반반"), area(BIG, "반반"));
        for start in [Rect::new(-1819, 77, -903, 701), Rect::new(-1333, 1, -11, 1031)] {
            let mut r = start;
            for _ in 0..20 {
                r = cross_free(cross_free(r, &a, &b), &b, &a);
            }
            assert_eq!(r, start);
        }
        assert_eq!(cross_free(LEFT, &a, &b), BIG);
    }

    #[test]
    fn 두_영역은_서로_바뀐다() {
        let a = area(MAIN, "반반");
        let (one, two) = (slot(&a, 0), slot(&a, 1));
        // 같은 영역에 겹쳐 둔 창은 함께 간다.
        let now = [one.clone(), two.clone(), one.clone()];
        assert_eq!(turn(&now, &a.zones), Some(vec![two.clone(), one.clone(), two.clone()]));
        assert_eq!(turn(std::slice::from_ref(&one), &a.zones), Some(vec![two]));
        assert_eq!(turn(&[], &a.zones), None);
        assert_eq!(turn(&[one], &a.zones[..1]), None);
    }

    #[test]
    fn 셋_이상은_한_칸씩_돌고_한_바퀴면_제자리다() {
        let a = area(MAIN, "3등분");
        let start = vec![slot(&a, 2), slot(&a, 0)];
        let mut now = turn(&start, &a.zones).unwrap();
        assert_eq!(now, [slot(&a, 0), slot(&a, 1)]);
        for _ in 0..2 {
            now = turn(&now, &a.zones).unwrap();
        }
        assert_eq!(now, start);
    }

    #[test]
    fn 조절한_크기는_자리에_남는다() {
        let a = area(MAIN, "반반");
        let wide = Slot { rect: Rect::new(0, 0, 1200, 1032), zones: vec![0], custom: true };
        let thin = Slot { rect: Rect::new(1200, 0, 1920, 1032), zones: vec![1], custom: true };
        assert_eq!(turn(&[wide.clone(), thin.clone()], &a.zones), Some(vec![thin, wide]));
    }

    #[test]
    fn 많이_걸친_모니터가_집이다() {
        let screens = [LEFT, MAIN];
        let at = |r: Rect| home(r, r, &screens);
        assert_eq!(at(Rect::new(-100, 0, 700, 500)), Some(1));
        assert_eq!(at(Rect::new(-700, 0, 100, 500)), Some(0));
        assert_eq!(at(Rect::new(5000, 0, 5100, 500)), None);
        let both = Rect::new(-1920, 0, 1920, 1080);
        assert_eq!(home(both, Rect::new(-500, 0, -100, 300), &screens), Some(0));
        assert_eq!(home(both, Rect::new(100, 0, 500, 300), &screens), Some(1));
    }
}
