import android.content.Context;
import android.content.ContextWrapper;
import app.lawnchair.zer0.voice.z0live.Z0LivePhoneTools;
import app.lawnchair.zer0.voice.z0live.Z0PhoneControlBridge;
import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Unified phone catalog: Lawnchair's native tools plus the z0-phone-controls control plane.
 * Runs the compiled production classes; no Android service is instantiated.
 */
public class Z0PhoneControlBridgeTest {
    static int passed = 0;

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        passed++;
    }

    static JSONObject tool(String name) throws Exception {
        return new JSONObject().put("type", "function").put("name", name).put("description", name)
                .put("parameters", new JSONObject().put("type", "object").put("properties", new JSONObject()).put("required", new JSONArray()));
    }

    static Set<String> names(JSONArray tools) throws Exception {
        Set<String> out = new HashSet<>();
        for (int i = 0; i < tools.length(); i++) {
            String name = tools.getJSONObject(i).getString("name");
            if (!out.add(name)) throw new AssertionError("duplicate tool " + name);
        }
        return out;
    }

    public static void main(String[] args) throws Exception {
        Class<?> allocator = Class.forName("sun.misc.Unsafe");
        Field field = allocator.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        Context context = (Context) allocator.getMethod("allocateInstance", Class.class)
                .invoke(field.get(null), ContextWrapper.class);

        JSONArray nativeTools = Z0LivePhoneTools.schemas(context);
        Set<String> nativeNames = names(nativeTools);

        // 1. Control plane absent (no package manager here): the unified catalog is exactly native,
        //    and the native tools still dispatch.
        JSONArray unified = Z0LivePhoneTools.unifiedSchemas(context);
        check(names(unified).equals(nativeNames), "absent control plane must leave the native catalog unchanged");
        check(Z0PhoneControlBridge.schemas(context).length() == 0, "absent control plane exports nothing");
        check(!Z0PhoneControlBridge.handles(context, "go_home"), "absent control plane handles nothing");
        check(!Z0PhoneControlBridge.trusted(context), "absent control plane is never trusted");
        JSONObject refused = Z0PhoneControlBridge.execute(context, "go_home", new JSONObject());
        check(!refused.getBoolean("ok") && refused.has("status"), "bridge execute without control plane returns structured failure: " + refused);

        // 2. Merge: control plane wins on name collisions, nothing is duplicated, native extras survive.
        JSONArray control = new JSONArray();
        for (String n : new String[]{"go_home", "open_app", "media_control", "tap_node", "ui_tree_summary", "set_volume"}) control.put(tool(n));
        JSONArray merged = Z0LivePhoneTools.merge(nativeTools, control);
        Set<String> mergedNames = names(merged);
        for (String n : new String[]{"tap_node", "ui_tree_summary", "set_volume", "go_home", "open_app", "media_control"})
            check(mergedNames.contains(n), "merged catalog has " + n);
        for (String n : new String[]{"phone_do", "phone_act", "web_search", "open_url", "z0live_end"})
            check(mergedNames.contains(n), "native tool survives merge: " + n);
        int expected = nativeNames.size() + control.length();
        for (int i = 0; i < control.length(); i++) if (nativeNames.contains(control.getJSONObject(i).getString("name"))) expected--;
        check(merged.length() == expected, "merged size " + merged.length() + " != " + expected);
        for (int i = 0; i < merged.length(); i++) {
            JSONObject t = merged.getJSONObject(i);
            if (t.getString("name").equals("go_home")) check(t.getString("description").equals("go_home"), "go_home comes from the control plane");
        }
        check(Z0PhoneControlBridge.INSTANCE.getSUPERSEDES().containsAll(Set.of("go_home", "open_app", "media_control")), "documented supersede set");

        // 3. Merge with an empty control plane is the identity.
        check(names(Z0LivePhoneTools.merge(nativeTools, new JSONArray())).equals(nativeNames), "empty control plane is identity");

        System.out.println("PASS Z0PhoneControlBridgeTest " + passed + " checks: unified catalog = native + control plane, control wins collisions, absent plane is a no-op");
    }
}
