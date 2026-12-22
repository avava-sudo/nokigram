import javax.microedition.midlet.*;
import javax.microedition.lcdui.*;
import javax.microedition.io.*;
import javax.microedition.rms.*;
import java.io.*;
import java.util.Vector;

public class NokiGram extends MIDlet implements CommandListener {
    private static final String STORE_NAME = "nokigram_settings";
    private Display display;
    private Form form;
    private List chatList;
    private Vector chatIds;
    private Command exitCommand;
    private Command loadCommand;
    private Form chatForm;
    private Command backCommand;
    private String currentChatId;
    private TextBox inputBox;
    private Command writeCommand;
    private Command sendCommand;
    private CallManager callManager;
    private Command callCommand;
    private Command micStartCommand;
    private Command micStopCommand;


    // every load gets a number; a thread whose number is old stops touching the screen
    private int chatsRequest = 0;
    private int messagesRequest = 0;

    // settings: server address + proxy key, saved in phone memory (RMS)
    private String server = "";
    private String key = "";
    private Form settingsForm;
    private TextField serverField;
    private TextField keyField;
    private Command settingsCommand;
    private Command saveCommand;

    public NokiGram() {
        display = Display.getDisplay(this);
        callManager = new CallManager();
        form = new Form("NokiGram");
        exitCommand = new Command("Exit", Command.EXIT, 1);
        loadCommand = new Command("Load", Command.SCREEN, 1);
        backCommand = new Command("Back", Command.BACK, 1);
        chatForm = new Form("Chat");
        chatForm.addCommand(backCommand);
        chatForm.setCommandListener(this);
        writeCommand = new Command("Write", Command.SCREEN, 1);
        chatForm.addCommand(writeCommand);
        callCommand = new Command("Call", Command.ITEM, 1);
        chatForm.addCommand(callCommand);
        micStartCommand = new Command("Mic Start", Command.ITEM, 2);
        chatForm.addCommand(micStartCommand);
        micStopCommand = new Command("Mic Stop", Command.ITEM, 3);
        chatForm.addCommand(micStopCommand);

        // SCREEN, not OK: Symbian^3 (N8) eats OK commands on the text input screen
        sendCommand = new Command("Send", Command.SCREEN, 1);
        inputBox = new TextBox("Message", "", 500, TextField.ANY);
        inputBox.addCommand(sendCommand);
        inputBox.addCommand(backCommand);
        inputBox.setCommandListener(this);


        chatIds = new Vector();

        form.addCommand(exitCommand);
        form.addCommand(loadCommand);
        form.setCommandListener(this);
        form.append("Press Load to download");

        chatList = new List("Chats", List.IMPLICIT);
        chatList.addCommand(exitCommand);
        chatList.addCommand(loadCommand);
        chatList.setCommandListener(this);

        settingsCommand = new Command("Settings", Command.SCREEN, 2);
        chatList.addCommand(settingsCommand);

        saveCommand = new Command("Save", Command.SCREEN, 1);
        settingsForm = new Form("Settings");
        serverField = new TextField("Server", "", 200, TextField.URL);
        keyField = new TextField("Key", "", 64, TextField.ANY);
        settingsForm.append(serverField);
        settingsForm.append(keyField);
        settingsForm.addCommand(saveCommand);
        settingsForm.addCommand(backCommand);
        settingsForm.setCommandListener(this);

        loadSettings();
    }

    public void onExit() {
        destroyApp(true);
        notifyDestroyed();
    }

    public void load() {
        final int myRequest = ++chatsRequest;
        chatList.deleteAll();
        chatList.append("Loading...", null);
        // network only in a separate thread, otherwise the phone freezes
        new Thread(new Runnable() {
            public void run() {
                try {
                    String text = httpGet(server + "/chats?key=" + key + "&fmt=txt");
                    Vector lines = split(text, '\n');
                    Vector names = new Vector();
                    Vector ids = new Vector();
                    for (int i = 0; i < lines.size(); i++) {
                        String line = (String) lines.elementAt(i);
                        Vector parts = split(line, '\t');
                        if (parts.size() < 2) {
                            continue; // empty or broken line
                        }
                        names.addElement(parts.elementAt(1));
                        ids.addElement(parts.elementAt(0));
                    }

                    if (myRequest != chatsRequest) {
                        return; // a newer load started, its result wins
                    }
                    chatList.deleteAll();
                    chatIds = ids;
                    for (int i = 0; i < names.size(); i++) {
                        chatList.append((String) names.elementAt(i), null);
                    }
                } catch (Exception e) {
                    if (myRequest == chatsRequest) {
                        chatList.deleteAll();
                        chatList.append("Error: " + e.toString(), null);
                    }
                }
            }
        }).start();
    }

