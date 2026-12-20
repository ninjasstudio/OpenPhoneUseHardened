package com.phoneuse.hardened;

import static com.phoneuse.hardened.Gate.Route.*;
import java.util.Arrays;
import java.util.List;

public class GateTest {
    private static void rejects(Runnable action) {
        try { action.run(); throw new AssertionError("Expected denial"); }
        catch (IllegalArgumentException expected) { }
    }

    public static void main(String[] args) throws Exception {
        Gate gate = new Gate();
        assert !gate.consume(null, OPENAI);
        Gate.Approval request = gate.approve(OPENAI, 1);
        request.authorize(OPENAI);
        try {
            request.authorize(OPENAI);
            throw new AssertionError("Reused request");
        } catch (java.io.IOException expected) { }
        Gate.Approval single = gate.approve(OPENAI, 1);
        assert gate.consume(single, OPENAI);
        assert !gate.consume(single, OPENAI);
        Gate.Approval wrong = gate.approve(OPENAI, 3);
        assert !gate.consume(wrong, GEMINI);
        assert !gate.consume(wrong, OPENAI);
        Gate.Approval chain = gate.approve(GEMINI, 8);
        Gate.Approval other = gate.approve(OPENAI, 3);
        gate.block(OPENAI, true);
        rejects(() -> gate.approve(OPENAI, 1));
        gate.block(OPENAI, false);
        assert !gate.consume(other, OPENAI);
        for (int i = 0; i < 8; i++) assert gate.consume(chain, GEMINI);
        assert !gate.consume(chain, GEMINI);
        Gate.Approval cancelled = gate.approve(GEMINI, 2);
        cancelled.revoke();
        assert !gate.consume(cancelled, GEMINI);
        rejects(() -> gate.approve(OPENAI, 9));
        for (int i = 0; i < 40; i++) gate.consume(null, GEMINI);
        assert gate.history().split("\n").length == 20;

        assert Steps.prompts("A\n---\nB").length == 2;
        rejects(() -> Steps.prompts("A\n---\n  "));
        rejects(() -> Steps.prompts("A\n---\n".repeat(8) + "B"));
        List<String> labels = Steps.approved("Next\nFinish");
        assert Steps.allowed(labels, Arrays.asList("Next", "Exit"), "Next");
        assert !Steps.allowed(labels, Arrays.asList("Next", "Next"), "Next");
        assert !Steps.allowed(labels, Arrays.asList("Exit"), "Exit");
        assert Steps.inScope("org.example", "org.example", 1, 7);
        assert !Steps.inScope("org.example", "org.other", 1, 0);
        assert !Steps.inScope("org.example", "org.example", 1, 8);
        assert !Steps.inScope("org.example", "org.example", Steps.TIME_LIMIT, 0);
        assert !Steps.inScope("com.android.settings", "com.android.settings", 0, 0);
        System.out.println("Gate, automation and workflow tests passed");
    }
}
