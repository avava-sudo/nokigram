import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;

import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;
import javax.microedition.media.Manager;
import javax.microedition.media.Player;
import javax.microedition.media.control.RecordControl;

public class CallManager {
    private interface CallState {
        void start();
        void end();
        String getName();
    }

    private class IdleState implements CallState {
        public void start() {
            changeState(CONNECTING);
        }

        public void end() {
        }

        public String getName() {
            return "IDLE";
        }
    }

    private class ConnectingState implements CallState {
        public void start() {
            changeState(ACTIVE);
        }

        public void end() {
            changeState(IDLE);
        }

        public String getName() {
            return "CONNECTING";
        }
    }

    private class ActiveState implements CallState {
        public void start() {
        }

        public void end() {
            changeState(IDLE);
        }

        public String getName() {
            return "ACTIVE";
        }
    }

    private class EndingState implements CallState {
        public void start() {
        }

        public void end() {
            changeState(IDLE);
        }

        public String getName() {
            return "ENDING";
        }
    }

    private class ErrorState implements CallState {
        public void start() {
            changeState(CONNECTING);
        }

        public void end() {
            changeState(IDLE);
        }

        public String getName() {
            return "ERROR";
        }
    }

    private final CallState IDLE = new IdleState();
    private final CallState CONNECTING = new ConnectingState();
    private final CallState ACTIVE = new ActiveState();
    private final CallState ENDING = new EndingState();
    private final CallState ERROR = new ErrorState();
    private CallState currentState = IDLE;
    private String status = "IDLE";
    private Player micPlayer;
    private RecordControl micRecordControl;
    private ByteArrayOutputStream micOutput;
    private boolean micActive;

    private void changeState(CallState state) {
        if (state != null) {
            currentState = state;
        }
    }

    public void startCall() {
        if (currentState != null) {
            currentState.start();
        }
    }

    public void endCall() {
        if (currentState != null) {
            currentState.end();
        }
    }

    public String getCurrentState() {
        if (currentState == null) {
            return "IDLE";
        }
        return currentState.getName();
    }

    public void failCall() {
        changeState(ERROR);
        status = "Failed to start call";
    }

    private String buildUrl(String serverUrl, String pathAndQuery) {
        if (serverUrl == null) {
            return "";
        }

        while (serverUrl.endsWith("/")) {
            serverUrl = serverUrl.substring(0, serverUrl.length() - 1);
        }

        if (pathAndQuery == null) {
            pathAndQuery = "";
        }
        if (pathAndQuery.length() > 0 && pathAndQuery.charAt(0) != '/') {
            pathAndQuery = "/" + pathAndQuery;
        }

        return serverUrl + pathAndQuery;
    }

    public boolean pingBridge(String serverUrl, String key) {
        if (serverUrl == null || serverUrl.length() == 0) {
            failCall();
            return false;
        }
        String safeKey = (key == null) ? "" : key;
        HttpConnection conn = null;
        try {
            String url = buildUrl(serverUrl, "/ping?key=" + safeKey);
            conn = (HttpConnection) Connector.open(url);
            int responseCode = conn.getResponseCode();
            if (responseCode == HttpConnection.HTTP_OK) {
                return true;
            }
            failCall();
            return false;
        } catch (IOException e) {
            failCall();
            return false;
        } finally {
            if (conn != null) {
                try {
                    conn.close();
                } catch (IOException e) {
                    // Ignore
                }
            }
        }
    }

    public boolean isActive() {
        return currentState != null && currentState.getName().equals("ACTIVE");
    }

    private boolean checkStatus(String serverUrl, String key) {
        if (serverUrl == null || key == null) {
            return false;
        }

        HttpConnection conn = null;
        try {
            conn = (HttpConnection) Connector.open(buildUrl(serverUrl, "/status?key=" + key));
            return conn.getResponseCode() == HttpConnection.HTTP_OK;
        } catch (IOException e) {
            return false;
        } finally {
            if (conn != null) {
                try {
                    conn.close();
                } catch (IOException e) {
                    // Ignore
                }
            }
        }
    }