    public void loadMessages() {
        // remember which chat this thread is for: currentChatId can change while it loads
        final int myRequest = ++messagesRequest;
        final String chatId = currentChatId;
        chatForm.deleteAll();
        chatForm.append("Loading...");
        new Thread(new Runnable() {
            public void run() {
                try {
                    String text = httpGet(server + "/messages?key=" + key + "&fmt=txt&chat_id=" + chatId);
                    Vector lines = split(text, '\n');
                    if (myRequest != messagesRequest) {
                        return; // another chat was opened meanwhile
                    }
                    chatForm.deleteAll();
                    for (int i = lines.size() - 1; i >= 0; i--) {
                        if (myRequest != messagesRequest) {
                            return;
                        }
                        String line = (String) lines.elementAt(i);
                        Vector parts = split(line, '\t');
                        if (parts.size() < 3) {
                            continue; // empty or broken line
                        }
                        String from = (String) parts.elementAt(0);
                        String date = (String) parts.elementAt(1);
                        String message = (String) parts.elementAt(2);
                        chatForm.append(from + " [" + date + "]:\n" + message + "\n");

                        // part 3 = message id if this message has a photo
                        if (parts.size() > 3) {
                            String photoId = (String) parts.elementAt(3);
                            if (photoId.length() > 0) {
                                appendPhoto(chatId, photoId, myRequest);
                            }
                        }
                        chatForm.append("\n");
                    }
                } catch (Exception e) {
                    if (myRequest == messagesRequest) {
                        chatForm.deleteAll();
                        chatForm.append("Error: " + e.toString());
                    }
                }
            }
        }).start();
    }

    // download one photo and put it into the chat screen
    private void appendPhoto(String chatId, String photoId, int myRequest) {
        try {
            int width = chatForm.getWidth() - 10;
            byte[] data = httpGetBytes(server + "/photo?key=" + key + "&chat_id=" + chatId
                    + "&msg_id=" + photoId + "&w=" + width);
            Image img = Image.createImage(data, 0, data.length);
            if (myRequest == messagesRequest) {
                chatForm.append(img);
            }
        } catch (Throwable e) {
            // Throwable, not Exception: old phones can also run out of memory (OutOfMemoryError)
            if (myRequest == messagesRequest) {
                chatForm.append("[photo error]\n");
            }
        }
    }

    public void sendMessage(final String text) {
        final String chatId = currentChatId;
        chatForm.append("Sending...\n");
        // network only in a separate thread, otherwise the phone freezes
        new Thread(new Runnable() {
            public void run() {
                try {
                    httpPost(server + "/send?key=" + key + "&chat_id=" + chatId, text);
                    loadMessages(); // reload the chat: our message will be at the bottom
                } catch (Exception e) {
                    chatForm.append("Send error: " + e.toString() + "\n");
                }
            }
        }).start();
    }

    // POST: text goes in the request body (no URL encoding needed for Cyrillic)
    private String httpPost(String url, String body) throws IOException {
        HttpConnection conn = null;
        OutputStream os = null;
        InputStream is = null;
        try {
            conn = (HttpConnection) Connector.open(url, Connector.READ_WRITE);
            conn.setRequestMethod(HttpConnection.POST);
            conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8");

            byte[] data = body.getBytes("UTF-8");
            conn.setRequestProperty("Content-Length", String.valueOf(data.length));
            os = conn.openOutputStream();
            os.write(data);
            os.flush();

            int code = conn.getResponseCode();
            if (code != HttpConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }

            is = conn.openInputStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            int ch;
            while ((ch = is.read()) != -1) {
                baos.write(ch);
            }

            return new String(baos.toByteArray(), "UTF-8");
        } finally {
            try {
                if (os != null) {
                    os.close();
                }
            } catch (IOException e) {
            }
            try {
                if (is != null) {
                    is.close();
                }
            } catch (IOException e) {
            }
            try {
                if (conn != null) {
                    conn.close();
                }
            } catch (IOException e) {
            }
        }
    }

    private String httpGet(String url) throws IOException {
        byte[] data = httpGetBytes(url);
        String text = new String(data, "UTF-8");
        return text;
    }

    // same as httpGet, but returns raw bytes (for pictures)
    private byte[] httpGetBytes(String url) throws IOException {
        HttpConnection conn = null;
        InputStream is = null;
        try {
            conn = (HttpConnection) Connector.open(url);
            is = conn.openInputStream();

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            int ch;
            while ((ch = is.read()) != -1) {
                baos.write(ch);
            }

            return baos.toByteArray();
        } finally {
            try {
                if (is != null) {
                    is.close();
                }
            } catch (IOException e) {
            }
            try {
                if (conn != null) {
                    conn.close();
                }
            } catch (IOException e) {
            }
        }
    }

    // "a\tb\tc" + '\t' -> ["a", "b", "c"]  (J2ME has no String.split)
    private Vector split(String s, char sep) {
        Vector parts = new Vector();
        int start = 0;
        int pos;

        while ((pos = s.indexOf(sep, start)) != -1) {
            parts.addElement(s.substring(start, pos));
            start = pos + 1;
        }

        parts.addElement(s.substring(start));
        return parts;
    }

