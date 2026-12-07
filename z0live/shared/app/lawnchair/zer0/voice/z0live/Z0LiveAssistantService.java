package app.lawnchair.zer0.voice.z0live;

import android.Manifest;
import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.service.voice.VoiceInteractionService;

/** Selected system assistant exemption; ROLE_ASSISTANT alone is not microphone authority. */
public final class Z0LiveAssistantService extends VoiceInteractionService {
    private Z0LiveGestureChannel gestures;

    public static boolean isDefaultAssistant(Context context) {
        if (android.os.Build.VERSION.SDK_INT < 29) return false;
        RoleManager roles = context.getSystemService(RoleManager.class);
        return roles != null && roles.isRoleHeld(RoleManager.ROLE_ASSISTANT)
                && VoiceInteractionService.isActiveService(context, new ComponentName(context, Z0LiveAssistantService.class));
    }

    static boolean mayStart(Context context) {
        return isDefaultAssistant(context)
                && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onReady() {
        super.onReady();
        gestures = new Z0LiveGestureChannel(this);
        gestures.start();
        boolean hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        boolean optedIn = Z0LiveService.gesturesOptedIn(this);
        if (Z0LiveAlwaysOnPolicy.shouldAutoArmStandbyOnAssistantReady(
                isDefaultAssistant(this), hasMic, optedIn, Z0LiveService.standbyEnabled(), Z0LiveService.callRunning())) {
            Z0LiveService.ensureStandbyFromAssistant(this);
        }
    }

    @Override public void onShutdown() {
        if (gestures != null) gestures.close();
        super.onShutdown();
    }
}
