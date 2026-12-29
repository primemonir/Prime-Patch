use crate::assets;
use crate::defs;
use const_format::concatcp;
use log::warn;
use serde::Deserialize;
use std::fs::File;
use std::io::Read;
use std::path::Path;
use std::process::Command;
use unicode_normalization::UnicodeNormalization;
use anyhow::Result;

const DEFAULT_RISK_JSON: &str = include_str!("../../../risk/risk.json");
const REMOTE_RISK_URL: &str =
    "https://raw.githubusercontent.com/KernelSU-Next/KernelSU-Next/risk/risk/risk.json";
const RISK_CACHE_PATH: &str = concatcp!(defs::CACHE_DIR, "risk.json");

const MAX_SCAN_BYTES_PER_FILE: u64 = 8 * 1024 * 1024;
/// Caps so a crafted zip cannot keep the scanner busy forever.
const MAX_SCAN_ENTRIES: usize = 10_000;
const MAX_SCAN_TOTAL_BYTES: u64 = 256 * 1024 * 1024;
/// Remote rules are small; anything bigger is not a risk catalog.
const MAX_RISK_JSON_BYTES: usize = 1024 * 1024;
/// Fetch remote rules at most this often; installs in between use the cache.
const RISK_CACHE_TTL: std::time::Duration = std::time::Duration::from_secs(24 * 60 * 60);

