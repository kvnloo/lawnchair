package app.lawnchair.zer0.voice.z0live;

/**
 * Pure policy decisions for keeping z0live operating reliably as an always-on default assistant.
 * Shared across the service, assistant lifecycle, companion UI, and standalone JVM tests.
 */
public final class Z0LiveAlwaysOnPolicy {
    public enum SetupStep {
        PAIR,
        MIC_PERMISSION,
        DEFAULT_ASSISTANT,
        BATTERY_UNRESTRICTED,
        ENABLE_STANDBY,
        READY
    }

    private Z0LiveAlwaysOnPolicy() {}

    /**
     * When a call started via Side Button, corner swipe, tile, or launcher ends, stay in Standby
     * instead of stopping the service if the owner has opted into always-on Standby and mic is granted.
     */
    public static boolean shouldPreserveStandbyAfterCall(
            boolean alreadyStandby, boolean gesturesOptedIn, boolean hasMicPermission) {
        return alreadyStandby || (gesturesOptedIn && hasMicPermission);
    }

    /**
     * When Android binds Z0LiveAssistantService (boot, role switch, process restart), re-arm
     * the Standby foreground service only when z0live is the active assistant, mic is granted,
     * the owner opted in, and the service is not already running or in Standby.
     */
    public static boolean shouldAutoArmStandbyOnAssistantReady(
            boolean isActiveAssistant,
            boolean hasMicPermission,
            boolean gesturesOptedIn,
            boolean standbyRunning,
            boolean callRunning) {
        return isActiveAssistant && hasMicPermission && gesturesOptedIn && !standbyRunning && !callRunning;
    }

    /** True only when all always-on prerequisites (including OEM battery/Freecess exemption) hold. */
    public static boolean isAlwaysOnHealthy(
            boolean paired,
            boolean isDefaultAssistant,
            boolean hasMicPermission,
            boolean batteryUnrestricted,
            boolean gesturesOptedIn) {
        return paired && isDefaultAssistant && hasMicPermission && batteryUnrestricted && gesturesOptedIn;
    }

    /** Next highest-priority action needed to make z0live a reliable always-on assistant. */
    public static SetupStep nextSetupAction(
            boolean paired,
            boolean isDefaultAssistant,
            boolean hasMicPermission,
            boolean batteryUnrestricted,
            boolean gesturesOptedIn) {
        if (!paired) return SetupStep.PAIR;
        if (!hasMicPermission) return SetupStep.MIC_PERMISSION;
        if (!isDefaultAssistant) return SetupStep.DEFAULT_ASSISTANT;
        if (!batteryUnrestricted) return SetupStep.BATTERY_UNRESTRICTED;
        if (!gesturesOptedIn) return SetupStep.ENABLE_STANDBY;
        return SetupStep.READY;
    }
}
