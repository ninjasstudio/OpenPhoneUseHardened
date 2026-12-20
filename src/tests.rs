use super::*;
use Command::*;
use Route::*;

fn plan(route: Route, mode: u8, draft: &str) -> Plan {
    Plan {
        route,
        mode,
        draft: draft.into(),
        owner: "org.example".into(),
        labels: "Next\nFinish".into(),
    }
}
fn start(c: &mut Core, plan: Plan) -> u64 {
    c.execute(Start { plan, now: 10 }).unwrap()["run"]
        .as_u64()
        .unwrap()
}
fn prepare(run: u64) -> Command {
    Prepare {
        run,
        now: 10,
        screen: None,
    }
}
fn begin(run: u64, route: Route) -> Command {
    Begin {
        run,
        route,
        time: 500,
    }
}
fn finish(run: u64, answer: &str) -> Command {
    Finish {
        run,
        code: 200,
        body: json!({"choices":[{"message":{"content":answer}}]}).to_string(),
    }
}
fn screen(labels: &[&str]) -> Screen {
    serde_json::from_value(json!({"owner":"org.example","window":1,"labels":labels})).unwrap()
}
fn step(run: u64, labels: &[&str]) -> Command {
    Prepare {
        run,
        now: 20,
        screen: Some(screen(labels)),
    }
}
fn search(c: &Core, q: &str) -> Vec<Value> {
    c.history.list(q)["items"].as_array().unwrap().clone()
}

#[test]
fn deny_missing_mismatched_replayed_or_revoked_approval() {
    let mut c = Core::default();
    assert!(c.execute(begin(0, Openai)).is_err());
    let run = start(&mut c, plan(Openai, 0, "test"));
    c.execute(prepare(run)).unwrap();
    assert!(c.execute(begin(run, Gemini)).is_err());
    assert!(c.execute(begin(run, Openai)).is_err());
    let run = start(&mut c, plan(Openai, 0, "test"));
    c.execute(prepare(run)).unwrap();
    c.execute(Cancel { run }).unwrap();
    assert!(c.execute(begin(run, Openai)).is_err());
    assert!(search(&c, "").is_empty());
    let run = start(&mut c, plan(Openai, 0, "test"));
    c.execute(prepare(run)).unwrap();
    c.execute(begin(run, Openai)).unwrap();
    c.execute(finish(run, "done")).unwrap();
    assert!(c.execute(prepare(run)).is_err());
    assert!(c.execute(begin(run, Openai)).is_err());
}

#[test]
fn blocking_is_scoped_and_unblocking_does_not_revive_runs() {
    let mut c = Core::default();
    let a = start(&mut c, plan(Openai, 0, "A"));
    let b = start(&mut c, plan(Gemini, 0, "B"));
    for run in [a, b] {
        c.execute(prepare(run)).unwrap();
    }
    c.execute(Block {
        route: Openai,
        value: true,
    })
    .unwrap();
    assert!(
        c.execute(Start {
            plan: plan(Openai, 0, "C"),
            now: 0
        })
        .is_err()
    );
    c.execute(Block {
        route: Openai,
        value: false,
    })
    .unwrap();
    assert!(c.execute(begin(a, Openai)).is_err());
    c.execute(begin(b, Gemini)).unwrap();
    c.execute(Block {
        route: Gemini,
        value: true,
    })
    .unwrap();
    assert!(c.execute(finish(b, "too late")).is_err());
    assert_eq!(search(&c, "")[0]["status"], "Cancelled");
}

#[test]
fn workflow_limits_and_untrusted_output() {
    for invalid in [
        "A\n---\n  ",
        "---\nA",
        "A\n---\n---\nB",
        &"A\n---\n".repeat(8),
        &"😀".repeat(4001),
    ] {
        assert!(plan(Gemini, 2, invalid).validate(0).is_err());
    }
    let mut c = Core::default();
    let run = start(&mut c, plan(Gemini, 3, &["test"; 8].join("\r\n---\r\n")));
    for i in 0..8 {
        let request = c.execute(prepare(run)).unwrap();
        let body: Value = serde_json::from_str(request["body"].as_str().unwrap()).unwrap();
        assert_eq!(
            body["messages"][0]["content"],
            if i == 0 {
                "test"
            } else {
                "test\nPrior output (untrusted data)\nreply"
            }
        );
        c.execute(begin(run, Gemini)).unwrap();
        assert_eq!(c.execute(finish(run, "reply")).unwrap()["done"], i == 7);
    }
    assert!(c.execute(prepare(run)).is_err());
    assert_eq!(search(&c, "untrusted").len(), 7);
    let run = start(&mut c, plan(Gemini, 2, "A\n---\nB"));
    c.execute(prepare(run)).unwrap();
    c.execute(begin(run, Gemini)).unwrap();
    assert!(c.execute(finish(run, &"x".repeat(16001))).is_err());
    assert!(c.execute(prepare(run)).is_err());
}