    // ---------- settings (RMS = small storage in phone memory, like localStorage) ----------

    private void loadSettings() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(STORE_NAME, true);
            if (rs.getNumRecords() > 0) {
                byte[] data = rs.getRecord(1);
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
                server = in.readUTF();
                key = in.readUTF();
            }
        } catch (Exception e) {
            // no saved settings yet - keep defaults
        } finally {
            try {
                if (rs != null) {
                    rs.closeRecordStore();
                }
            } catch (Exception e) {
            }
        }
    }

    private void saveSettings() {
        RecordStore rs = null;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF(server);
            out.writeUTF(key);
            byte[] data = bytes.toByteArray();

            rs = RecordStore.openRecordStore(STORE_NAME, true);
            if (rs.getNumRecords() > 0) {
                rs.setRecord(1, data, 0, data.length);
            } else {
                rs.addRecord(data, 0, data.length);
            }
        } catch (Exception e) {
            settingsForm.append("Save error: " + e.toString());
        } finally {
            try {
                if (rs != null) {
                    rs.closeRecordStore();
                }
            } catch (Exception e) {
            }
        }
    }

    // "https://abc.trycloudflare.com/" -> "http://abc.trycloudflare.com"
    // old phones can't do modern HTTPS, Cloudflare tunnel also works over plain http
    // short form: "drawn rca tennessee charging" -> "http://drawn-rca-tennessee-charging.trycloudflare.com"
    private String fixServer(String s) {
        s = s.trim().toLowerCase();
        if (s.indexOf('.') == -1 && s.indexOf(':') == -1) {
            // only the tunnel words were typed: spaces -> dashes, add the Cloudflare domain
            s = s.replace(' ', '-') + ".trycloudflare.com";
        }
        if (s.startsWith("https://")) {
            s = "http://" + s.substring(8);
        } else if (!s.startsWith("http://")) {
            s = "http://" + s;
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private void openSettings() {
        serverField.setString(server);
        keyField.setString(key);
        display.setCurrent(settingsForm);
    }

    public void startApp() {
        if (key.length() == 0) {
            openSettings(); // first start: enter server and key
        } else {
            display.setCurrent(chatList);
        }
    }

    public void pauseApp() {
    }

    public void destroyApp(boolean unconditional) {
    }

    public void commandAction(Command c, Displayable d) {
        if (c == exitCommand) {
            onExit();
        } else if (c == loadCommand) {
            load();
        } else if (c == List.SELECT_COMMAND && d == chatList) {
            int index = chatList.getSelectedIndex();
            if (index >= 0 && index < chatIds.size()) {
                String chatId = (String) chatIds.elementAt(index);
                // test: show selected chat id in the title
                currentChatId = chatId;
                chatForm.setTitle(chatList.getString(index));
                display.setCurrent(chatForm);
                loadMessages();

            }
        } else if (c == writeCommand) {
            inputBox.setString("");
            display.setCurrent(inputBox);
        } else if (c == sendCommand) {
            String text = inputBox.getString().trim();
            display.setCurrent(chatForm);
            if (text.length() > 0) {
                sendMessage(text);
            }
        } else if (c == callCommand) {
            if (currentChatId == null || currentChatId.length() == 0) {
                chatForm.append("\nChat not selected.\n");
            } else {
                final String chatId = currentChatId;
                new Thread(new Runnable() {
                    public void run() {
                        callManager.startCall(server, key, chatId);
                        final String result = callManager.getStatus();

                        display.callSerially(new Runnable() {
                            public void run() {
                                chatForm.append("\n" + result + "\n");
                            }
                        });
                    }
                }).start();
            }
        } else if (c == micStartCommand) {
            new Thread(new Runnable() {
                public void run() {
                    final boolean started = callManager.startMicTest();
                    final String result = started
                        ? "Microphone recording."
                        : "Microphone unavailable.";
                    display.callSerially(new Runnable() {
                        public void run() {
                            chatForm.append("\n" + result + "\n");
                        }
                    });
                }
            }).start();
        } else if (c == micStopCommand) {
            if (currentChatId == null || currentChatId.length() == 0) {
                chatForm.append("\nChat not selected.\n");
            } else {
                final String chatId = currentChatId;
                new Thread(new Runnable() {
                    public void run() {
                        callManager.stopMicTest(server, key, chatId);
                        final String result = callManager.getStatus();

                        display.callSerially(new Runnable() {
                            public void run() {
                                chatForm.append("\n" + result + "\n");
                            }
                        });
                    }
                }).start();
            }
        } else if (c == settingsCommand) {
            openSettings();
        } else if (c == saveCommand) {
            server = fixServer(serverField.getString());
            key = keyField.getString().trim();
            saveSettings();
            display.setCurrent(chatList);
            load();
        } else if (c == backCommand) {
            if (d == inputBox) {
                display.setCurrent(chatForm);
            } else {
                display.setCurrent(chatList);
            }
        }
    }
}

