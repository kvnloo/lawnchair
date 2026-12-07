package app.lawnchair.zer0.voice.z0live;

import static app.lawnchair.zer0.voice.z0live.Z0LiveAlwaysOnPolicy.SetupStep;

/** Exhaustive JVM contract tests for always-on assistant lifecycle and readiness policy. */
public final class Z0LiveAlwaysOnPolicyTest {
    private static int checks;

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }

    public static void main(String[] args) {
        // 1. Preserve Standby after a call finishes
        for (boolean already : new boolean[] {false, true})
        for (boolean optedIn : new boolean[] {false, true})
        for (boolean hasMic : new boolean[] {false, true}) {
            boolean want = already || (optedIn && hasMic);
            boolean got = Z0LiveAlwaysOnPolicy.shouldPreserveStandbyAfterCall(already, optedIn, hasMic);
            check(got == want, "preserveStandby(" + already + "," + optedIn + "," + hasMic + ")");
        }

        // 2. Auto-arm Standby when VoiceInteractionService.onReady() fires
        for (boolean assistant : new boolean[] {false, true})
        for (boolean mic : new boolean[] {false, true})
        for (boolean optedIn : new boolean[] {false, true})
        for (boolean standby : new boolean[] {false, true})
        for (boolean active : new boolean[] {false, true}) {
            boolean want = assistant && mic && optedIn && !standby && !active;
            boolean got = Z0LiveAlwaysOnPolicy.shouldAutoArmStandbyOnAssistantReady(
                    assistant, mic, optedIn, standby, active);
            check(got == want, "autoArm(" + assistant + "," + mic + "," + optedIn + "," + standby + "," + active + ")");
        }

        // 3. Health + SetupStep progression
        for (boolean paired : new boolean[] {false, true})
        for (boolean isDefault : new boolean[] {false, true})
        for (boolean mic : new boolean[] {false, true})
        for (boolean unrestricted : new boolean[] {false, true})
        for (boolean optedIn : new boolean[] {false, true}) {
            boolean healthy = Z0LiveAlwaysOnPolicy.isAlwaysOnHealthy(
                    paired, isDefault, mic, unrestricted, optedIn);
            SetupStep step = Z0LiveAlwaysOnPolicy.nextSetupAction(
                    paired, isDefault, mic, unrestricted, optedIn);
            check(healthy == (step == SetupStep.READY),
                    "healthy agrees with SetupStep.READY");
            if (!paired) check(step == SetupStep.PAIR, "unpaired asks to pair first");
            else if (!mic) check(step == SetupStep.MIC_PERMISSION, "missing mic asks for mic");
            else if (!isDefault) check(step == SetupStep.DEFAULT_ASSISTANT, "non-default asks for role");
            else if (!unrestricted) check(step == SetupStep.BATTERY_UNRESTRICTED, "restricted battery asks for exemption");
            else if (!optedIn) check(step == SetupStep.ENABLE_STANDBY, "not opted in asks to enable Standby");
            else check(step == SetupStep.READY, "all green is READY");
        }

        System.out.println("PASS: " + checks + " z0live always-on policy checks");
    }
}
