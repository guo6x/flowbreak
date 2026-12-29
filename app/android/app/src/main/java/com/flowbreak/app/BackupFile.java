package com.flowbreak.app;

import android.util.JsonReader;
import android.util.JsonToken;
import com.getcapacitor.JSObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** A portable snapshot, never a dump of device permissions or a running session. */
final class BackupFile {
    static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final Set<String> EVENTS = new HashSet<>(Arrays.asList(
            "rest_complete", "rest_cheat", "post_rest_return", "pullback_success",
            "pullback_unresolved", "block_attempt", "emergency_unlock", "daily_reflection",
            "early_stop", "natural_rest", "reminder_stop", "local_break"));
    static final class Problem extends RuntimeException {
        Problem(String message) { super(message); }
    }

    final Set<String> targets = new HashSet<>();
    final List<DailyUsageEntity> usage = new ArrayList<>();
    final List<DailySummaryEntity> summaries = new ArrayList<>();
    final List<FlowEventEntity> events = new ArrayList<>();
    final JSObject profile = new JSObject();
    final ProgressEntity progress;
    final String channel;
    final boolean checked;

    static void checkCounts(int usage, int summaries, int events) {
        if (usage > 20_000 || summaries > 10_000 || events > 25_000) {
            throw new Problem("记录过多，无法使用便携备份。可先导出完整 JSON 留存。");
        }
    }

    private static void require(boolean ok) {
        if (!ok) throw new Problem("备份内容不完整或格式有误，请重新选择原文件。");
    }

    static byte[] encode(JSONObject rows) throws Exception {
        String body = rows.toString();
        byte[] bytes = new JSONObject().put("formatVersion", 3).put("kind", "flowbreak")
                .put("sha256", digest(body)).put("payload", body).toString().getBytes(StandardCharsets.UTF_8);
        // A backup that this version cannot read must never be reported as saved.
        read(new ByteArrayInputStream(bytes));
        return bytes;
    }

    static String digest(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }

