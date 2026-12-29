//! 윈도우와 맞닿는 부분.
//!
//! 끌기 알림과 타이머는 모두 메시지 루프의 맨 바깥에서만 처리한다. 그래서 윈도우 함수를
//! 부르는 도중에 같은 상태를 다시 건드리는 일이 없다.
pub mod app;
mod editor;
mod handles;
mod monitors;
mod overlay;
mod paint;
mod place;
mod report;
mod session;
mod startup;
mod theme;
mod tray;
mod util;
mod windows;
