package com.phoneuse.hardened;

import java.util.ArrayDeque;

/** Each approval is bound to one run and one destination. */
final class Gate {
    enum Route {
        OPENAI("https://api.openai.com/v1/chat/completions", "gpt-4.1-mini"),
        GEMINI("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "gemini-2.5-flash");

        final String url, model;
        Route(String url, String model) {
            this.url = url;
            this.model = model;
        }
    }

    private final ArrayDeque<String> events = new ArrayDeque<>();
    static final Gate shared = new Gate();
    final class Approval {
        final Route route;
        private int remaining;
        private final int generation;

        private Approval(Route route, int calls) {
            this.route = route;
            this.remaining = calls;
            generation = revisions[route.ordinal()];
        }

        // Authorize and spend one call under the same lock used by block and revoke.
        void authorize(Route destination) throws java.io.IOException {
            if (!consume(this, destination)) throw new java.io.IOException();
        }

        void revoke() {
            synchronized (Gate.this) { remaining = 0; }
        }
    }
    private final int[] revisions = new int[Route.values().length];
    private final java.util.EnumSet<Route> blocked = java.util.EnumSet.noneOf(Route.class);

    synchronized void block(Route route, boolean value) {
        revisions[route.ordinal()]++;
        if (value) blocked.add(route);
        else blocked.remove(route);
        record(route, value ? "locked" : "approval required");
    }

    synchronized boolean isBlocked(Route route) { return blocked.contains(route); }

    synchronized Approval approve(Route route, int calls) {
        if (calls < 1 || calls > 8 || blocked.contains(route)) throw new IllegalArgumentException();
        return new Approval(route, calls);
    }

    synchronized boolean consume(Approval permit, Route route) {
        boolean allowed = permit != null && permit.route == route && !blocked.contains(route)
                && permit.generation == revisions[route.ordinal()] && permit.remaining > 0;
        if (permit != null) permit.remaining = allowed ? permit.remaining - 1 : 0;
        record(route, allowed ? "approved" : "blocked");
        return allowed;
    }

    synchronized void record(Route route, String result) {
        if (events.size() == 20) events.removeLast();
        events.addFirst(route + " · " + result);
    }

    synchronized String history() { return String.join("\n", events); }
}
