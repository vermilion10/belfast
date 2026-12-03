package dev.vermilion10.belfastserver;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class CommandConsole {

    static final String[][] CHEATSHEET = {
            {"help", "List the commands."},
            {"players", "Every commander with their id and level."},
            {"online", "Commanders playing right now."},
            {"use <commander id>", "Pick the commander the next commands act on. With one commander on the server it is picked for you."},
            {"gems <amount>", "Give gems."},
            {"coins <amount>", "Give coins."},
            {"oil <amount>", "Give oil."},
            {"give <type> <id> [count]", "Give any drop. Types: 1 resource, 2 item, 3 gear, 4 ship, 5 furniture, 7 skin, 8 virtual item."},
            {"ship <template id>", "Put a ship straight into the dock."},
            {"grantall <type> [count]", "Give every item of a drop type, for example grantall 7 for every skin."},
            {"maxdock", "Max the enhancement of every ship in the dock."},
            {"cruise unlock", "Unlock the running cruise pass's bonus track."},
            {"cruise pt <amount>", "Set the running cruise pass's points."},
            {"mail <title> | <message>", "Mail the commander."},
            {"broadcast <title> | <message>", "Mail every commander."},
            {"kick", "Disconnect the commander from the game."},
            {"api <METHOD> <path> [json]", "Call the admin API directly, for example api GET /overview."},
    };

    interface Output {
        void print(String text);
    }

    private final String base;
    private final String password;
    private String cookie;
    private long commander;

    CommandConsole(int adminPort, String password) {
        this.base = "http://127.0.0.1:" + adminPort + "/api";
        this.password = password == null ? "" : password;
    }

    void run(String line, Output out) {
        String trimmed = line.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        out.print("> " + trimmed);
        try {
            out.print(execute(trimmed));
        } catch (IOException | JSONException e) {
            out.print("Error: " + e.getMessage());
        }
    }

    private String execute(String line) throws IOException, JSONException {
        String[] parts = line.split("\\s+", 2);
        String name = parts[0].toLowerCase(Locale.ROOT);
        String rest = parts.length > 1 ? parts[1].trim() : "";
        String[] args = rest.isEmpty() ? new String[0] : rest.split("\\s+");
        switch (name) {
            case "help":
            case "?":
                return help();
            case "players":
                return players();
            case "online":
                return online();
            case "use":
                return use(args);
            case "gems":
                return resource(args, 4, "gems");
            case "coins":
            case "gold":
                return resource(args, 1, "coins");
            case "oil":
                return resource(args, 2, "oil");
            case "give":
                return give(args);
            case "ship":
                return ship(args);
            case "grantall":
                return grantAll(args);
            case "maxdock":
                return done(call("POST", "/commanders/" + target() + "/dock/strength", null), "Every ship enhanced.");
            case "cruise":
                return cruise(args);
            case "mail":
                return mail(rest);
            case "broadcast":
                return broadcast(rest);
            case "kick":
                return kick();
            case "api":
                return api(rest);
            default:
                return "Unknown command " + name + ". Type help for the list.";
        }
    }

    private static String help() {
        StringBuilder text = new StringBuilder();
        for (String[] entry : CHEATSHEET) {
            text.append(entry[0]).append("\n    ").append(entry[1]).append('\n');
        }
        return text.toString().trim();
    }

    private String players() throws IOException, JSONException {
        JSONArray rows = new JSONArray(call("GET", "/overview/commanders", null));
        if (rows.length() == 0) {
            return "No commanders yet.";
        }
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            text.append(String.format(Locale.ROOT, "%d  %s  Lv.%d%s%s\n",
                    row.getLong("id"), row.optString("name"), row.optInt("level"),
                    row.optBoolean("online") ? "  online" : "",
                    row.getLong("id") == commander ? "  (in use)" : ""));
        }
        return text.toString().trim();
    }

    private String online() throws IOException, JSONException {
        JSONArray rows = new JSONArray(call("GET", "/overview/commanders", null));
        List<String> names = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (row.optBoolean("online")) {
                names.add(row.optString("name") + " (" + row.getLong("id") + ")");
            }
        }
        return names.isEmpty() ? "Nobody is playing." : String.join("\n", names);
    }

    private String use(String[] args) throws IOException, JSONException {
        if (args.length != 1) {
            return "Usage: use <commander id>";
        }
        long id = number(args[0]);
        JSONArray rows = new JSONArray(call("GET", "/overview/commanders", null));
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if (row.getLong("id") == id) {
                commander = id;
                return "Using " + row.optString("name") + " (" + id + ").";
            }
        }
        return "No commander " + id + ". Type players for the list.";
    }

    private long target() throws IOException, JSONException {
        if (commander != 0) {
            return commander;
        }
        JSONArray rows = new JSONArray(call("GET", "/overview/commanders", null));
        if (rows.length() == 1) {
            commander = rows.getJSONObject(0).getLong("id");
            return commander;
        }
        throw new IOException(rows.length() == 0 ? "no commanders yet" : "several commanders: pick one with use <commander id>");
    }

    private String resource(String[] args, int id, String label) throws IOException, JSONException {
        if (args.length != 1) {
            return "Usage: " + label + " <amount>";
        }
        long amount = number(args[0]);
        return grant(1, id, amount, String.format(Locale.ROOT, "%,d %s given.", amount, label));
    }

    private String give(String[] args) throws IOException, JSONException {
        if (args.length < 2 || args.length > 3) {
            return "Usage: give <type> <id> [count]";
        }
        long count = args.length == 3 ? number(args[2]) : 1;
        return grant(number(args[0]), number(args[1]), count, "Given.");
    }

    private String ship(String[] args) throws IOException, JSONException {
        if (args.length != 1) {
            return "Usage: ship <template id>";
        }
        return grant(4, number(args[0]), 1, "Ship added to the dock.");
    }

    private String grant(long type, long id, long count, String message) throws IOException, JSONException {
        JSONObject drop = new JSONObject().put("type", type).put("id", id).put("count", count);
        JSONObject body = new JSONObject().put("drops", new JSONArray().put(drop));
        return done(call("POST", "/commanders/" + target() + "/grant", body.toString()), message);
    }

    private String grantAll(String[] args) throws IOException, JSONException {
        if (args.length < 1 || args.length > 2) {
            return "Usage: grantall <type> [count]";
        }
        JSONObject body = new JSONObject().put("type", number(args[0])).put("count", args.length == 2 ? number(args[1]) : 1).put("best", true);
        return done(call("POST", "/commanders/" + target() + "/grant-all", body.toString()), "Granted.");
    }

    private String cruise(String[] args) throws IOException, JSONException {
        boolean unlock = args.length == 1 && args[0].equalsIgnoreCase("unlock");
        boolean points = args.length == 2 && args[0].equalsIgnoreCase("pt");
        if (!unlock && !points) {
            return "Usage: cruise unlock, or cruise pt <amount>";
        }
        JSONArray events = new JSONObject(call("GET", "/events", null)).getJSONArray("activities");
        long activity = 0;
        for (int i = 0; i < events.length(); i++) {
            JSONObject event = events.getJSONObject(i);
            if (event.optInt("type") == 54 && "live".equals(event.optString("status"))) {
                activity = event.getLong("id");
                break;
            }
        }
        if (activity == 0) {
            return "No cruise pass is running.";
        }
        JSONObject body = new JSONObject().put("key", "activity:" + activity);
        if (unlock) {
            body.put("paid", true);
        } else {
            body.put("pt", number(args[1]));
        }
        String reply = call("POST", "/commanders/" + target() + "/activities/cruise", body.toString());
        return done(reply, unlock ? "Cruise pass " + activity + " unlocked." : "Cruise pass " + activity + " set to " + args[1] + " pt.");
    }

    private String mail(String rest) throws IOException, JSONException {
        String[] text = titleAndMessage(rest);
        if (text == null) {
            return "Usage: mail <title> | <message>";
        }
        JSONObject body = new JSONObject().put("title", text[0]).put("sender", "Admin").put("content", text[1]).put("attachments", new JSONArray());
        return done(call("POST", "/commanders/" + target() + "/mail", body.toString()), "Mail sent.");
    }

    private String broadcast(String rest) throws IOException, JSONException {
        String[] text = titleAndMessage(rest);
        if (text == null) {
            return "Usage: broadcast <title> | <message>";
        }
        JSONObject body = new JSONObject()
                .put("audience", new JSONObject().put("kind", "everyone"))
                .put("title", text[0]).put("sender", "Admin").put("content", text[1])
                .put("attachments", new JSONArray());
        return done(call("POST", "/broadcast", body.toString()), "Mail sent to everyone.");
    }

    private String kick() throws IOException, JSONException {
        JSONObject reply = new JSONObject(call("POST", "/commanders/" + target() + "/kick", null));
        return reply.optBoolean("kicked") ? "Kicked." : "The commander isn't playing.";
    }

    private String api(String rest) throws IOException, JSONException {
        String[] parts = rest.split("\\s+", 3);
        if (parts.length < 2) {
            return "Usage: api <METHOD> <path> [json]";
        }
        String method = parts[0].toUpperCase(Locale.ROOT);
        if (!Arrays.asList("GET", "POST", "PUT", "DELETE").contains(method)) {
            return "The method is GET, POST, PUT or DELETE.";
        }
        String path = parts[1].startsWith("/api/") ? parts[1].substring(4) : parts[1];
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return pretty(call(method, path, parts.length == 3 ? parts[2] : null));
    }

    private static String[] titleAndMessage(String rest) {
        int bar = rest.indexOf('|');
        if (bar <= 0) {
            return null;
        }
        String title = rest.substring(0, bar).trim();
        String message = rest.substring(bar + 1).trim();
        return title.isEmpty() || message.isEmpty() ? null : new String[]{title, message};
    }

    private static String done(String reply, String message) throws JSONException {
        if (reply.trim().startsWith("{")) {
            JSONObject json = new JSONObject(reply);
            if (json.optBoolean("kicked")) {
                return message + " The commander was disconnected to apply it.";
            }
        }
        return message;
    }

    private static String pretty(String reply) {
        String text;
        try {
            String trimmed = reply.trim();
            if (trimmed.startsWith("[")) {
                text = new JSONArray(trimmed).toString(2);
            } else if (trimmed.startsWith("{")) {
                text = new JSONObject(trimmed).toString(2);
            } else {
                text = trimmed;
            }
        } catch (JSONException e) {
            text = reply;
        }
        return text.length() > 4000 ? text.substring(0, 4000) + "\n..." : text;
    }

    private static long number(String text) throws IOException {
        try {
            return Long.parseLong(text.replace(",", "").replace("_", ""));
        } catch (NumberFormatException e) {
            throw new IOException("not a number: " + text);
        }
    }

    private String call(String method, String path, String body) throws IOException {
        Response response = request(method, path, body);
        if (response.code == 401 && login()) {
            response = request(method, path, body);
        }
        if (response.code >= 400) {
            String message = response.body;
            try {
                message = new JSONObject(response.body).optString("error", response.body);
            } catch (JSONException ignored) {
            }
            throw new IOException(message.isEmpty() ? "HTTP " + response.code : message);
        }
        return response.body;
    }

    private boolean login() throws IOException {
        if (password.isEmpty()) {
            return false;
        }
        String body;
        try {
            body = new JSONObject().put("password", password).toString();
        } catch (JSONException e) {
            return false;
        }
        Response response = request("POST", "/login", body);
        return response.code == 200 && cookie != null;
    }

    private static final class Response {
        final int code;
        final String body;

        Response(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private Response request(String method, String path, String body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(60000);
            if (cookie != null) {
                connection.setRequestProperty("Cookie", cookie);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = connection.getResponseCode();
            String setCookie = connection.getHeaderField("Set-Cookie");
            if (setCookie != null) {
                cookie = setCookie.split(";", 2)[0];
            }
            InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            return new Response(code, stream == null ? "" : read(stream));
        } catch (java.net.ConnectException e) {
            throw new IOException("the server isn't running");
        } finally {
            connection.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = stream.read(chunk)) != -1) {
                buffer.write(chunk, 0, n);
            }
            return buffer.toString(StandardCharsets.UTF_8.name());
        }
    }
}
