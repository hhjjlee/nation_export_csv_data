use super::layout::{default_for, Node};
use serde::{Deserialize, Serialize};
use std::fs;
use std::io;
use std::path::Path;

pub const MAX_GAP: i32 = 32;

/// 모니터를 알아보는 정보.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct MonitorKey {
    /// 윈도우가 주는 장치 경로. 단자를 바꿔 꽂으면 달라질 수 있다.
    pub id: String,
    pub width: i32,
    pub height: i32,
}

impl MonitorKey {
    /// 장치 경로 가운데 제조사·모델 부분. `\\?\DISPLAY#GSM5B08#5&1a..#{..}`에서 `GSM5B08`.
    fn model(&self) -> Option<&str> {
        let mut parts = self.id.split('#');
        parts.next()?.ends_with("DISPLAY").then(|| parts.next()).flatten()
    }

    fn looks_like(&self, o: &MonitorKey) -> bool {
        self.model().is_some() && self.model() == o.model() && self.width == o.width && self.height == o.height
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Saved {
    pub monitor: MonitorKey,
    pub layout: Node,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct Config {
    /// 영역 사이 간격(배율 100% 기준 픽셀).
    pub gap: i32,
    /// 맞춰 둔 창 사이에 조절 막대를 둘지
    pub handles: bool,
    pub monitors: Vec<Saved>,
}

impl Default for Config {
    fn default() -> Self {
        Self { gap: 8, handles: true, monitors: Vec::new() }
    }
}

impl Config {
    /// 이 모니터에 저장해 둔 항목. 경로가 바뀌었어도 같은 모델·해상도면 이어서 쓴다.
    /// 단, 지금 연결된 다른 모니터의 것은 가져오지 않는다.
    fn position(&self, key: &MonitorKey, connected: &[MonitorKey]) -> Option<usize> {
        self.monitors.iter().position(|s| s.monitor.id == key.id).or_else(|| {
            self.monitors.iter().rposition(|s| {
                s.monitor.looks_like(key) && !connected.iter().any(|c| c.id == s.monitor.id)
            })
        })
    }

    pub fn layout(&self, key: &MonitorKey, connected: &[MonitorKey]) -> Node {
        match self.position(key, connected) {
            Some(i) => self.monitors[i].layout.clone(),
            None => default_for(key.width, key.height),
        }
    }

    pub fn set_layout(&mut self, key: &MonitorKey, layout: Node) {
        self.monitors.retain(|s| s.monitor.id != key.id);
        self.monitors.push(Saved { monitor: key.clone(), layout });
        // 거쳐 간 모니터가 끝없이 쌓이지 않도록 오래된 것부터 버린다.
        if self.monitors.len() > 32 {
            self.monitors.remove(0);
        }
    }

    fn sanitize(mut self) -> Self {
        self.gap = self.gap.clamp(0, MAX_GAP);
        self.monitors.retain(|s| s.layout.is_valid());
        self
    }

    /// 설정을 읽는다. 파일이 없으면 None. 깨졌으면 원본을 `.손상`으로 남기고 기본값을 쓴다.
    pub fn load(path: &Path) -> Option<Self> {
        let text = fs::read_to_string(path).ok()?;
        match serde_json::from_str::<Config>(text.trim_start_matches('\u{feff}')) {
            Ok(c) => Some(c.sanitize()),
            Err(_) => {
                let _ = fs::rename(path, path.with_extension("json.손상"));
                Some(Self::default())
            }
        }
    }

    /// 임시 파일에 쓴 뒤 바꿔치기해서, 저장 중 전원이 꺼져도 설정이 깨지지 않게 한다.
    pub fn save(&self, path: &Path) -> io::Result<()> {
        if let Some(dir) = path.parent() {
            fs::create_dir_all(dir)?;
        }
        let tmp = path.with_extension("json.임시");
        fs::write(&tmp, serde_json::to_vec_pretty(self)?)?;
        fs::rename(&tmp, path)
    }
}

#[cfg(test)]
mod tests {
    use super::super::layout::presets;
    use super::*;

    fn key(id: &str) -> MonitorKey {
        MonitorKey { id: id.into(), width: 2560, height: 1440 }
    }

    const A: &str = r"\\?\DISPLAY#GSM5B08#5&1a2b&0&UID1#{e6f0}";
    const B: &str = r"\\?\DISPLAY#GSM5B08#5&1a2b&0&UID2#{e6f0}";
    const C: &str = r"\\?\DISPLAY#GSM5B08#5&9999&0&UID7#{e6f0}";
    const D: &str = r"\\?\DISPLAY#DEL40F3#5&9999&0&UID7#{e6f0}";

    #[test]
    fn 같은_모델_두_대도_따로_기억한다() {
        let mut c = Config::default();
        let on = [key(A), key(B)];
        c.set_layout(&on[0], presets()[1].1.clone());
        assert_eq!(c.layout(&on[0], &on).count(), 3);
        // B는 아직 고른 적이 없으므로 A의 배치를 가져오지 않는다.
        assert_eq!(c.layout(&on[1], &on).count(), 2);
        c.set_layout(&on[1], Node::Zone);
        assert_eq!(c.layout(&on[0], &on).count(), 3);
        assert_eq!(c.layout(&on[1], &on).count(), 1);
    }

    #[test]
    fn 단자를_바꿔_꽂아도_배치를_이어_쓴다() {
        let mut c = Config::default();
        c.set_layout(&key(A), presets()[6].1.clone());
        assert_eq!(c.layout(&key(C), &[key(C)]).count(), 4);
        assert_eq!(c.layout(&key(D), &[key(D)]).count(), 2);
    }

    #[test]
    fn 저장하고_다시_읽는다() {
        let dir = std::env::temp_dir().join(format!("wz-{}", std::process::id()));
        let path = dir.join("안쪽").join("설정.json");
        assert_eq!(Config::load(&path), None);
        let mut c = Config { gap: 12, ..Default::default() };
        c.set_layout(&key(A), presets()[7].1.clone());
        c.save(&path).unwrap();
        c.save(&path).unwrap();
        assert_eq!(Config::load(&path), Some(c));

        fs::write(&path, "{깨진 파일").unwrap();
        assert_eq!(Config::load(&path), Some(Config::default()));
        assert!(path.with_extension("json.손상").exists());

        // 잘못된 값은 그 항목만 버린다.
        fs::write(&path, r#"{"gap":999,"monitors":[{"monitor":{"id":"x","width":1,"height":1},"layout":{"split":{"axis":"rows","parts":[]}}}]}"#).unwrap();
        assert_eq!(Config::load(&path), Some(Config { gap: MAX_GAP, ..Default::default() }));
        fs::remove_dir_all(dir).unwrap();
    }
}
