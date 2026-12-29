#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Point {
    pub x: i32,
    pub y: i32,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Rect {
    pub left: i32,
    pub top: i32,
    pub right: i32,
    pub bottom: i32,
}

/// 기록에 남길 모양. `1920×1032 (0, 0)`
impl std::fmt::Display for Rect {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        write!(f, "{}×{} ({}, {})", self.width(), self.height(), self.left, self.top)
    }
}

impl Rect {
    pub const fn new(left: i32, top: i32, right: i32, bottom: i32) -> Self {
        Self { left, top, right, bottom }
    }

    pub fn width(&self) -> i32 {
        self.right - self.left
    }

    pub fn height(&self) -> i32 {
        self.bottom - self.top
    }

    pub fn contains(&self, p: Point) -> bool {
        p.x >= self.left && p.x < self.right && p.y >= self.top && p.y < self.bottom
    }

    pub fn union(&self, o: &Rect) -> Rect {
        Rect::new(
            self.left.min(o.left),
            self.top.min(o.top),
            self.right.max(o.right),
            self.bottom.max(o.bottom),
        )
    }

    pub fn inset(&self, d: i32) -> Rect {
        Rect::new(self.left + d, self.top + d, self.right - d, self.bottom - d)
    }

    /// 점에서 사각형까지의 거리(가로·세로 중 큰 쪽). 안쪽이면 0.
    pub fn distance(&self, p: Point) -> i32 {
        let dx = (self.left - p.x).max(p.x - (self.right - 1)).max(0);
        let dy = (self.top - p.y).max(p.y - (self.bottom - 1)).max(0);
        dx.max(dy)
    }

    /// 네 변이 모두 `tolerance` 이내로 같은지.
    pub fn near(&self, o: &Rect, tolerance: i32) -> bool {
        (self.left - o.left).abs() <= tolerance
            && (self.top - o.top).abs() <= tolerance
            && (self.right - o.right).abs() <= tolerance
            && (self.bottom - o.bottom).abs() <= tolerance
    }
}
