//! `temps-reel.json`, que le manifeste donne à l'app.

use serde_json::Value;

#[test]
fn chaque_reseau_existe_et_a_une_adresse_https() {
    let list: Value = serde_json::from_str(include_str!("../temps-reel.json")).unwrap();
    let regions = include_str!("../regions.toml");
    let urls = |v: &Value, who: &str| {
        let a = v["flux"].as_array().unwrap();
        assert!(!a.is_empty(), "{who}");
        for u in a {
            assert!(u.as_str().unwrap().starts_with("https://"), "{who}");
        }
    };
    for (key, v) in list["reseaux"].as_object().unwrap() {
        assert!(regions.contains(&format!("prefix = \"{key}:\"")), "{key}");
        urls(v, key);
    }
    for v in list["debuts"].as_array().unwrap() {
        urls(v, v["debut"].as_str().unwrap());
    }
    assert!(list["trains"].as_str().unwrap().starts_with("https://"));
}
