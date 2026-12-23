use super::geometry::Rect;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Motion {
    Moving,
    Resizing,
}

/// 창을 옮기는 중인지, 테두리를 끌어 크기를 바꾸는 중인지 판별한다. 아직 변화가 없으면 None.
///
/// 크기 조절은 언제나 반대쪽 변이 그대로 남는다. 반면 최대화·스냅된 창을 끌어내리거나
/// 배율이 다른 모니터로 넘어가면 크기와 네 변이 함께 바뀐다.
pub fn classify(start: Rect, now: Rect, was_maximized: bool) -> Option<Motion> {
    if start == now {
        return None;
    }
    let resized = start.width() != now.width() || start.height() != now.height();
    let anchored = (start.left == now.left || start.right == now.right)
        && (start.top == now.top || start.bottom == now.bottom);
    if resized && anchored && !was_maximized {
        Some(Motion::Resizing)
    } else {
        Some(Motion::Moving)
    }
}

/// 윈도우 창에는 보이지 않는 테두리가 있다. 눈에 보이는 테두리가 `target`에 맞도록 넓혀 준다.
pub fn with_hidden_border(target: Rect, window: Rect, visible: Rect) -> Rect {
    let m = [
        visible.left - window.left,
        visible.top - window.top,
        window.right - visible.right,
        window.bottom - visible.bottom,
    ];
    // 값이 이상하면(최소화 중 등) 보정하지 않는다.
    if m.iter().any(|v| !(0..=64).contains(v)) {
        return target;
    }
    Rect::new(target.left - m[0], target.top - m[1], target.right + m[2], target.bottom + m[3])
}

/// 크기를 바꿀 수 없는 창은 영역 가운데에 놓는다.
pub fn centered(target: Rect, width: i32, height: i32) -> Rect {
    let left = target.left + ((target.width() - width) / 2).max(0);
    let top = target.top + ((target.height() - height) / 2).max(0);
    Rect::new(left, top, left + width, top + height)
}

#[cfg(test)]
mod tests {
    use super::*;

    const W: Rect = Rect::new(100, 100, 900, 700);

    #[test]
    fn 움직이지_않았으면_모른다() {
        assert_eq!(classify(W, W, false), None);
    }

    #[test]
    fn 이동과_크기조절을_구분한다() {
        assert_eq!(classify(W, Rect::new(150, 100, 950, 700), false), Some(Motion::Moving));
        for resized in [
            Rect::new(80, 100, 900, 700),
            Rect::new(100, 100, 900, 760),
            Rect::new(100, 90, 940, 700),
            Rect::new(60, 100, 900, 720),
        ] {
            assert_eq!(classify(W, resized, false), Some(Motion::Resizing), "{resized:?}");
        }
    }

    #[test]
    fn 최대화나_스냅을_풀며_끄는_것은_이동이다() {
        let max = Rect::new(-8, -8, 1928, 1048);
        assert_eq!(classify(max, Rect::new(300, -8, 1100, 592), true), Some(Motion::Moving));
        let snapped = Rect::new(-7, 0, 967, 1047);
        assert_eq!(classify(snapped, Rect::new(50, 3, 850, 603), false), Some(Motion::Moving));
    }

    #[test]
    fn 숨은_테두리를_보정한다() {
        let target = Rect::new(0, 0, 960, 1040);
        let got = with_hidden_border(target, W, Rect::new(107, 100, 893, 693));
        assert_eq!(got, Rect::new(-7, 0, 967, 1047));
        assert_eq!(with_hidden_border(target, W, W), target);
        assert_eq!(with_hidden_border(target, W, Rect::default()), target);
    }

    #[test]
    fn 고정_크기_창은_가운데로() {
        assert_eq!(centered(Rect::new(0, 0, 1000, 1000), 400, 200), Rect::new(300, 400, 700, 600));
        // 영역보다 크면 제목 표시줄이 보이도록 왼쪽 위에 맞춘다.
        assert_eq!(centered(Rect::new(10, 10, 110, 110), 400, 200), Rect::new(10, 10, 410, 210));
    }
}
