//! The JNI contract's two sides declare the same functions (docs/android.md, "JNI
//! contract"): every `external fun` in `Native.kt` has an export in `src/jni.rs` with as
//! many parameters, and the reverse. A missing or misspelt export, or one whose parameters
//! drifted, otherwise fails only on the phone, at the first call. Types aren't compared:
//! the doc comment on each export quotes its Kotlin signature, for review.

use std::collections::BTreeMap;
use std::path::Path;

fn read(relative: &str) -> String {
    let manifest = std::env::var_os("CARGO_MANIFEST_DIR").expect("cargo test sets it");
    let path = Path::new(&manifest).join(relative);
    std::fs::read_to_string(&path).unwrap_or_else(|error| panic!("{}: {error}", path.display()))
}

/// Every function declared after `prefix` in `text`, with how many parameters it takes
/// (counted as the `name: Type` pairs between its parentheses, which neither side nests).
fn functions<'a>(text: &'a str, prefix: &str) -> BTreeMap<&'a str, usize> {
    text.match_indices(prefix)
        .map(|(at, _)| {
            let rest = &text[at + prefix.len()..];
            let open = rest.find('(').expect("a parameter list");
            let close = open + rest[open..].find(')').expect("its end");
            let name = rest[..open].split('<').next().expect("a name");
            let parameters = rest[open + 1..close]
                .split(',')
                .filter(|parameter| parameter.contains(':'))
                .count();
            (name, parameters)
        })
        .collect()
}

#[test]
fn kotlin_and_rust_declare_the_same_native_functions() {
    let kotlin = read("../../android/app/src/main/kotlin/io/github/zoeyyoussef/gth/Native.kt");
    let rust = read("src/jni.rs");
    let declared = functions(&kotlin, "    external fun ");
    // Every export also takes the JNIEnv and the `Native` object.
    let exported: BTreeMap<&str, usize> = functions(
        &rust,
        "extern \"system\" fn Java_io_github_zoeyyoussef_gth_Native_",
    )
    .into_iter()
    .map(|(name, parameters)| (name, parameters - 2))
    .collect();
    assert!(declared.len() >= 15, "{declared:?}");
    assert_eq!(
        declared, exported,
        "names and parameter counts: Native.kt (left) and jni.rs (right) differ"
    );
    assert_eq!(declared["setSurface"], 4);
    assert_eq!(declared["axes"], 8);
    // Each export's doc comment quotes the Kotlin declaration it implements.
    for name in declared.keys() {
        assert!(
            rust.contains(&format!("/// `external fun {name}(")),
            "{name}'s doc comment"
        );
    }
    assert!(kotlin.contains("System.loadLibrary(\"gth_android\")"));
}