    private boolean requestCall(String serverUrl, String key, String chatId) {
        if (serverUrl == null || key == null || chatId == null || chatId.length() == 0) {
            return false;
        }

        HttpConnection conn = null;
        try {
            String url = buildUrl(serverUrl, "/call?key=" + key + "&chat_id=" + chatId);
            conn = (HttpConnection) Connector.open(url);
            int responseCode = conn.getResponseCode();
            if (responseCode == HttpConnection.HTTP_OK) {
                return true;
            }
            if (responseCode == 202) {
                status = "Chat opened; call not started";
            } else {
                status = "Call request failed";
            }
            return false;
        } catch (IOException e) {
            return false;
        } finally {
            if (conn != null) {
                try {
                    conn.close();
                } catch (IOException e) {
                    // Ignore
                }
            }
        }
    }

    public void startCall(String serverUrl, String key, String chatId) {
        status = "Connecting";
        if (!pingBridge(serverUrl, key)
                || !checkStatus(serverUrl, key)
                || !requestCall(serverUrl, key, chatId)) {
            failCall();
            status = "Failed to start call.";
        } else {
            startCall();
            status = "Call started successfully.";
        }
    }

    public String getStatus() {
        return status;
    }

    public boolean startMicTest() {
        if (micActive) {
            return true;
        }

        try {
            micPlayer = Manager.createPlayer("capture://audio");
            micPlayer.realize();
            micRecordControl =
                (RecordControl) micPlayer.getControl("javax.microedition.media.control.RecordControl");
            if (micRecordControl == null) {
                micPlayer.close();
                micPlayer = null;
                return false;
            }

            micOutput = new ByteArrayOutputStream();
            micRecordControl.setRecordStream(micOutput);
            micRecordControl.startRecord();
            micPlayer.start();
            micActive = true;
            status = "Microphone recording";
            return true;
        } catch (Exception e) {
            micActive = false;
            status = "Microphone unavailable";
            return false;
        }
    }

    public void stopMicTest(String serverUrl, String key, String chatId) {
        if (!micActive) {
            status = "Microphone is not active";
            return;
        }

        try {
            micRecordControl.stopRecord();
            micRecordControl.commit();
            micPlayer.stop();
        } catch (Exception e) {
            status = "Failed to stop microphone";
        } finally {
            if (micPlayer != null) {
                micPlayer.close();
            }
            micPlayer = null;
            micRecordControl = null;
            micActive = false;
        }

        if (micOutput == null) {
            status = "Microphone recording is empty";
            return;
        }

        byte[] audio = micOutput.toByteArray();
        micOutput = null;
        if (audio.length == 0) {
            status = "Microphone recording is empty";
            return;
        }

        try {
            uploadMicAudio(serverUrl, key, chatId, audio);
            status = "Mic sent: " + audio.length + " bytes";
        } catch (IOException e) {
            status = "Mic upload failed (" + audio.length + " bytes)";
        }
    }

    public boolean isMicActive() {
        return micActive;
    }

    private void uploadMicAudio(String serverUrl, String key, String chatId, byte[] audio)
            throws IOException {
        HttpConnection conn = null;
        OutputStream output = null;
        try {
            String url = buildUrl(serverUrl, "/audio?key=" + key + "&chat_id=" + chatId);
            conn = (HttpConnection) Connector.open(url, Connector.READ_WRITE);
            conn.setRequestMethod(HttpConnection.POST);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("Content-Length", String.valueOf(audio.length));

            output = conn.openOutputStream();
            output.write(audio);
            output.flush();

            if (conn.getResponseCode() != HttpConnection.HTTP_OK) {
                throw new IOException("Audio upload HTTP " + conn.getResponseCode());
            }
        } finally {
            if (output != null) {
                try {
                    output.close();
                } catch (IOException e) {
                    // Ignore
                }
            }
            if (conn != null) {
                try {
                    conn.close();
                } catch (IOException e) {
                    // Ignore
                }
            }
        }
    }
}