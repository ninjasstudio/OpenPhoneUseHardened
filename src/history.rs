use crate::Route;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::VecDeque;

const LIMIT: usize = 50;
const MAX_BYTES: usize = 2 * 1024 * 1024;

#[derive(Serialize, Deserialize)]
pub struct Call {
    pub id: u64,
    pub time: u64,
    pub route: Route,
    pub mode: String,
    pub step: usize,
    pub prompt: String,
    pub status: String,
    pub answer: String,
    pub action: String,
}

#[derive(Default, Serialize, Deserialize)]
pub struct History {
    pub calls: VecDeque<Call>,
    pub searches: VecDeque<String>,
}

impl History {
    pub fn restore(data: &str) -> Option<Self> {
        let mut history: Self = serde_json::from_str(data).ok()?;
        for item in &mut history.calls {
            if matches!(item.status.as_str(), "Sending" | "Connecting" | "Live") {
                item.status = "Interrupted".into();
            }
            if item.action == "Checking screen" {
                item.action = "Tap unconfirmed".into();
            }
        }
        history.trim();
        Some(history)
    }

    pub fn trim(&mut self) {
        self.searches.truncate(10);
        self.calls.truncate(LIMIT);
        let mut size = 0;
        self.calls.retain(|item| {
            size += item.prompt.len() + item.answer.len();
            size <= MAX_BYTES
        });
    }

    pub fn update(&mut self, id: u64, change: impl FnOnce(&mut Call)) {
        // A clear or eviction during inference must never resurrect a call.
        if let Some(item) = self.calls.iter_mut().find(|c| c.id == id) {
            change(item);
            self.trim();
        }
    }

    pub fn remember(&mut self, query: &str) {
        let q = query.trim();
        if !q.is_empty() && q.encode_utf16().count() <= 128 {
            self.searches
                .retain(|s| s.to_lowercase() != q.to_lowercase());
            self.searches.push_front(q.into());
            self.trim();
        }
    }

    pub fn list(&self, query: &str) -> Value {
        let q = query.trim().to_lowercase();
        let rows: Vec<_> = self
            .calls
            .iter()
            .filter(|c| {
                q.is_empty()
                    || [
                        &c.prompt,
                        &c.answer,
                        &c.mode,
                        &c.status,
                        &c.action,
                        c.route.model(),
                    ]
                    .iter()
                    .any(|s| s.to_lowercase().contains(&q))
            })
            .map(|c| {
                json!({
                    "id":c.id, "time":c.time, "model":c.route.model(), "mode":c.mode,
                    "step":c.step, "status":c.status, "action":c.action,
                    "prompt":c.prompt.chars().take(120).collect::<String>(),
                    "answer":c.answer.chars().take(120).collect::<String>()
                })
            })
            .collect();
        json!({"items":rows, "searches":self.searches})
    }
}
