use super::geometry::{Point, Rect};
use serde::{Deserialize, Serialize};

/// 화면 하나에 둘 수 있는 영역 수의 상한.
pub const MAX_ZONES: usize = 16;
/// 영역의 한 변이 화면에서 차지하는 최소 비율(1/20).
const MIN_FRACTION: i64 = 20;
const UNIT: u32 = 10_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Axis {
    /// 좌우로 나란히
    Columns,
    /// 위아래로 나란히
    Rows,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Node {
    Zone,
    Split { axis: Axis, parts: Vec<Part> },
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Part {
    pub weight: u32,
    pub node: Node,
}

/// 두 영역 사이의 끌 수 있는 경계.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Divider {
    path: Vec<usize>,
    index: usize,
    pub axis: Axis,
    /// 경계선(두께 0인 사각형).
    pub line: Rect,
}

impl Divider {
    /// 위치가 달라졌더라도 같은 두 영역 사이의 경계인지.
    pub fn same_as(&self, o: &Divider) -> bool {
        self.path == o.path && self.index == o.index
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Selection {
    pub zones: Vec<usize>,
    pub rect: Rect,
}

fn split(axis: Axis, parts: &[(u32, Node)]) -> Node {
    Node::Split {
        axis,
        parts: parts.iter().map(|(weight, node)| Part { weight: *weight, node: node.clone() }).collect(),
    }
}

/// 미리 준비한 배치.
pub fn presets() -> Vec<(&'static str, Node)> {
    use Axis::*;
    let z = || Node::Zone;
    vec![
        ("반반", split(Columns, &[(5000, z()), (5000, z())])),
        ("3등분", split(Columns, &[(3333, z()), (3334, z()), (3333, z())])),
        ("왼쪽 넓게", split(Columns, &[(6667, z()), (3333, z())])),
        ("오른쪽 넓게", split(Columns, &[(3333, z()), (6667, z())])),
        ("가운데 넓게", split(Columns, &[(2500, z()), (5000, z()), (2500, z())])),
        ("위아래", split(Rows, &[(5000, z()), (5000, z())])),
        (
            "4칸",
            split(
                Columns,
                &[
                    (5000, split(Rows, &[(5000, z()), (5000, z())])),
                    (5000, split(Rows, &[(5000, z()), (5000, z())])),
                ],
            ),
        ),
        (
            "크게 + 2칸",
            split(Columns, &[(6000, z()), (4000, split(Rows, &[(5000, z()), (5000, z())]))]),
        ),
    ]
}

/// 처음 보는 모니터에 쓸 배치. 화면 비율로 고른다.
pub fn default_for(width: i32, height: i32) -> Node {
    let index = if height > width {
        5
    } else if width * 9 >= height * 20 {
        1
    } else {
        0
    };
    presets().swap_remove(index).1
}

/// 비율대로 나눈 경계 위치. 반올림을 누적 값에 적용해 틈이나 겹침이 없다.
fn cuts(parts: &[Part], start: i32, length: i32) -> Vec<i32> {
    let total: i64 = parts.iter().map(|p| p.weight as i64).sum::<i64>().max(1);
    let mut acc = 0i64;
    let mut out = vec![start];
    for p in parts {
        acc += p.weight as i64;
        out.push(start + ((acc * length as i64 + total / 2) / total) as i32);
    }
    out
}

fn part_rect(axis: Axis, area: Rect, from: i32, to: i32) -> Rect {
    match axis {
        Axis::Columns => Rect::new(from, area.top, to, area.bottom),
        Axis::Rows => Rect::new(area.left, from, area.right, to),
    }
}

fn span(axis: Axis, area: Rect) -> (i32, i32) {
    match axis {
        Axis::Columns => (area.left, area.width()),
        Axis::Rows => (area.top, area.height()),
    }
}

impl Node {
    pub fn count(&self) -> usize {
        match self {
            Node::Zone => 1,
            Node::Split { parts, .. } => parts.iter().map(|p| p.node.count()).sum(),
        }
    }

    /// 설정 파일을 손으로 고쳤을 때를 대비한 검사.
    pub fn is_valid(&self) -> bool {
        fn ok(n: &Node) -> bool {
            match n {
                Node::Zone => true,
                Node::Split { parts, .. } => {
                    parts.len() >= 2 && parts.iter().all(|p| p.weight > 0 && p.weight <= UNIT * 100 && ok(&p.node))
                }
            }
        }
        ok(self) && self.count() <= MAX_ZONES
    }

    fn collect(&self, area: Rect, out: &mut Vec<Rect>) {
        match self {
            Node::Zone => out.push(area),
            Node::Split { axis, parts } => {
                let (start, length) = span(*axis, area);
                let c = cuts(parts, start, length);
                for (i, p) in parts.iter().enumerate() {
                    p.node.collect(part_rect(*axis, area, c[i], c[i + 1]), out);
                }
            }
        }
    }

    /// 화면 영역을 나눈 결과. 바깥쪽과 영역 사이의 간격이 모두 `gap`이 된다.
    pub fn zones(&self, area: Rect, gap: i32) -> Vec<Rect> {
        let mut out = Vec::new();
        self.collect(area, &mut out);
        let (near, far) = (gap / 2, gap - gap / 2);
        for r in &mut out {
            let raw = *r;
            r.left += if raw.left == area.left { gap } else { far };
            r.top += if raw.top == area.top { gap } else { far };
            r.right -= if raw.right == area.right { gap } else { near };
            r.bottom -= if raw.bottom == area.bottom { gap } else { near };
        }
        out
    }

    /// `index`번 영역을 반으로 나눈다. 더 나눌 수 없으면 false.
    pub fn split_zone(&mut self, index: usize, axis: Axis) -> bool {
        if self.count() >= MAX_ZONES || index >= self.count() {
            return false;
        }
        let probe = Rect::new(0, 0, UNIT as i32, UNIT as i32);
        let r = self.zones(probe, 0)[index];
        let length = if axis == Axis::Columns { r.width() } else { r.height() };
        if (length as i64) < UNIT as i64 * 2 / MIN_FRACTION {
            return false;
        }
        self.split_at(index, axis);
        true
    }

    fn split_at(&mut self, mut index: usize, axis: Axis) {
        match self {
            Node::Zone => {
                *self = split(axis, &[(UNIT / 2, Node::Zone), (UNIT / 2, Node::Zone)]);
            }
            Node::Split { axis: own, parts } => {
                let mut i = 0;
                while index >= parts[i].node.count() {
                    index -= parts[i].node.count();
                    i += 1;
                }
                if *own == axis && parts[i].node == Node::Zone {
                    // 같은 방향이면 한 겹 더 쌓지 않고 옆에 끼워 넣는다. 홀수 비율도 잃지 않도록 모두 2배로 센다.
                    for p in parts.iter_mut() {
                        p.weight *= 2;
                    }
                    let half = parts[i].weight / 2;
                    parts[i].weight = half;
                    parts.insert(i + 1, Part { weight: half, node: Node::Zone });
                    normalize(parts);
                } else {
                    parts[i].node.split_at(index, axis);
                }
            }
        }
    }

    /// `index`번 영역을 지우고 옆 영역이 그 자리를 채운다. 마지막 하나는 지울 수 없다.
    pub fn remove_zone(&mut self, index: usize) -> bool {
        if self.count() <= 1 || index >= self.count() {
            return false;
        }
        self.remove_at(index);
        self.flatten();
        true
    }

    fn remove_at(&mut self, mut index: usize) {
        let Node::Split { parts, .. } = self else { return };
        let mut i = 0;
        while index >= parts[i].node.count() {
            index -= parts[i].node.count();
            i += 1;
        }
        if parts[i].node == Node::Zone {
            let freed = parts.remove(i).weight;
            let neighbour = i.saturating_sub(1);
            parts[neighbour].weight += freed;
        } else {
            parts[i].node.remove_at(index);
        }
    }

    /// 하나만 남은 묶음은 풀고, 같은 방향으로 겹친 묶음은 합친다.
    fn flatten(&mut self) {
        let Node::Split { axis, parts } = self else { return };
        for p in parts.iter_mut() {
            p.node.flatten();
        }
        if parts.len() == 1 {
            let only = parts.remove(0).node;
            *self = only;
            return;
        }
        let mut merged: Vec<Part> = Vec::new();
        for p in std::mem::take(parts) {
            match p.node {
                Node::Split { axis: inner, parts: children } if inner == *axis => {
                    let total: u64 = children.iter().map(|c| c.weight as u64).sum::<u64>().max(1);
                    for c in children {
                        let weight = (c.weight as u64 * p.weight as u64 / total).max(1) as u32;
                        merged.push(Part { weight, node: c.node });
                    }
                }
                node => merged.push(Part { weight: p.weight, node }),
            }
        }
        normalize(&mut merged);
        *parts = merged;
    }

    pub fn dividers(&self, area: Rect) -> Vec<Divider> {
        fn walk(n: &Node, area: Rect, path: &mut Vec<usize>, out: &mut Vec<Divider>) {
            let Node::Split { axis, parts } = n else { return };
            let (start, length) = span(*axis, area);
            let c = cuts(parts, start, length);
            for (i, p) in parts.iter().enumerate() {
                if i + 1 < parts.len() {
                    let line = part_rect(*axis, area, c[i + 1], c[i + 1]);
                    out.push(Divider { path: path.clone(), index: i, axis: *axis, line });
                }
                path.push(i);
                walk(&p.node, part_rect(*axis, area, c[i], c[i + 1]), path, out);
                path.pop();
            }
        }
        let mut out = Vec::new();
        walk(self, area, &mut Vec::new(), &mut out);
        out
    }

    /// 경계를 `to` 위치로 옮긴다. 양옆 두 영역의 크기만 바뀐다.
    pub fn move_divider(&mut self, area: Rect, divider: &Divider, to: Point) {
        let mut node = self;
        let mut rect = area;
        for &step in &divider.path {
            let Node::Split { axis, parts } = node else { return };
            let (start, length) = span(*axis, rect);
            let c = cuts(parts, start, length);
            if step >= parts.len() {
                return;
            }
            rect = part_rect(*axis, rect, c[step], c[step + 1]);
            node = &mut parts[step].node;
        }
        let Node::Split { axis, parts } = node else { return };
        let i = divider.index;
        if i + 1 >= parts.len() {
            return;
        }
        normalize(parts);
        let (start, length) = span(*axis, rect);
        let (_, full) = span(*axis, area);
        let c = cuts(parts, start, length);
        let (from, until) = (c[i], c[i + 2]);
        let min = ((full as i64 / MIN_FRACTION) as i32).min((until - from) / 2).max(1);
        let pos = if *axis == Axis::Columns { to.x } else { to.y };
        let pos = pos.clamp(from + min, (until - min).max(from + min));
        let pair = parts[i].weight + parts[i + 1].weight;
        let first = (pair as i64 * (pos - from) as i64 / (until - from).max(1) as i64) as u32;
        let first = first.clamp(1, pair - 1);
        parts[i].weight = first;
        parts[i + 1].weight = pair - first;
    }
}

/// 비율의 합을 일정하게 맞춘다. 나누기를 반복해도 정밀도가 유지된다.
fn normalize(parts: &mut [Part]) {
    const TOTAL: u64 = 1_000_000;
    let sum: u64 = parts.iter().map(|p| p.weight as u64).sum::<u64>().max(1);
    for p in parts.iter_mut() {
        p.weight = ((p.weight as u64 * TOTAL + sum / 2) / sum).max(1) as u32;
    }
}

/// 커서 위치에 해당하는 영역. 경계 가까이(`merge` 이내)면 맞닿은 영역을 합쳐서 고른다.
pub fn pick(zones: &[Rect], cursor: Point, merge: i32) -> Option<Selection> {
    let nearest = zones.iter().map(|z| z.distance(cursor)).min()?;
    let reach = nearest.max(merge);
    // 화면 가장자리처럼 어느 영역에도 들지 않으면 가장 가까운 하나만 고른다.
    let only_nearest = nearest > merge;
    let mut picked = Vec::new();
    for (i, z) in zones.iter().enumerate() {
        let d = z.distance(cursor);
        if d <= reach && !(only_nearest && !picked.is_empty()) {
            picked.push(i);
        }
    }
    let rect = picked.iter().map(|&i| zones[i]).reduce(|a, b| a.union(&b))?;
    Some(Selection { zones: picked, rect })
}

/// 기억해 둔 영역 번호로 현재 화면에서의 위치를 다시 계산한다.
pub fn rect_of(zones: &[Rect], indexes: &[usize]) -> Option<Rect> {
    indexes
        .iter()
        .map(|&i| zones.get(i).copied())
        .collect::<Option<Vec<_>>>()?
        .into_iter()
        .reduce(|a, b| a.union(&b))
}

#[cfg(test)]
mod tests {
    use super::*;

    const SCREEN: Rect = Rect::new(0, 0, 1920, 1040);

    fn preset(name: &str) -> Node {
        presets().into_iter().find(|p| p.0 == name).unwrap().1
    }

    #[test]
    fn 준비된_배치는_모두_화면을_빈틈없이_채운다() {
        // 음수 좌표(왼쪽에 둔 보조 모니터)와 나누어떨어지지 않는 크기도 확인한다.
        for area in [SCREEN, Rect::new(-2561, -137, 0, 1303), Rect::new(1920, 0, 3000, 1887)] {
            for (name, node) in presets() {
                assert!(node.is_valid(), "{name}");
                let zones = node.zones(area, 0);
                let sum: i64 = zones.iter().map(|z| z.width() as i64 * z.height() as i64).sum();
                assert_eq!(sum, area.width() as i64 * area.height() as i64, "{name}");
                assert_eq!(rect_of(&zones, &(0..zones.len()).collect::<Vec<_>>()), Some(area));
            }
        }
    }

    #[test]
    fn 간격은_바깥과_사이가_똑같다() {
        for gap in [0, 1, 7, 8, 15] {
            let z = preset("반반").zones(SCREEN, gap);
            assert_eq!(z[0].left, gap);
            assert_eq!(z[0].top, gap);
            assert_eq!(z[1].left - z[0].right, gap, "사이 간격 {gap}");
            assert_eq!(SCREEN.right - z[1].right, gap);
        }
    }

    #[test]
    fn 같은_방향으로_나누면_옆에_끼어든다() {
        let mut n = preset("반반");
        assert!(n.split_zone(1, Axis::Columns));
        let Node::Split { parts, .. } = &n else { panic!() };
        assert_eq!(parts.len(), 3);
        let w: Vec<i32> = n.zones(SCREEN, 0).iter().map(|z| z.width()).collect();
        assert_eq!(w, vec![960, 480, 480]);
    }

    #[test]
    fn 다른_방향으로_나누면_그_영역만_바뀐다() {
        let mut n = preset("반반");
        assert!(n.split_zone(0, Axis::Rows));
        let z = n.zones(SCREEN, 0);
        assert_eq!(z, vec![Rect::new(0, 0, 960, 520), Rect::new(0, 520, 960, 1040), Rect::new(960, 0, 1920, 1040)]);
    }

    #[test]
    fn 너무_잘게는_나눌_수_없다() {
        let mut n = Node::Zone;
        let mut tries = 0;
        while n.split_zone(0, Axis::Columns) {
            tries += 1;
            assert!(tries < 50);
        }
        assert!(n.zones(SCREEN, 0).iter().all(|z| z.width() >= 1920 / 21));
        let mut many = Node::Zone;
        for i in 0..200 {
            let k = i % many.count();
            many.split_zone(k, if i % 2 == 0 { Axis::Columns } else { Axis::Rows });
        }
        assert!(many.count() <= MAX_ZONES && many.is_valid());
    }

    #[test]
    fn 지우면_옆_영역이_채우고_마지막은_남는다() {
        let mut n = preset("4칸");
        assert!(n.remove_zone(0));
        assert_eq!(n.zones(SCREEN, 0)[0], Rect::new(0, 0, 960, 1040));
        assert!(n.remove_zone(0));
        assert_eq!(n.zones(SCREEN, 0), vec![Rect::new(0, 0, 1920, 520), Rect::new(0, 520, 1920, 1040)]);
        assert!(n.remove_zone(1));
        assert_eq!(n, Node::Zone);
        assert!(!n.remove_zone(0));
    }

    #[test]
    fn 지운_뒤_같은_방향_묶음은_합쳐진다() {
        // [A | (B / (C | D))]에서 B를 지우면 [A | C | D]
        let inner = split(Axis::Rows, &[(1, Node::Zone), (1, split(Axis::Columns, &[(1, Node::Zone), (1, Node::Zone)]))]);
        let mut n = split(Axis::Columns, &[(5000, Node::Zone), (5000, inner)]);
        assert!(n.remove_zone(1));
        let Node::Split { parts, .. } = &n else { panic!() };
        assert_eq!(parts.len(), 3);
        let w: Vec<i32> = n.zones(SCREEN, 0).iter().map(|z| z.width()).collect();
        assert_eq!(w, vec![960, 480, 480]);
    }

    #[test]
    fn 경계를_끌면_양옆만_바뀐다() {
        let mut n = preset("3등분");
        let before = n.zones(SCREEN, 0);
        let d = n.dividers(SCREEN)[0].clone();
        n.move_divider(SCREEN, &d, Point { x: 400, y: 10 });
        let z = n.zones(SCREEN, 0);
        assert!((z[0].right - 400).abs() <= 1);
        assert_eq!(z[2], before[2]);
        // 화면 밖까지 끌어도 최소 크기는 남는다.
        n.move_divider(SCREEN, &d, Point { x: -9999, y: 0 });
        assert!(n.zones(SCREEN, 0)[0].width() >= 95);
        n.move_divider(SCREEN, &d, Point { x: 9999, y: 0 });
        assert!(n.zones(SCREEN, 0)[1].width() >= 95);
    }

    #[test]
    fn 안쪽_묶음의_경계도_옮긴다() {
        let mut n = preset("크게 + 2칸");
        let ds = n.dividers(SCREEN);
        assert_eq!(ds.len(), 2);
        let d = ds.iter().find(|d| d.axis == Axis::Rows).unwrap();
        n.move_divider(SCREEN, d, Point { x: 0, y: 260 });
        assert!((n.zones(SCREEN, 0)[1].bottom - 260).abs() <= 1);
    }

    #[test]
    fn 커서_아래_영역을_고르고_경계에서는_합친다() {
        let z = preset("3등분").zones(SCREEN, 8);
        let at = |x, y| pick(&z, Point { x, y }, 20).unwrap().zones;
        assert_eq!(at(300, 500), vec![0]);
        assert_eq!(at(960, 500), vec![1]);
        assert_eq!(at(640, 500), vec![0, 1]);
        assert_eq!(at(0, 0), vec![0]);
        // 작업 표시줄 위처럼 영역 밖이면 가장 가까운 하나
        assert_eq!(at(1900, 1079), vec![2]);
        let q = preset("4칸").zones(SCREEN, 8);
        let all = pick(&q, Point { x: 960, y: 520 }, 20).unwrap();
        assert_eq!(all.rect, SCREEN.inset(8));
        assert_eq!(pick(&[], Point { x: 0, y: 0 }, 20), None);
    }

    #[test]
    fn 처음_보는_모니터는_비율에_맞춘다() {
        assert_eq!(default_for(1920, 1080).count(), 2);
        assert_eq!(default_for(3440, 1440).count(), 3);
        assert!(matches!(default_for(1080, 1920), Node::Split { axis: Axis::Rows, .. }));
    }
}
