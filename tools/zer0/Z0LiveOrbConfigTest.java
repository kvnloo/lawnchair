package app.lawnchair.zer0.voice.z0live;

/** JVM contract tests for the shared floating-orb appearance & state mapping contract. */
public final class Z0LiveOrbConfigTest {
    private static int checks;

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }

    public static void main(String[] args) {
        Z0LiveOrbConfig def = Z0LiveOrbConfig.defaults();
        check("jarvis-orb".equals(def.orb), "default orb is jarvis-orb");
        check("jarvis".equals(def.theme), "default theme is jarvis");
        check(def.sizeDp == 168, "default sizeDp is 168");

        // Allowlist validation rejects arbitrary or unsafe values
        Z0LiveOrbConfig bad = Z0LiveOrbConfig.normalize("javascript:alert(1)", "<script>", 9999, true);
        check("jarvis-orb".equals(bad.orb), "invalid orb falls back to default");
        check("jarvis".equals(bad.theme), "invalid theme falls back to default");
        check(bad.sizeDp == Z0LiveOrbConfig.MAX_SIZE_DP, "size clamped to max");
        check(bad.followAppTheme, "followAppTheme preserved");

        Z0LiveOrbConfig small = Z0LiveOrbConfig.normalize("ICE-ORB", "GLASS", 12, false);
        check("ice-orb".equals(small.orb), "orb normalized to lowercase");
        check("glass".equals(small.theme), "theme normalized to lowercase");
        check(small.sizeDp == Z0LiveOrbConfig.MIN_SIZE_DP, "size clamped to min");
        check("{\"orb\":\"ice-orb\",\"theme\":\"glass\",\"size\":96}".equals(small.toStageConfigJson()),
                "stage JSON exact");

        // All 3 orb families and 8 themes accepted
        for (String orb : new String[] {"jarvis-orb", "ice-orb", "thinking-orbs"}) {
            check(orb.equals(Z0LiveOrbConfig.normalize(orb, "talk", 160, false).orb), "accepts " + orb);
        }
        for (String th : new String[] {"jarvis", "talk", "canvas", "dash", "glass", "terminal", "paper", "synth"}) {
            check(th.equals(Z0LiveOrbConfig.normalize("jarvis-orb", th, 160, false).theme), "accepts " + th);
        }

        // Phase mapping
        check("idle".equals(Z0LiveOrbConfig.mapVoicePhase("Ready", false, false, "")), "inactive -> idle");
        check("idle".equals(Z0LiveOrbConfig.mapVoicePhase("Listening", true, true, "")), "muted -> idle");
        check("listening".equals(Z0LiveOrbConfig.mapVoicePhase("Listening", true, false, "")), "listening -> listening");
        check("speaking".equals(Z0LiveOrbConfig.mapVoicePhase("Speaking", true, false, "")), "speaking -> speaking");
        check("thinking".equals(Z0LiveOrbConfig.mapVoicePhase("Connecting", true, false, "")), "connecting -> thinking");
        check("error".equals(Z0LiveOrbConfig.mapVoicePhase("Error", true, false, "Timeout")), "error -> error");

        System.out.println("PASS: " + checks + " z0live orb config checks");
    }
}