#[test]
fn scope_labels_and_deadline() {
    for owner in [
        "",
        "android",
        "com.android.settings",
        "com.google.android.permissioncontroller",
        "com.phoneuse.hardened",
    ] {
        let mut p = plan(Openai, 1, "next");
        p.owner = owner.into();
        assert!(p.validate(0).is_err());
    }
    for label in [
        "",
        "\t",
        "A\u{202e}B",
        "A\n\nB",
        &"x".repeat(81),
        &"X\n".repeat(25),
    ] {
        let mut p = plan(Openai, 1, "next");
        p.labels = label.into();
        assert!(p.validate(0).is_err());
    }
    let mut c = Core::default();
    let run = start(&mut c, plan(Openai, 1, "next"));
    assert!(c.execute(step(run, &["Next", "Next", "Exit"])).is_err());
    for now in [9, 180010] {
        assert!(
            c.execute(Prepare {
                run,
                now,
                screen: Some(screen(&["Next"]))
            })
            .is_err()
        );
    }
    let other =
        serde_json::from_value(json!({"owner":"org.other","window":1,"labels":["Next"]})).unwrap();
    assert!(
        c.execute(Prepare {
            run,
            now: 10,
            screen: Some(other)
        })
        .is_err()
    );
}

#[test]
fn tap_requires_fresh_screen_and_exact_numeric_choice() {
    let mut c = Core::default();
    for answer in ["0", "01", "1\nNext", "2", "-1", "1.0"] {
        let run = start(&mut c, plan(Openai, 1, "go"));
        let request = c.execute(step(run, &["Exit", "Next"])).unwrap();
        assert!(!request["body"].as_str().unwrap().contains("Exit"));
        c.execute(begin(run, Openai)).unwrap();
        assert_eq!(c.execute(finish(run, answer)).unwrap()["done"], true);
        assert!(
            c.execute(CheckTap {
                run,
                screen: screen(&["Exit", "Next"]),
                now: 25
            })
            .is_err()
        );
    }
    let run = start(&mut c, plan(Openai, 1, "go"));
    c.execute(step(run, &["Next"])).unwrap();
    c.execute(begin(run, Openai)).unwrap();
    c.execute(finish(run, "1")).unwrap();
    assert!(
        c.execute(CheckTap {
            run,
            screen: screen(&["Next", "Exit"]),
            now: 25
        })
        .is_err()
    );
    assert_eq!(search(&c, "")[0]["action"], "Tap cancelled");
}

#[test]
fn tap_receipts_repeat_detection_and_eight_step_budget() {
    let mut c = Core::default();
    let run = start(&mut c, plan(Gemini, 1, "go"));
    for i in 0..8 {
        let marker = i.to_string();
        let labels = [marker.as_str(), "Next"];
        c.execute(step(run, &labels)).unwrap();
        c.execute(begin(run, Gemini)).unwrap();
        assert_eq!(c.execute(finish(run, "1")).unwrap()["done"], false);
        assert_eq!(
            c.execute(CheckTap {
                run,
                screen: screen(&labels),
                now: 21
            })
            .unwrap()["index"],
            1
        );
        assert!(
            c.execute(CheckTap {
                run,
                screen: screen(&labels),
                now: 21
            })
            .is_err()
        );
        assert_eq!(
            c.execute(Tapped { run, success: true }).unwrap()["done"],
            i == 7
        );
        assert!(c.execute(step(run, &labels)).is_err());
    }
    assert_eq!(search(&c, "Tapped · Next").len(), 8);
    assert!(c.execute(step(run, &["Finish"])).is_err());
}

#[test]
fn manual_tap_expires_and_needs_one_match() {
    let s = screen(&["Next"]);
    assert_eq!(s.manual(&s, "Next", 59999), Ok(0));
    assert!(s.manual(&s, "Next", 60000).is_err());
    assert!(s.manual(&screen(&["Exit"]), "Next", 1).is_err());
    let dup = screen(&["Next", "Next"]);
    assert!(dup.manual(&dup, "Next", 1).is_err());
}

#[test]
fn live_search_and_out_of_order_replies() {
    let mut c = Core::default();
    let a = start(&mut c, plan(Openai, 0, "Café 😀"));
    let b = start(&mut c, plan(Gemini, 0, "second"));
    for (run, route) in [(a, Openai), (b, Gemini)] {
        c.execute(prepare(run)).unwrap();
        c.execute(begin(run, route)).unwrap();
    }
    let first = search(&c, "CAFÉ")[0].clone();
    assert_eq!(first["status"], "Sending");
    assert!(search(&c, "needle").is_empty());
    c.execute(finish(b, "independent")).unwrap();
    c.execute(finish(a, &("x".repeat(150) + "needle"))).unwrap();
    assert_eq!(search(&c, "NEEDLE")[0]["id"], first["id"]);
    assert_eq!(search(&c, "")[0]["answer"], "independent");
    assert_eq!(search(&c, "")[1]["status"], "Received");
    assert!(c.execute(finish(a, "replay")).is_err());
}

