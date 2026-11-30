//! MT5 alert inbox: the Trading Tool (MetaTrader 5) writes one small .txt file per alert
//! into MT5's shared folder `%APPDATA%\MetaQuotes\Terminal\Common\Files\RandomPush\outbox`
//! (as .tmp, then renamed to .txt). Every few seconds Random Push lists that folder; for each
//! .txt it shows its own Windows popup, pushes the text to the quick-push device (the last
//! device used), and deletes the file. CPU-light: one directory listing every 3 s, nothing else.

use crate::engine::Core;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;

const CHECK_EVERY: Duration = Duration::from_secs(3);

fn outbox() -> Option<PathBuf> {
    Some(dirs::data_dir()?.join("MetaQuotes").join("Terminal").join("Common").join("Files").join("RandomPush").join("outbox"))
}

pub fn start(core: Arc<Core>) {
    std::thread::spawn(move || loop {
        std::thread::sleep(CHECK_EVERY);
        if let Some(dir) = outbox() {
            check(&core, &dir);
        }
    });
}

fn check(core: &Arc<Core>, dir: &PathBuf) {
    let Ok(rd) = std::fs::read_dir(dir) else { return }; // no folder = no MT5 alerts yet
    let mut files: Vec<PathBuf> = rd
        .flatten()
        .map(|e| e.path())
        .filter(|p| p.extension().map_or(false, |x| x.eq_ignore_ascii_case("txt")))
        .collect();
    if files.is_empty() {
        return;
    }
    files.sort(); // TPA_<time>_<n>.txt -> oldest first
    for f in files {
        let Ok(bytes) = std::fs::read(&f) else { continue };
        let text = String::from_utf8_lossy(&bytes).trim().to_string();
        if text.is_empty() {
            let _ = std::fs::remove_file(&f);
            continue;
        }
        // a push is still running: leave the file, it goes out on a later check
        if core.progress.lock().unwrap().active {
            return;
        }
        let (popup, title) = (core.settings.lock().unwrap().popup, "MT5 alert");
        let target = core.quick_target();
        let pushed = match &target {
            Some(t) => match core.start_push(t.clone(), vec![], text.clone()) {
                Ok(()) => true,
                Err(e) if e.contains("already running") => return,
                Err(_) => false,
            },
            None => false,
        };
        let _ = std::fs::remove_file(&f);
        if popup {
            let to = target
                .and_then(|t| core.peers.lock().unwrap().get(&t).map(|p| p.name.clone()))
                .filter(|_| pushed)
                .map(|n| format!("\n→ pushed to {n}"))
                .unwrap_or_else(|| "\n(not pushed: no device or no sync key)".into());
            // no ping here: the Trading Tool already speaks the alert
            *core.popup_data.lock().unwrap() =
                serde_json::json!({"kind": "info", "title": title, "body": format!("{text}{to}"), "text": text});
            crate::popup::show(&core.app);
        }
        // one alert per check keeps popups readable; the rest follow 3 s apart
        return;
    }
}
