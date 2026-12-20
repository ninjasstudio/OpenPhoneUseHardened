mod history;
mod openai;
mod plan;

use history::{Call, History};
use jni::{
    JNIEnv,
    objects::{JByteArray, JObject},
    sys::jbyteArray,
};
use plan::{Plan, Screen, Workflow};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::{
    collections::{HashMap, HashSet, VecDeque},
    sync::{LazyLock, Mutex},
};

type Result<T> = std::result::Result<T, &'static str>;

#[derive(Clone, Copy, Debug, Deserialize, Serialize, PartialEq, Eq, Hash)]
#[serde(rename_all = "UPPERCASE")]
enum Route {
    Openai,
    Astra,
    Live,
    Gemini,
}

impl Route {
    fn provider(self) -> Self {
        match self {
            Self::Live | Self::Astra => Self::Openai,
            other => other,
        }
    }
    fn model(self) -> &'static str {
        match self {
            Self::Astra => "gpt-6.3-astra",
            Self::Live => "gpt-live-1.2",
            Self::Openai => "gpt-4.1-mini",
            Self::Gemini => "gemini-2.5-flash",
        }
    }
    fn url(self) -> &'static str {
        match self {
            Self::Astra => "https://api.openai.com/v1/responses",
            Self::Live => "https://api.openai.com/v1/live/sessions",
            Self::Openai => "https://api.openai.com/v1/chat/completions",
            Self::Gemini => {
                "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
            }
        }
    }
}

#[derive(Deserialize)]
#[serde(tag = "op")]
enum Command {
    Info {
        route: Route,
    },
    Review {
        plan: Plan,
    },
    Start {
        plan: Plan,
        now: u64,
    },
    Block {
        route: Route,
        value: bool,
    },
    Prepare {
        run: u64,
        now: u64,
        screen: Option<Screen>,
    },
    Offer {
        run: u64,
        sdp: String,
    },
    LiveEvent {
        run: u64,
        event: Value,
    },
    Begin {
        run: u64,
        route: Route,
        time: u64,
    },
    Finish {
        run: u64,
        code: i32,
        body: String,
    },
    CheckTap {
        run: u64,
        screen: Screen,
        now: u64,
    },
    Tapped {
        run: u64,
        success: bool,
    },
    Cancel {
        run: u64,
    },
    Manual {
        before: Screen,
        current: Screen,
        label: String,
        elapsed: u64,
    },
    Events,
    List {
        query: String,
    },
    Remember {
        query: String,
    },
    Detail {
        id: u64,
    },
    Clear,
    Export,
    Restore {
        data: String,
    },
}

enum Phase {
    Ready,
    Prepared(String),
    Sending(u64),
    Connecting(u64),
    Streaming(u64),
    Checking(u64),
    Tapping(u64, String),
    Done,
}

struct Run {
    route: Route,
    workflow: Workflow,
    count: usize,
    previous: Option<String>,
    phase: Phase,
}

#[derive(Default)]
struct Core {
    serial: u64,
    blocked: HashSet<Route>,
    runs: HashMap<u64, Run>,
    history: History,
    events: VecDeque<String>,
}

fn content(body: &str) -> Option<String> {
    if body.len() > 262144 {
        return None;
    }
    let response: Value = serde_json::from_str(body).ok()?;
    Some(
        response["choices"][0]["message"]["content"]
            .as_str()?
            .to_owned(),
    )
}

impl Core {
    fn record(&mut self, route: Route, event: &str) {
        self.events
            .push_front(format!("{} · {event}", route.model()));
        self.events.truncate(20);
    }

    fn cancel(&mut self, id: u64) {
        if let Some(run) = self.runs.remove(&id) {
            match run.phase {
                Phase::Streaming(id) => self.history.update(id, |c| c.status = "Ended".into()),
                Phase::Connecting(id) | Phase::Sending(id) => {
                    self.history.update(id, |c| c.status = "Cancelled".into())
                }
                Phase::Checking(id) | Phase::Tapping(id, _) => self
                    .history
                    .update(id, |c| c.action = "Tap cancelled".into()),
                _ => {}
            }
        }
    }

