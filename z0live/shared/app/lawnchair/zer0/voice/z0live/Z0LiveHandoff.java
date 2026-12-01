package app.lawnchair.zer0.voice.z0live;

import java.io.IOException;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.json.JSONException;
import org.json.JSONObject;

final class Z0LiveHandoff {
    private static final String PATH = "/api/audio/voice-live/session";  // with ?handoff=1; the proxy routes it
    private static final MediaType JSON = MediaType.get("application/json");
    final HttpUrl origin;
    final String profile;

    /** The Studio identifies this phone by its tailnet login and address, so no Hermes login is stored here. */
    Z0LiveHandoff(String url, String profile) {
        origin = HttpUrl.get(url);
        if (!origin.isHttps() || !origin.host().endsWith(".ts.net") || !origin.encodedPath().equals("/")
                || !origin.username().isEmpty() || !origin.password().isEmpty()
                || origin.query() != null || origin.fragment() != null
                || !profile.matches("[a-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("Use a Tailscale HTTPS origin and Hermes profile.");
        }
        this.profile = profile;
    }

    /** left: the phone moved away from the Hermes app, so a muted but connected call may be taken over. */
    String held(OkHttpClient http, boolean left) throws IOException, JSONException {
        JSONObject response = call(http, null, left);
        if (response == null) return null;
        String id = response.getJSONObject("session").getString("id");
        if (!id.matches("hermes-subscription-[a-f0-9]{32}")) throw new IOException("Invalid held call ID");
        return id;
    }

    String attach(OkHttpClient http, String id, String sdp, boolean left) throws IOException, JSONException {
        JSONObject response = call(http, Z0LiveService.object("id", id, "sdp", sdp).put("left", left), left);
        if (response == null || !id.equals(response.getJSONObject("session").getString("id"))) {
            throw new IOException("Original call is unavailable");
        }
        JSONObject transport = response.getJSONObject("transport");
        if (!"webrtc".equals(transport.getString("type"))) throw new IOException("Expected WebRTC");
        return transport.getString("sdp");
    }

    private JSONObject call(OkHttpClient http, JSONObject data, boolean left) throws IOException, JSONException {
        HttpUrl.Builder url = origin.newBuilder().encodedPath(PATH).addQueryParameter("handoff", "1");
        if (data == null && left) url.addQueryParameter("left", "1");
        Request.Builder request = new Request.Builder().url(url.build()).header("X-Hermes-Profile", profile);
        if (data != null) request.post(RequestBody.create(data.toString(), JSON));
        try (Response response = http.newCall(request.build()).execute()) {
            if (response.code() == 404) return null;
            if (!response.isSuccessful() || response.body() == null) throw new IOException("Handoff request failed");
            return new JSONObject(response.body().string());
        }
    }
}
