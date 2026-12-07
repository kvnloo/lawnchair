package app.lawnchair.zer0.voice.z0live;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Validated floating-orb appearance contract shared between Elements (configurator),
 * Orbitals (dist/orb-stage.html renderer), and app.zer0.z0live (floating overlay host).
 * Rejects unknown orb/theme names and clamps dimensions — never accepts arbitrary URLs or code.
 */
public final class Z0LiveOrbConfig {
    public static final String ACTION_SET_ORB_CONFIG = "z0live.action.SET_ORB_CONFIG";
    public static final String EXTRA_ORB = "orb";
    public static final String EXTRA_THEME = "theme";
    public static final String EXTRA_SIZE_DP = "size_dp";
    public static final String EXTRA_FOLLOW_APP_THEME = "follow_app_theme";

    public static final String DEFAULT_ORB = "jarvis-orb";
    public static final String DEFAULT_THEME = "jarvis";
    public static final int DEFAULT_SIZE_DP = 168;
    public static final int MIN_SIZE_DP = 96;
    public static final int MAX_SIZE_DP = 260;

    public static final Set<String> VALID_ORBS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList("jarvis-orb", "ice-orb", "thinking-orbs")));

    public static final Set<String> VALID_THEMES = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    "jarvis", "talk", "canvas", "dash", "glass", "terminal", "paper", "synth")));

    public final String orb;
    public final String theme;
    public final int sizeDp;
    public final boolean followAppTheme;

    private Z0LiveOrbConfig(String orb, String theme, int sizeDp, boolean followAppTheme) {
        this.orb = orb;
        this.theme = theme;
        this.sizeDp = sizeDp;
        this.followAppTheme = followAppTheme;
    }

    public static Z0LiveOrbConfig defaults() {
        return new Z0LiveOrbConfig(DEFAULT_ORB, DEFAULT_THEME, DEFAULT_SIZE_DP, false);
    }

    public static Z0LiveOrbConfig normalize(String rawOrb, String rawTheme, int rawSizeDp, boolean followAppTheme) {
        String cleanOrb = rawOrb == null ? "" : rawOrb.trim().toLowerCase(Locale.US);
        String orb = VALID_ORBS.contains(cleanOrb) ? cleanOrb : DEFAULT_ORB;
        String cleanTheme = rawTheme == null ? "" : rawTheme.trim().toLowerCase(Locale.US);
        String theme = VALID_THEMES.contains(cleanTheme) ? cleanTheme : DEFAULT_THEME;
        int size = rawSizeDp <= 0 ? DEFAULT_SIZE_DP : Math.max(MIN_SIZE_DP, Math.min(MAX_SIZE_DP, rawSizeDp));
        return new Z0LiveOrbConfig(orb, theme, size, followAppTheme);
    }

    /** Maps live z0live session snapshot text/flags onto @kvnloo/orbitals call states. */
    public static String mapVoicePhase(String status, boolean active, boolean muted, String error) {
        if (error != null && !error.trim().isEmpty()) return "error";
        if (!active) return "idle";
        if (muted) return "idle";
        String lower = status == null ? "" : status.toLowerCase(Locale.US);
        if (lower.contains("speak")) return "speaking";
        if (lower.contains("connect") || lower.contains("think") || lower.contains("end")) return "thinking";
        return "listening";
    }

    /** Safe JSON payload for window.Z0Orb.setConfig(...), built exclusively from allowlisted values. */
    public String toStageConfigJson() {
        return "{\"orb\":\"" + orb + "\",\"theme\":\"" + theme + "\",\"size\":" + sizeDp + "}";
    }
}