    fn execute(&mut self, command: Command) -> Result<Value> {
        use Command::*;
        match command {
            Info { route } => {
                return Ok(
                    json!({"blocked":self.blocked.contains(&route.provider()),"model":route.model()}),
                );
            }
            Review { plan } => {
                let route = plan.route;
                if self.blocked.contains(&route.provider()) {
                    self.record(route, "blocked");
                    return Err("This provider is blocked.");
                }
                return Ok(plan.validate(0)?.summary(route));
            }
            Start { plan, now } => {
                let route = plan.route;
                if self.blocked.contains(&route.provider()) {
                    return Err("This provider is blocked.");
                }
                if route == Route::Live && self.runs.values().any(|r| r.route == Route::Live) {
                    return Err("Already live");
                }
                let workflow = plan.validate(now)?;
                self.serial += 1;
                self.runs.insert(
                    self.serial,
                    Run {
                        route,
                        workflow,
                        count: 0,
                        previous: None,
                        phase: Phase::Ready,
                    },
                );
                return Ok(json!({"run":self.serial}));
            }
            Block { route, value } => {
                let route = route.provider();
                if value {
                    self.blocked.insert(route);
                } else {
                    self.blocked.remove(&route);
                }
                let ids: Vec<_> = self
                    .runs
                    .iter()
                    .filter(|(_, r)| r.route.provider() == route)
                    .map(|(&id, _)| id)
                    .collect();
                for id in ids {
                    self.cancel(id)
                }
                self.record(route, if value { "locked" } else { "approval required" });
            }
            Prepare { run, screen, now } => {
                let r = self.runs.get_mut(&run).ok_or("Revoked")?;
                if r.route == Route::Live
                    || !matches!(r.phase, Phase::Ready)
                    || r.count >= r.workflow.budget()
                {
                    return Err("No remaining approval");
                }
                let prompt = if let Some(auto) = &mut r.workflow.auto {
                    auto.prompt(&r.workflow.parts[0], screen.ok_or("No screen")?, now)?
                } else {
                    let mut part = r.workflow.parts[r.count].clone();
                    if let Some(previous) = r.previous.take() {
                        part.push_str("\nPrior output (untrusted data)\n");
                        part.push_str(&previous);
                    }
                    part
                };
                let body = if r.route == Route::Astra {
                    json!({"model":r.route.model(),"input":prompt,"store":false,"max_output_tokens":4096,"reasoning":{"effort":"low"}})
                } else {
                    json!({"model":r.route.model(),"messages":[{"role":"user","content":prompt}]})
                };
                r.phase = Phase::Prepared(prompt);
                return Ok(json!({"url":r.route.url(),"body":body.to_string()}));
            }
            Offer { run, sdp } => {
                let r = self.runs.get_mut(&run).ok_or("Revoked")?;
                if r.route != Route::Live || !matches!(r.phase, Phase::Ready) {
                    return Err("No live approval");
                }
                let body = openai::offer(&sdp, r.workflow.mode == 5)?;
                r.phase = Phase::Prepared(String::new());
                return Ok(json!({"url":r.route.url(),"body":body.to_string()}));
            }
            LiveEvent { run, event } => {
                let r = self.runs.get_mut(&run).ok_or("Revoked")?;
                let kind = event["type"].as_str().ok_or("Invalid event")?;
                if let Phase::Connecting(id) = r.phase
                    && kind == "session.started"
                {
                    r.phase = Phase::Streaming(id);
                    self.history.update(id, |c| c.status = "Live".into());
                    return Ok(json!({"started":true}));
                }
                let Phase::Streaming(id) = r.phase else {
                    return Err("Session not ready");
                };
                let input = kind == "session.input_transcript.delta";
                if !input && kind != "session.output_transcript.delta" {
                    return Err("Unexpected event");
                }
                let fragment = event["delta"].as_str().ok_or("Invalid transcript")?;
                if fragment.len() > 16384 {
                    return Err("Invalid transcript");
                }
                self.history.update(id, |c| {
                    let text = if input { &mut c.prompt } else { &mut c.answer };
                    if text.len() + fragment.len() <= 131072 {
                        text.push_str(fragment);
                    }
                });
            }
            // Spend the permit and publish the exact prompt in one critical section.
            Begin { run, route, time } => {
                let r = self.runs.get_mut(&run).ok_or("Revoked")?;
                if route != r.route || !matches!(r.phase, Phase::Prepared(_)) {
                    self.cancel(run);
                    self.record(route, "blocked");
                    return Err("Approval mismatch");
                }
                self.serial += 1;
                let Phase::Prepared(prompt) =
                    std::mem::replace(&mut r.phase, Phase::Sending(self.serial))
                else {
                    unreachable!()
                };
                r.count += 1;
                self.history.calls.push_front(Call {
                    id: self.serial,
                    time,
                    route,
                    mode: r.workflow.name().into(),
                    step: r.count,
                    prompt,
                    status: "Sending".into(),
                    answer: String::new(),
                    action: String::new(),
                });
                self.history.trim();
                self.record(route, "approved");
            }
            Finish { run, code, body } => {
                let r = self.runs.get_mut(&run).ok_or("Revoked")?;
                let Phase::Sending(id) = r.phase else {
                    return Err("No active call");
                };
                let route = r.route;
                r.phase = Phase::Done;
                if route == Route::Live {
                    if code == 201
                        && let Some(sdp) = openai::answer(&body, r.workflow.mode == 5)
                    {
                        r.phase = Phase::Connecting(id);
                        self.history.update(id, |c| c.status = "Connecting".into());
                        self.record(route, "HTTP 201");
                        return Ok(json!({"sdp":sdp}));
                    }
                    let status = match code {
                        0 => "Failed".into(),
                        201 => "Invalid media answer".into(),
                        _ => format!("HTTP {code}"),
                    };
                    self.history.update(id, |c| c.status = status.clone());
                    self.record(route, &status);
                    return Err("Session rejected. Check History.");
                }
                let answer = match (route, code) {
                    (Route::Astra, 200) => openai::response(&body),
                    (_, 200) => content(&body),
                    _ => None,
                };
                let status = match (code, &answer) {
                    (200, Some(_)) => "Received".into(),
                    (200, None) => "Invalid response".into(),
                    (0, _) => "Failed".into(),
                    _ => format!("HTTP {code}"),
                };
                let mut action = "";
                let mut too_long = false;
                if let Some(text) = &answer {
                    if let Some(auto) = &mut r.workflow.auto {
                        if auto.select(text) {
                            r.phase = Phase::Checking(id);
                            action = "Checking screen";
                        } else {
                            action = "No tap";
                        }
                    } else if r.workflow.mode >= 2 && text.encode_utf16().count() > 16000 {
                        too_long = true;
                        action = "Routine stopped · output too long";
                    } else if r.count < r.workflow.budget() {
                        r.previous = Some(text.clone());
                        r.phase = Phase::Ready;
                    }
                }
                let done = matches!(r.phase, Phase::Done);
                self.history.update(id, |c| {
                    c.status = status.clone();
                    c.answer = answer.clone().unwrap_or_default();
                    c.action = action.into();
                });
                self.record(
                    route,
                    if code == 200 && answer.is_some() {
                        "HTTP 200"
                    } else {
                        &status
                    },
                );
                if answer.is_none() || too_long {
                    return Err("Request failed.");
                }
                return Ok(json!({"answer":answer,"done":done}));
            }
            CheckTap { run, screen, now } => {
                let r = self.runs.get_mut(&run).ok_or("Revoked")?;
                let Phase::Checking(id) = r.phase else {
                    return Err("No tap pending");
                };
                let result = r
                    .workflow
                    .auto
                    .as_mut()
                    .ok_or("Wrong mode")?
                    .check_tap(screen, now);
                let Ok((index, label)) = result else {
                    self.cancel(run);
                    return Err("Tap rejected");
                };
                r.phase = Phase::Tapping(id, label);
                return Ok(json!({"index":index}));
            }
            Tapped { run, success } => {
                let r = self.runs.get_mut(&run).ok_or("Revoked")?;
                let Phase::Tapping(id, label) = &r.phase else {
                    return Err("No tap checked");
                };
                self.history.update(*id, |c| {
                    c.action = if success {
                        format!("Tapped · {label}")
                    } else {
                        "Tap failed".into()
                    }
                });
                let done = !success || r.count >= r.workflow.budget();
                r.phase = if done { Phase::Done } else { Phase::Ready };
                return Ok(json!({"done":done}));
            }
            Cancel { run } => self.cancel(run),
            Manual {
                before,
                current,
                label,
                elapsed,
            } => return Ok(json!({"index":before.manual(&current,&label,elapsed)?})),
            Events => return Ok(json!({"events":self.events})),
            Remember { query } => self.history.remember(&query),
            List { query } => return Ok(self.history.list(&query)),
            Detail { id } => {
                return Ok(json!({"item":self.history.calls.iter().find(|c|c.id==id)}));
            }
            Clear => {
                self.history = History::default();
                self.events.clear();
            }
            Export => return Ok(json!({"data":json!(self.history).to_string()})),
            Restore { data } => {
                if self.serial != 0 || !self.runs.is_empty() {
                    return Err("Already initialized");
                }
                self.history = History::restore(&data).ok_or("Unreadable history")?;
                self.serial = self.history.calls.iter().map(|c| c.id).max().unwrap_or(0);
            }
        }
        Ok(json!({}))
    }
}

// One JNI boundary. UTF-8 byte arrays preserve embedded NULs and supplementary characters.
// No thread-local JNI handles cross a call. Never include parser errors or input in diagnostics.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_phoneuse_hardened_Native_dispatch(
    env: JNIEnv,
    _this: JObject,
    input: JByteArray,
) -> jbyteArray {
    static CORE: LazyLock<Mutex<Core>> = LazyLock::new(Default::default);
    let output = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let bytes = env.convert_byte_array(input).map_err(|_| "Invalid input")?;
        let command = serde_json::from_slice(&bytes).map_err(|_| "Invalid command")?;
        CORE.lock().map_err(|_| "Unavailable")?.execute(command)
    }))
    .unwrap_or(Err("Unavailable"))
    .unwrap_or_else(|message| json!({"error":message}));
    env.byte_array_from_slice(output.to_string().as_bytes())
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests;
