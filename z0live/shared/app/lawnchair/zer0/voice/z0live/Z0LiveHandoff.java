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
    private static final String PATH = "/api/audio/voice-live/handoff";
    private static final MediaType JSON = MediaType.get("application/json");
    final HttpUrl origin;
    final String profile;
    final String token;

    Z0LiveHandoff(String url, String profile, String token) {
        origin = HttpUrl.get(url);
        if (!origin.isHttps() || !origin.host().endsWith(".ts.net") || !origin.encodedPath().equals("/")
                || !origin.username().isEmpty() || !origin.password().isEmpty()
                || origin.query() != null || origin.fragment() != null
                || !profile.matches("[a-z0-9_-]{1,64}") || !token.matches("[!-~]{1,4096}")) {
            throw new IllegalArgumentException("Use a Tailscale HTTPS origin, Hermes profile, and native bearer token.");
        }
        this.profile = profile;
        this.token = token;
    }

    String held(OkHttpClient http) throws IOException, JSONException {
        JSONObject response = call(http, null);
        if (response == null) return null;
        String id = response.getJSONObject("session").getString("id");
        if (!id.matches("hermes-subscription-[a-f0-9]{32}")) throw new IOException("Invalid held call ID");
        return id;
    }

    String attach(OkHttpClient http, String id, String sdp) throws IOException, JSONException {
        JSONObject response = call(http, Z0LiveService.object("id", id, "sdp", sdp));
        if (response == null || !id.equals(response.getJSONObject("session").getString("id"))) {
            throw new IOException("Original call is unavailable");
        }
        JSONObject transport = response.getJSONObject("transport");
        if (!"webrtc".equals(transport.getString("type"))) throw new IOException("Expected WebRTC");
        return transport.getString("sdp");
    }

    private JSONObject call(OkHttpClient http, JSONObject data) throws IOException, JSONException {
        Request.Builder request = new Request.Builder().url(origin.newBuilder().encodedPath(PATH).build())
                .header("Authorization", "Bearer " + token).header("X-Hermes-Profile", profile);
        if (data != null) request.post(RequestBody.create(data.toString(), JSON));
        try (Response response = http.newCall(request.build()).execute()) {
            if (response.code() == 404) return null;
            if (!response.isSuccessful() || response.body() == null) throw new IOException("Handoff request failed");
            return new JSONObject(response.body().string());
        }
    }
}
