package com.B0cka.hints.ai;

import java.util.UUID;
public record AiCallContext(UUID runId, long taskId, String promptVersion, boolean dryRun, String stage) {
    private static final ThreadLocal<AiCallContext> CURRENT = new ThreadLocal<>();
    public static AiCallContext current() { return CURRENT.get(); }
    public static void set(AiCallContext value) { CURRENT.set(value); }
    public static void clear() { CURRENT.remove(); }
    public static void stage(String value) {
        var c=current();
        if(c!=null) set(new AiCallContext(c.runId,c.taskId,c.promptVersion,c.dryRun,value));
    }
}
