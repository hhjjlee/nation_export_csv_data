fn main() {
    println!("cargo:rerun-if-changed=assets");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") {
        // 통합 시험 프로그램에는 넣지 않고 본 프로그램에만 아이콘과 매니페스트를 넣는다.
        embed_resource::compile_for("assets/app.rc", ["window-zones"], embed_resource::NONE)
            .manifest_required()
            .unwrap();
    }
}