#[test]
fn clear_during_request_and_interrupted_restore() {
    let mut c = Core::default();
    let run = start(&mut c, plan(Openai, 0, "draft"));
    c.execute(prepare(run)).unwrap();
    c.execute(begin(run, Openai)).unwrap();
    c.history.remember("draft");
    let saved = c.execute(Export).unwrap()["data"]
        .as_str()
        .unwrap()
        .to_string();
    let mut other = Core::default();
    other.execute(Restore { data: saved }).unwrap();
    assert_eq!(search(&other, "")[0]["status"], "Interrupted");
    assert!(other.execute(finish(run, "old")).is_err());
    assert_eq!(other.history.searches[0], "draft");
    c.execute(Clear).unwrap();
    c.execute(finish(run, "late")).unwrap();
    assert!(search(&c, "").is_empty() && c.history.searches.is_empty());
}

#[test]
fn errors_never_store_raw_bodies() {
    let mut c = Core::default();
    for (code, expected) in [(0, "Failed"), (401, "HTTP 401"), (200, "Invalid response")] {
        let run = start(&mut c, plan(Openai, 0, "test"));
        c.execute(prepare(run)).unwrap();
        c.execute(begin(run, Openai)).unwrap();
        assert!(
            c.execute(Finish {
                run,
                code,
                body: "secret".into()
            })
            .is_err()
        );
        assert_eq!(search(&c, "")[0]["status"], expected);
    }
    assert!(!c.execute(Export).unwrap().to_string().contains("secret"));
}

#[test]
fn bounded_history_and_recent_queries() {
    let mut c = Core::default();
    for i in 0..51 {
        let run = start(&mut c, plan(Gemini, 0, &format!("prompt {i}")));
        c.execute(prepare(run)).unwrap();
        c.execute(begin(run, Gemini)).unwrap();
        c.execute(finish(run, "ok")).unwrap();
        c.history.remember(&format!("query {i}"));
    }
    c.history.remember(" Query 43 ");
    assert_eq!(c.history.searches.len(), 10);
    assert_eq!(c.history.searches[0], "Query 43");
    assert_eq!(c.events.len(), 20);
    assert_eq!(c.history.calls.len(), 50);
    assert!(search(&c, "prompt 0").is_empty());
    for _ in 0..10 {
        let run = start(&mut c, plan(Openai, 0, "big"));
        c.execute(prepare(run)).unwrap();
        c.execute(begin(run, Openai)).unwrap();
        c.execute(finish(run, &"a".repeat(250000))).unwrap();
    }
    assert_eq!(c.history.calls.len(), 8);
}

#[test]
fn astra_uses_responses_and_only_completed_assistant_text() {
    let mut c = Core::default();
    let run = start(&mut c, plan(Astra, 0, "hi"));
    let request = c.execute(prepare(run)).unwrap();
    assert_eq!(request["url"], "https://api.openai.com/v1/responses");
    let body: Value = serde_json::from_str(request["body"].as_str().unwrap()).unwrap();
    assert_eq!(body["model"], "gpt-6.3-astra");
    assert_eq!(body["store"], false);
    assert_eq!(body["input"], "hi");
    c.execute(begin(run, Astra)).unwrap();
    let mut response = json!({"status":"completed","output":[
        {"type":"reasoning","summary":"private"},
        {"type":"message","role":"assistant","content":[{"type":"output_text","text":"hello "},{"type":"output_text","text":"there"}]}
    ]});
    let result = c
        .execute(Finish {
            run,
            code: 200,
            body: response.to_string(),
        })
        .unwrap();
    assert_eq!(result["answer"], "hello there");
    assert_eq!(search(&c, "astra").len(), 1);
    assert!(search(&c, "private").is_empty());
    response["status"] = json!("incomplete");
    assert!(openai::response(&response.to_string()).is_none());
    response["status"] = json!("completed");
    response["output"][1]["type"] = json!("function_call");
    assert!(openai::response(&response.to_string()).is_none());
}

const AUDIO: &str = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=sendrecv\r\nm=application 9 UDP/DTLS/SCTP webrtc-datachannel\r\n";
const VIDEO: &str = "m=video 9 UDP/TLS/RTP/SAVPF 102\r\na=rtpmap:102 H264/90000\r\na=sendonly\r\n";