const RISK_CONFIG_MODULE_ID: &str = "internal.ksud.risk";
const RISK_CONFIG_KEY: &str = "risk.enabled";

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum RiskSeverity {
    Low,
    Medium,
    High,
    Extreme,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
pub struct RiskGroup {
    pub reason: String,
    pub severity: RiskSeverity,
    pub patterns: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RiskMatch {
    pub reason: String,
    pub severity: RiskSeverity,
}

#[derive(Debug, Clone, PartialEq, Eq, Deserialize)]
struct RiskCatalog {
    hash: String,
    rules: Vec<RiskGroup>,
}

fn parse_risk_catalog(json: &[u8]) -> Result<RiskCatalog, serde_json::Error> {
    serde_json::from_slice(json)
}

/// A catalog only counts if it actually protects something: an empty rule
/// set (the classic captive-portal/MITM answer) is invalid, as are absurd
/// rule/pattern counts that would make scanning itself a DoS.
fn is_valid_catalog(catalog: &RiskCatalog) -> bool {
    !catalog.hash.is_empty()
        && catalog.hash.len() <= 128
        && catalog.hash.bytes().all(|b| b.is_ascii_hexdigit())
        && !catalog.rules.is_empty()
        && catalog.rules.len() <= 1000
        && catalog.rules.iter().all(|rule| {
            !rule.patterns.is_empty()
                && rule.patterns.len() <= 1000
                && rule
                    .patterns
                    .iter()
                    .all(|pattern| !pattern.trim().is_empty() && pattern.len() <= 256)
        })
}

fn parse_valid_catalog(json: &[u8]) -> Option<RiskCatalog> {
    if json.len() > MAX_RISK_JSON_BYTES {
        return None;
    }
    parse_risk_catalog(json).ok().filter(is_valid_catalog)
}

pub fn should_update_risk_cache(local_json: &[u8], remote_json: &[u8]) -> bool {
    let Some(local) = parse_valid_catalog(local_json) else {
        // Local cache is unreadable/empty; only accept a *valid, non-empty*
        // remote catalog.
        return parse_valid_catalog(remote_json).is_some();
    };
    let Some(remote) = parse_valid_catalog(remote_json) else {
        // Remote is unreadable or empty (e.g. a hijacked response, captive
        // portal, or error page); never let it replace a valid local cache
        // and switch risk detection off.
        return false;
    };

    local.hash != remote.hash
}

fn fetch_remote_risk_json() -> Option<Vec<u8>> {
    // Wrap wget with the timeout applet so a blackholed/hijacked network
    // path cannot stall module installation indefinitely.
    // head -c caps the stream itself, so a hostile/fast endpoint cannot make
    // us buffer unbounded data before the size check below.
    let script = format!(
        "'{0}' timeout 15 '{0}' wget -q -O - -- '{1}' | '{0}' head -c {2}",
        assets::BUSYBOX_PATH,
        REMOTE_RISK_URL,
        MAX_RISK_JSON_BYTES + 1
    );
    let output = Command::new(assets::BUSYBOX_PATH)
        .args(["ash", "-c", &script])
        .output()
        .ok()?;

    if output.stdout.len() > MAX_RISK_JSON_BYTES {
        warn!("Remote risk rules exceed size cap, ignoring");
        return None;
    }
    if output.stdout.is_empty() {
        warn!("Failed to fetch risk rules from {REMOTE_RISK_URL}");
        return None;
    }

    Some(output.stdout)
}

fn load_risk_json() -> Vec<u8> {
    let cache_path = Path::new(RISK_CACHE_PATH);
    if let Err(err) = crate::utils::ensure_dir_exists(defs::CACHE_DIR) {
        warn!("Failed to ensure risk cache dir exists: {err}");
    }

    let local_bytes = std::fs::read(cache_path)
        .ok()
        .filter(|bytes| parse_valid_catalog(bytes).is_some());
    // Do not hit the network on every install: a fresh cache is enough.
    let cache_fresh = std::fs::metadata(cache_path)
        .and_then(|meta| meta.modified())
        .is_ok_and(|modified| modified.elapsed().is_ok_and(|age| age < RISK_CACHE_TTL));
    // A hijacked/captive-portal response must never poison the on-disk
    // cache, so only accept remote bytes that are a valid, non-empty catalog.
    let remote_bytes = if cache_fresh && local_bytes.is_some() {
        None
    } else {
        fetch_remote_risk_json().filter(|bytes| parse_valid_catalog(bytes).is_some())
    };

    match (local_bytes, remote_bytes) {
        (Some(local), Some(remote)) => {
            if should_update_risk_cache(&local, &remote) {
                if let Err(err) = std::fs::write(cache_path, &remote) {
                    warn!("Failed to update risk cache at {}: {err}", cache_path.display());
                }
                remote
            } else {
                local
            }
        }
        (Some(local), None) => local,
        (None, Some(remote)) => {
            if let Err(err) = std::fs::write(cache_path, &remote) {
                warn!("Failed to write risk cache at {}: {err}", cache_path.display());
            }
            remote
        }
        (None, None) => DEFAULT_RISK_JSON.as_bytes().to_vec(),
    }
}

struct CompiledRule {
    reason: String,
    severity: RiskSeverity,
    patterns: Vec<Vec<String>>,
}

fn tokenize_risk_text(text: &str) -> Vec<String> {
    normalize_risk_text(text)
        .split_whitespace()
        .map(str::to_owned)
        .collect()
}

fn load_compiled_rules() -> Vec<CompiledRule> {
    // The remote catalog is unsigned, so it is only ever allowed to *add*
    // rules on top of the bundled ones, never to remove or weaken them: a
    // MITM/captive-portal answer (empty or downgraded rules) therefore
    // cannot switch protection off. Removing a bundled rule takes an app
    // update, which is the safe direction to err in.
    let mut groups: Vec<RiskGroup> = serde_json::from_str::<RiskCatalog>(DEFAULT_RISK_JSON)
        .map(|catalog| catalog.rules)
        .unwrap_or_default();
    let risk_json = load_risk_json();
    if let Some(catalog) = parse_valid_catalog(&risk_json) {
        for group in catalog.rules {
            if !groups.contains(&group) {
                groups.push(group);
            }
        }
    } else {
        warn!("Risk catalog from cache/remote is invalid or empty; using bundled rules only.");
    }

    groups
        .into_iter()
        .map(|group| CompiledRule {
            patterns: group
                .patterns
                .iter()
                .map(|pattern| tokenize_risk_text(pattern))
                .filter(|tokens| !tokens.is_empty())
                .collect(),
            reason: group.reason,
            severity: group.severity,
        })
        .collect()
}

fn match_rules(rules: &[CompiledRule], text: &str) -> Option<RiskMatch> {
    let tokens = tokenize_risk_text(text);
    // Highest severity wins: a low/medium hit earlier in the catalog must not
    // mask an extreme one later in the same file.
    rules
        .iter()
        .filter(|rule| {
            rule.patterns.iter().any(|pattern| {
                tokens
                    .windows(pattern.len())
                    .any(|window| window == pattern.as_slice())
            })
        })
        .max_by_key(|rule| rule.severity)
        .map(|rule| RiskMatch {
            reason: rule.reason.clone(),
            severity: rule.severity,
        })
}

pub fn contains_risk_in_module(zip_path: &Path) -> Option<RiskMatch> {
    let rules = load_compiled_rules();
    if rules.is_empty() {
        return None;
    }

    let file = match File::open(zip_path) {
        Ok(file) => file,
        Err(err) => {
            warn!("Risk scan: failed to open {}: {err}", zip_path.display());
            return None;
        }
    };
    let mut archive = match zip::ZipArchive::new(file) {
        Ok(archive) => archive,
        Err(err) => {
            warn!("Risk scan: failed to read zip {}: {err}", zip_path.display());
            return None;
        }
    };

    if archive.len() > MAX_SCAN_ENTRIES {
        warn!("Risk scan: zip has too many entries, refusing to scan");
        return Some(RiskMatch {
            reason: "module zip has too many entries to scan safely".to_owned(),
            severity: RiskSeverity::High,
        });
    }
    let mut best: Option<RiskMatch> = None;
    let mut scanned_total: u64 = 0;
    let mut buffer: Vec<u8> = Vec::new();
    for index in 0..archive.len() {
        let entry = match archive.by_index(index) {
            Ok(entry) => entry,
            Err(err) => {
                warn!("Risk scan: failed to open zip entry #{index}: {err}");
                continue;
            }
        };
        if !entry.is_file() {
            continue;
        }

        let name = entry.name().to_owned();
        buffer.clear();
        if let Err(err) = entry.take(MAX_SCAN_BYTES_PER_FILE).read_to_end(&mut buffer) {
            warn!("Risk scan: failed to read {name}: {err}");
            continue;
        }

        scanned_total = scanned_total.saturating_add(buffer.len() as u64);
        if scanned_total > MAX_SCAN_TOTAL_BYTES {
            warn!("Risk scan: total scan budget exceeded");
            return Some(RiskMatch {
                reason: "module is too large to scan safely".to_owned(),
                severity: RiskSeverity::High,
            });
        }
        let text = String::from_utf8_lossy(&buffer);
        if let Some(risk_match) = match_rules(&rules, &text) {
            warn!("Risk rule hit in {name}: {}", risk_match.reason);
            if risk_match.severity == RiskSeverity::Extreme {
                return Some(risk_match);
            }
            if best
                .as_ref()
                .is_none_or(|current| risk_match.severity > current.severity)
            {
                best = Some(risk_match);
            }
        }
    }

    best
}

fn build_risk_block_message(severity: RiskSeverity, reason: &str) -> String {
    format!(
        "\n❌ Installation Blocked\n┌────────────────────────────────\n│ Module flagged by a security rule\n│\n│ Severity: {:?}\n│ Reason: {}\n└─────────────────────────────────\n",
        severity, reason
    )
}

pub fn print_risk_block(severity: RiskSeverity, reason: &str) {
    print!("{}", build_risk_block_message(severity, reason));
}

fn build_risk_timeout_block_message() -> String {
    "\n❌ Installation Stopped\n┌────────────────────────────────\n│ Permission confirmation timed out\n│ Module installation was not confirmed in time.\n└─────────────────────────────────\n"
        .to_owned()
}

pub fn print_risk_timeout_block() {
    print!("{}", build_risk_timeout_block_message());
}

fn build_risk_pause_prompt_message(severity: RiskSeverity, reason: &str) -> String {
    format!(
        "\n⚠️  Installation Paused\n┌────────────────────────────────\n│ Module flagged by a security rule\n│\n│ Severity: {:?}\n│ Reason: {}\n│\n│ Press the volume-down key within 5 seconds to continue.\n└─────────────────────────────────\n",
        severity, reason
    )
}

pub fn print_risk_pause_prompt(severity: RiskSeverity, reason: &str) {
    print!("{}", build_risk_pause_prompt_message(severity, reason));
}

fn normalize_risk_text(text: &str) -> String {
    text.nfkc()
        .flat_map(|character| character.to_lowercase())
        .map(|character| {
            if character.is_alphanumeric() {
                character
            } else {
                ' '
            }
        })
        .collect::<String>()
}

pub fn is_risk_detection_enabled() -> bool {
    match crate::module_config::get_config_value(
        RISK_CONFIG_MODULE_ID,
        RISK_CONFIG_KEY,
        crate::module_config::ConfigType::Persist,
    ) {
        Ok(Some(value)) => crate::module_config::parse_bool_config(&value),
        Ok(None) | Err(_) => true,
    }
}

pub fn set_risk_detection_enabled(enabled: bool) -> Result<()> {
    crate::module_config::set_config_value(
        RISK_CONFIG_MODULE_ID,
        RISK_CONFIG_KEY,
        &enabled.to_string(),
        crate::module_config::ConfigType::Persist,
    )?;

    if enabled {
        println!("Enabled");
    } else {
        println!("Disabled");
    }

    Ok(())
}

pub fn risk_detection_status() -> Result<()> {
    if is_risk_detection_enabled() {
        println!("Enabled");
    } else {
        println!("Disabled");
    }

    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn risk_cache_diff_detects_change() {
        let local = br#"{"hash":"abc","rules":[{"reason":"demo","severity":"low","patterns":["alpha"]}]}"#;
        let remote_same = br#"{"hash":"abc","rules":[{"reason":"demo","severity":"low","patterns":["alpha"]}]}"#;
        let remote_diff = br#"{"hash":"def","rules":[{"reason":"demo","severity":"low","patterns":["beta"]}]}"#;

        assert!(!should_update_risk_cache(local, remote_same));
        assert!(should_update_risk_cache(local, remote_diff));
    }

    #[test]
    fn garbage_remote_never_replaces_cache() {
        let local = br#"{"hash":"abc","rules":[{"reason":"demo","severity":"low","patterns":["alpha"]}]}"#;
        let garbage = b"<html>302 Found - redirect to carrier portal</html>";

        // Hijacked/garbage remote responses must not win over a valid local cache.
        assert!(!should_update_risk_cache(local, garbage));
    }

    #[test]
    fn valid_remote_can_replace_corrupted_local() {
        let garbage = b"not json at all";
        let remote = br#"{"hash":"abc","rules":[{"reason":"demo","severity":"low","patterns":["alpha"]}]}"#;

        assert!(should_update_risk_cache(garbage, remote));
        // Both corrupted: keep what we have rather than swapping garbage.
        assert!(!should_update_risk_cache(garbage, garbage));
    }

    #[test]
    fn empty_rules_remote_never_replaces_cache() {
        // The captive-portal/MITM answer that used to switch detection off.
        let local = br#"{"hash":"abc","rules":[{"reason":"demo","severity":"extreme","patterns":["alpha"]}]}"#;
        let empty = br#"{"hash":"def","rules":[]}"#;
        assert!(!should_update_risk_cache(local, empty));
        assert!(parse_valid_catalog(empty).is_none());
    }

    #[test]
    fn match_rules_returns_highest_severity_not_first() {
        let rules = vec![
            CompiledRule {
                reason: "low first".to_owned(),
                severity: RiskSeverity::Low,
                patterns: vec![tokenize_risk_text("alpha")],
            },
            CompiledRule {
                reason: "extreme later".to_owned(),
                severity: RiskSeverity::Extreme,
                patterns: vec![tokenize_risk_text("beta")],
            },
        ];
        let hit = match_rules(&rules, "alpha and beta").unwrap();
        assert_eq!(hit.severity, RiskSeverity::Extreme);
        assert_eq!(hit.reason, "extreme later");
    }

    #[test]
    fn timeout_block_omits_duplicate_risk_details() {
        let message = build_risk_timeout_block_message();

        assert!(message.contains("Installation Blocked"));
        assert!(!message.contains("Severity:"));
        assert!(!message.contains("Reason:"));
    }

    #[test]
    fn match_rules_finds_hit_in_arbitrary_text() {
        let rules = vec![CompiledRule {
            reason: "demo".to_owned(),
            severity: RiskSeverity::High,
            patterns: vec![tokenize_risk_text("evil payload")],
        }];

        let hit = match_rules(&rules, "#!/system/bin/sh\nrun EVIL-Payload now").unwrap();
        assert_eq!(hit.severity, RiskSeverity::High);
        assert!(match_rules(&rules, "evil and payload").is_none());
    }
}