    static BackupFile read(InputStream source) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = source.read(buf)) != -1) {
            if (n < 1) throw new Problem("未能读完备份，请重新选择文件。");
            if (out.size() + n > MAX_BYTES) throw new Problem("文件超过 4 MiB，无法恢复。");
            out.write(buf, 0, n);
        }
        try {
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString();
            JSONObject obj = parse(json);
            Object version = obj.opt("formatVersion");
            if (Long.valueOf(2).equals(version)) return new BackupFile(obj, false);
            if (!Long.valueOf(3).equals(version) || !"flowbreak".equals(obj.opt("kind"))) {
                throw new Problem("请选择 FlowBreak 备份或完整的 Android 版 JSON 导出，诊断文件不能恢复。");
            }
            require(obj.length() == 4);
            String body = string(obj, "payload", MAX_BYTES);
            if (!digest(body).equals(obj.opt("sha256"))) {
                throw new Problem("校验失败，文件可能损坏或被修改，请换用原始备份。");
            }
            return new BackupFile(parse(body), true);
        } catch (Problem e) {
            throw e;
        } catch (Exception malformed) {
            throw new Problem("文件无法解析，请确认是完整的 FlowBreak JSON 备份。");
        }
    }

    // Android's JSONObject(String) accepts comments, duplicate keys and trailing
    // values. Use a bounded, strict token stream even for legacy exports.
    private static JSONObject parse(String json) throws Exception {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            reader.setLenient(false);
            Object value = value(reader, 0, new int[]{260_000});
            require(reader.peek() == JsonToken.END_DOCUMENT && value instanceof JSONObject);
            return (JSONObject) value;
        }
    }

    private static Object value(JsonReader reader, int depth, int[] budget) throws Exception {
        require(depth <= 12 && --budget[0] >= 0);
        switch (reader.peek()) {
            case BEGIN_OBJECT:
                JSONObject obj = new JSONObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    require(key.length() <= 256 && !obj.has(key));
                    obj.put(key, value(reader, depth + 1, budget));
                }
                reader.endObject();
                return obj;
            case BEGIN_ARRAY:
                JSONArray array = new JSONArray();
                reader.beginArray();
                while (reader.hasNext()) {
                    require(array.length() < 25_001);
                    array.put(value(reader, depth + 1, budget));
                }
                reader.endArray();
                return array;
            case BOOLEAN: return reader.nextBoolean();
            case NULL: reader.nextNull(); return JSONObject.NULL;
            case STRING: return reader.nextString();
            case NUMBER:
                String number = reader.nextString();
                if (number.indexOf('.') >= 0 || number.indexOf('e') >= 0 || number.indexOf('E') >= 0) {
                    return Double.valueOf(number);
                }
                return Long.valueOf(number);
            default: throw new Problem("备份中有无法识别的内容。");
        }
    }

    private static String string(JSONObject obj, String name, int max) {
        Object raw = obj.opt(name);
        require(raw instanceof String && ((String) raw).length() <= max);
        return (String) raw;
    }

    private static long count(JSONObject obj, String name, long max) {
        Object raw = obj.opt(name);
        require(raw instanceof Long && (Long) raw >= 0 && (Long) raw <= max);
        return (Long) raw;
    }

    private static int tally(JSONObject obj, String name) {
        return (int) count(obj, name, 1_000_000);
    }

    private static String pkg(Object value) {
        require(value instanceof String && ((String) value).length() <= 255
                && PACKAGE.matcher((String) value).matches());
        return (String) value;
    }

    private static String day(String name) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        format.setLenient(false);
        ParsePosition pos = new ParsePosition(0);
        require(name.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") && format.parse(name, pos) != null
                && pos.getIndex() == 10);
        return name;
    }

    private BackupFile(JSONObject rows, boolean checked) throws Exception {
        this.checked = checked;
        require(count(rows, "formatVersion", 2) == 2);
        channel = string(rows, "channel", 8);
        require(channel.equals("domestic") || channel.equals("play"));
        require(!string(rows, "exportedAt", 128).isEmpty());
        JSONObject settings = rows.getJSONObject("settings");
        JSONObject person = rows.getJSONObject("webCache").getJSONObject("profile");
        String type = string(person, "type", 8);
        require(Arrays.asList("student", "worker", "other").contains(type));
        String name = string(person, "name", 20);
        require(!Pattern.compile("[\\p{Cntrl}\\u202a-\\u202e\\u2066-\\u2069]").matcher(name).find());
        int goal = (int) count(person, "dailyGoal", 240);
        require(Arrays.asList(30, 60, 90, 120, 180, 240).contains(goal));
        int limit = settings.has("limitMinutes") ? (int) count(settings, "limitMinutes", 90) : 25;
        int duration = settings.has("restDuration") ? (int) count(settings, "restDuration", 300) : 180;
        require(limit >= 5 && limit % 5 == 0 && (duration == 120 || duration == 180 || duration == 300));
        profile.put("name", name);
        profile.put("type", type);
        profile.put("dailyGoal", goal);
        profile.put("selectedBackground", count(person, "selectedBackground", 4));
        profile.put("sessionLimit", limit);
        profile.put("restDuration", duration);
        if (settings.has(BreakPlan.NATURAL)) require(settings.get(BreakPlan.NATURAL) instanceof Boolean);
        profile.put(BreakPlan.NATURAL, settings.optBoolean(BreakPlan.NATURAL, false));
        if (checked) require(settings.has("limitMinutes") && settings.has("restDuration") && settings.has("targetApps"));
        if (settings.has("targetApps")) {
            JSONArray list = settings.getJSONArray("targetApps");
            require(list.length() <= 30);
            for (int i = 0; i < list.length(); i++) require(targets.add(pkg(list.get(i))));
        }

        JSONArray apps = rows.getJSONArray("usage");
        JSONArray days = rows.getJSONArray("dailySummaries");
        JSONArray log = rows.getJSONArray("events");
        checkCounts(apps.length(), days.length(), log.length());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < apps.length(); i++) {
            JSONObject row = apps.getJSONObject(i);
            String date = day(string(row, "date", 10));
            String app = pkg(row.opt("packageName"));
            require(seen.add(date + "|" + app));
            usage.add(new DailyUsageEntity(date, app, count(row, "seconds", 172_800)));
        }
        for (int i = 0; i < days.length(); i++) {
            JSONObject row = days.getJSONObject(i);
            String date = day(string(row, "date", 10));
            require(seen.add(date));
            int attempts = tally(row, "pullbackOutcomeCount");
            int success = tally(row, "successfulPullbackCount");
            require(success <= attempts);
            summaries.add(new DailySummaryEntity(date, count(row, "legacyScreenSeconds", 172_800),
                    tally(row, "restCount"), tally(row, "interventionCount"), tally(row, "blockCount"),
                    tally(row, "unlockSeconds"), attempts, success, tally(row, "postRestReturnCount"),
                    tally(row, "postRestTargetSeconds"), (int) count(row, "reflectionValue", 3),
                    count(row, "reflectionUpdatedAt", 32_503_680_000_000L)));
        }
        for (int i = 0; i < log.length(); i++) {
            JSONObject row = log.getJSONObject(i);
            String kind = string(row, "type", 32);
            if (!checked && "migration".equals(kind)) continue;
            require(EVENTS.contains(kind));
            String app = string(row, "packageName", 255);
            if (!app.isEmpty()) pkg(app);
            String activity = string(row, "activity", 16);
            require(activity.matches("[a-z_]*"));
            long at = count(row, "timestamp", 32_503_680_000_000L);
            require(at > 0 && seen.add("#" + count(row, "id", Long.MAX_VALUE)));
            // No imported metadata, runtime identifiers, database IDs or grant tokens.
            events.add(new FlowEventEntity(at, kind, app, activity, tally(row, "durationSeconds"), ""));
        }
        JSONObject progressRow = rows.getJSONObject("progress");
        String last = string(progressRow, "lastRestDay", 10);
        if (!last.isEmpty()) day(last);
        progress = new ProgressEntity((int) count(progressRow, "points", 100_000_000),
                (int) count(progressRow, "streak", 100_000), last, "[]");
    }
}