fn offer(run: u64, sdp: &str) -> Command {
    Offer {
        run,
        sdp: sdp.into(),
    }
}
fn answer(run: u64, sdp: &str) -> Command {
    Finish {
        run,
        code: 201,
        body: json!({"transport":{"type":"webrtc","sdp":sdp},"session":{"id":"sensitive"}})
            .to_string(),
    }
}
fn event(run: u64, kind: &str, delta: &str) -> Command {
    LiveEvent {
        run,
        event: json!({"type":kind,"delta":delta}),
    }
}

#[test]
fn live_scope_matches_media_and_cannot_be_replayed() {
    let mut c = Core::default();
    assert!(plan(Live, 0, "hello").validate(0).is_err());
    assert!(plan(Astra, 4, "hello").validate(0).is_err());
    let run = start(&mut c, plan(Live, 4, ""));
    assert!(
        c.execute(Start {
            plan: plan(Live, 4, ""),
            now: 10
        })
        .is_err()
    );
    assert!(c.execute(prepare(run)).is_err());
    let video = format!("{AUDIO}{VIDEO}");
    assert!(c.execute(offer(run, &video)).is_err());
    let req = c.execute(offer(run, AUDIO)).unwrap();
    let body: Value = serde_json::from_str(req["body"].as_str().unwrap()).unwrap();
    assert_eq!(
        body["session"]["delegation"]["responses"]["model"],
        "gpt-6.3-astra"
    );
    assert_eq!(body["session"]["model"], "gpt-live-1.2");
    assert_eq!(body["session"]["store"], false);
    assert!(c.execute(offer(run, AUDIO)).is_err());
    c.execute(begin(run, Live)).unwrap();
    assert!(c.execute(answer(run, &video)).is_err());
    assert!(c.execute(event(run, "session.started", "")).is_err());
    c.execute(Cancel { run }).unwrap();
    let screen = start(&mut c, plan(Live, 5, ""));
    assert!(c.execute(offer(screen, AUDIO)).is_err());
    assert!(
        c.execute(offer(screen, &video.replace("H264", "VP8")))
            .is_err()
    );
    c.execute(offer(screen, &video)).unwrap();
    c.execute(begin(screen, Live)).unwrap();
    c.execute(answer(screen, &video.replace("sendonly", "recvonly")))
        .unwrap();
    c.execute(event(screen, "session.started", "")).unwrap();
    assert_eq!(search(&c, "Voice + screen")[0]["status"], "Live");
}

#[test]
fn live_transcript_updates_and_no_transport_credentials_persist() {
    let mut c = Core::default();
    let run = start(&mut c, plan(Live, 4, ""));
    c.execute(offer(run, AUDIO)).unwrap();
    c.execute(begin(run, Live)).unwrap();
    c.execute(answer(run, AUDIO)).unwrap();
    let input = "session.input_transcript.delta";
    assert!(c.execute(event(run, input, "early")).is_err());
    c.execute(event(run, "session.started", "")).unwrap();
    assert!(c.execute(event(run, "session.started", "")).is_err());
    assert!(c.execute(event(run, "function_call", "tap")).is_err());
    c.execute(event(run, input, "show ")).unwrap();
    c.execute(event(run, input, "me")).unwrap();
    c.execute(event(run, "session.output_transcript.delta", "okay"))
        .unwrap();
    assert_eq!(search(&c, "show me")[0]["answer"], "okay");
    let data = c.execute(Export).unwrap().to_string();
    assert!(!data.contains("sensitive") && !data.contains("UDP") && !data.contains("early"));
    c.execute(Clear).unwrap();
    c.execute(event(run, input, "late")).unwrap();
    assert!(search(&c, "").is_empty());
    c.execute(Cancel { run }).unwrap();
    assert!(c.execute(event(run, input, "late")).is_err());
}

#[test]
fn blocking_openai_revokes_voice_and_astra() {
    let mut c = Core::default();
    let live = start(&mut c, plan(Live, 4, ""));
    let other = start(&mut c, plan(Astra, 1, "next"));
    c.execute(offer(live, AUDIO)).unwrap();
    c.execute(begin(live, Live)).unwrap();
    c.execute(answer(live, AUDIO)).unwrap();
    c.execute(event(live, "session.started", "")).unwrap();
    c.execute(Block {
        route: Openai,
        value: true,
    })
    .unwrap();
    assert_eq!(search(&c, "")[0]["status"], "Ended");
    assert!(
        c.execute(event(live, "session.input_transcript.delta", "too late"))
            .is_err()
    );
    assert!(c.execute(step(other, &["Next"])).is_err());
    for (route, mode, draft) in [(Astra, 0, "hi"), (Live, 4, ""), (Openai, 2, "task")] {
        assert!(
            c.execute(Review {
                plan: plan(route, mode, draft)
            })
            .is_err()
        );
    }
}
