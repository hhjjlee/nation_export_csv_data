//! 기록 파일의 한 줄을 만들고, 오류가 몇 개인지 센다.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Level {
    /// 시작, 환경처럼 문제를 찾을 때 참고할 것
    Info,
    /// 뜻대로 되지 않았지만 앱이 정한 크기를 따르는 것처럼 오류는 아닌 것
    Warning,
    Error,
}

impl Level {
    fn mark(self) -> &'static str {
        match self {
            Level::Info => "[안내]",
            Level::Warning => "[주의]",
            Level::Error => "[오류]",
        }
    }
}

/// `time`은 `2026-12-29 14:03:05` 모양. 여러 줄짜리 내용도 한 줄로 만든다.
pub fn line(time: &str, level: Level, message: &str) -> String {
    let message = message.lines().map(str::trim).filter(|l| !l.is_empty()).collect::<Vec<_>>().join(" / ");
    format!("{time} {} {message}", level.mark())
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Summary {
    pub errors: usize,
    /// 마지막 오류가 난 때. `12월 29일 14:03`
    pub last: String,
}

pub fn summary(text: &str) -> Summary {
    let mark = Level::Error.mark();
    let errors = text.lines().filter(|l| l.get(20..).is_some_and(|rest| rest.starts_with(mark)));
    let mut out = Summary::default();
    for l in errors {
        out.errors += 1;
        let number = |a: usize| l.get(a..a + 2).and_then(|n| n.parse::<u32>().ok()).unwrap_or(0);
        out.last = format!("{}월 {}일 {}", number(5), number(8), l.get(11..16).unwrap_or(""));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn 오류만_세고_마지막_때를_알려_준다() {
        let text = [
            "1766880000 예전 버전의 기록 [오류] 아님".to_string(),
            line("2026-12-28 09:00:00", Level::Error, "설정을 저장하지 못함: 디스크 부족"),
            line("2026-12-29 14:03:05", Level::Error, "비정상 종료:\n  둘째 줄\n"),
            line("2026-12-29 15:00:00", Level::Warning, "앱이 정한 크기를 따름 [오류] 아님"),
        ]
        .join("\n");
        assert_eq!(text.lines().count(), 4);
        assert!(text.contains("[오류] 비정상 종료: / 둘째 줄\n"));
        assert_eq!(summary(&text), Summary { errors: 2, last: "12월 29일 14:03".into() });
        assert_eq!(summary(""), Summary::default());
    }
}
